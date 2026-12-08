import {
  proto,
  BufferJSON,
  initAuthCreds,
  SignalDataTypeMap,
  AuthenticationCreds,
  AuthenticationState,
} from "@whiskeysockets/baileys";
import fs from "node:fs/promises";
import path from "node:path";
import crypto from "node:crypto";
import { Directory } from "@common";
import { app, safeStorage } from "electron";

const sessionDir = new Directory(
  path.join(app.getPath("userData"), "whatsapp-personal-session"),
);

const KEY_FILE_NAME = ".session.key";
const RAW_KEY_PREFIX = "raw:";
const ENCRYPTED_PREFIX = "ENC1:";
const SAFE_STORAGE_PREFIX = "ss:";

const fileLocks = new Map<string, Promise<void>>();
let cachedKey: Buffer | null = null;
let keyInitPromise: Promise<Buffer> | null = null;

const runWithFileLock = async <T>(
  filePath: string,
  task: () => Promise<T>,
): Promise<T> => {
  const prev = fileLocks.get(filePath) ?? Promise.resolve();
  let release!: () => void;
  const next = new Promise<void>((resolve) => {
    release = resolve;
  });
  const chained = prev.then(() => next);
  fileLocks.set(filePath, chained);

  await prev;
  try {
    return await task();
  } finally {
    release();
    if (fileLocks.get(filePath) === chained) {
      fileLocks.delete(filePath);
    }
  }
};

const fixFileName = (file: string): string => {
  return file.replace(/\//g, "__").replace(/\\/g, "__").replace(/:/g, "-");
};

const ensureSessionDir = async (): Promise<void> => {
  await fs.mkdir(sessionDir.path, { recursive: true, mode: 0o700 });
  await fs.chmod(sessionDir.path, 0o700).catch(() => {});
};

const getSessionKey = async (): Promise<Buffer> => {
  if (cachedKey) return cachedKey;
  if (keyInitPromise) return keyInitPromise;

  keyInitPromise = (async () => {
    await ensureSessionDir();
    const keyPath = path.join(sessionDir.path, KEY_FILE_NAME);
    const canUseSafeStorage = await safeStorage
      .isAsyncEncryptionAvailable()
      .catch(() => false);

    try {
      const existing = (await fs.readFile(keyPath, "utf-8")).trim();
      if (existing.startsWith(SAFE_STORAGE_PREFIX)) {
        const encryptedBuf = Buffer.from(
          existing.slice(SAFE_STORAGE_PREFIX.length),
          "base64",
        );
        const decryptedHex = (
          await safeStorage.decryptStringAsync(encryptedBuf)
        ).result;
        cachedKey = Buffer.from(decryptedHex, "hex");
        return cachedKey;
      }

      if (existing.startsWith(RAW_KEY_PREFIX)) {
        const keyBuf = Buffer.from(
          existing.slice(RAW_KEY_PREFIX.length),
          "hex",
        );
        if (keyBuf.length === 32) {
          if (canUseSafeStorage) {
            try {
              const encrypted = await safeStorage.encryptStringAsync(
                keyBuf.toString("hex"),
              );
              await fs.writeFile(
                keyPath,
                `${SAFE_STORAGE_PREFIX}${encrypted.toString("base64")}`,
                { mode: 0o600 },
              );
            } catch {
              // Keep raw 0o600 key if safeStorage fails
            }
          }
          cachedKey = keyBuf;
          return cachedKey;
        }
      }
    } catch {
      // Key does not exist yet or could not be read; generate below
    }

    const freshKey = crypto.randomBytes(32);
    let storedPayload = `${RAW_KEY_PREFIX}${freshKey.toString("hex")}`;

    if (canUseSafeStorage) {
      try {
        const encrypted = await safeStorage.encryptStringAsync(
          freshKey.toString("hex"),
        );
        storedPayload = `${SAFE_STORAGE_PREFIX}${encrypted.toString("base64")}`;
      } catch {
        // Fallback to 0o600 random key when OS keyring is unavailable
      }
    }

    await fs.writeFile(keyPath, storedPayload, { mode: 0o600 });
    await fs.chmod(keyPath, 0o600).catch(() => {});
    cachedKey = freshKey;
    return cachedKey;
  })();

  try {
    return await keyInitPromise;
  } finally {
    keyInitPromise = null;
  }
};

const encryptPayload = async (plaintext: string): Promise<string> => {
  const key = await getSessionKey();
  const iv = crypto.randomBytes(12);
  const cipher = crypto.createCipheriv("aes-256-gcm", key, iv);
  const encrypted = Buffer.concat([
    cipher.update(plaintext, "utf8"),
    cipher.final(),
  ]);
  const authTag = cipher.getAuthTag();
  return `${ENCRYPTED_PREFIX}${Buffer.concat([iv, authTag, encrypted]).toString("base64")}`;
};

const decryptPayload = async (payload: string): Promise<string> => {
  const raw = Buffer.from(payload.slice(ENCRYPTED_PREFIX.length), "base64");
  if (raw.length < 28) throw new Error("Invalid encrypted session payload");

  const iv = raw.subarray(0, 12);
  const authTag = raw.subarray(12, 28);
  const ciphertext = raw.subarray(28);
  const key = await getSessionKey();

  const decipher = crypto.createDecipheriv("aes-256-gcm", key, iv);
  decipher.setAuthTag(authTag);
  const decrypted = Buffer.concat([
    decipher.update(ciphertext),
    decipher.final(),
  ]);
  return decrypted.toString("utf8");
};

const writeEncryptedData = async (
  data: unknown,
  file: string,
): Promise<void> => {
  const filePath = path.join(sessionDir.path, fixFileName(file));
  await runWithFileLock(filePath, async () => {
    await ensureSessionDir();
    const serialized = JSON.stringify(data, BufferJSON.replacer);
    const encrypted = await encryptPayload(serialized);
    await fs.writeFile(filePath, encrypted, { encoding: "utf-8", mode: 0o600 });
    await fs.chmod(filePath, 0o600).catch(() => {});
  });
};

const readEncryptedData = async <T = unknown>(
  file: string,
): Promise<T | null> => {
  const filePath = path.join(sessionDir.path, fixFileName(file));
  return await runWithFileLock(filePath, async () => {
    try {
      const raw = await fs.readFile(filePath, { encoding: "utf-8" });
      if (!raw) return null;

      if (raw.startsWith(ENCRYPTED_PREFIX)) {
        const json = await decryptPayload(raw);
        return JSON.parse(json, BufferJSON.reviver) as T;
      }

      // Migrate legacy plaintext Baileys files seamlessly on first read
      const parsed = JSON.parse(raw, BufferJSON.reviver) as T;
      const serialized = JSON.stringify(parsed, BufferJSON.replacer);
      const encrypted = await encryptPayload(serialized);
      await fs.writeFile(filePath, encrypted, {
        encoding: "utf-8",
        mode: 0o600,
      });
      await fs.chmod(filePath, 0o600).catch(() => {});
      return parsed;
    } catch {
      return null;
    }
  });
};

const removeEncryptedData = async (file: string): Promise<void> => {
  const filePath = path.join(sessionDir.path, fixFileName(file));
  await runWithFileLock(filePath, async () => {
    try {
      await fs.unlink(filePath);
    } catch {
      // Ignore missing files
    }
  });
};

/**
 * Initializes or loads the encrypted multi-file authentication state for personal WhatsApp.
 *
 * @returns Promise resolving to the authentication state and credentials saver callback
 */
export const initPersonalAuthState = async (): Promise<{
  state: AuthenticationState;
  saveCreds: () => Promise<void>;
}> => {
  await ensureSessionDir();
  await getSessionKey();

  const creds: AuthenticationCreds =
    (await readEncryptedData<AuthenticationCreds>("creds.json")) ||
    initAuthCreds();

  return {
    state: {
      creds,
      keys: {
        get: async <T extends keyof SignalDataTypeMap>(
          type: T,
          ids: string[],
        ): Promise<{ [id: string]: SignalDataTypeMap[T] }> => {
          const data: { [id: string]: SignalDataTypeMap[T] } = {};
          await Promise.all(
            ids.map(async (id) => {
              let value = await readEncryptedData<SignalDataTypeMap[T]>(
                `${type}-${id}.json`,
              );
              if (type === "app-state-sync-key" && value) {
                value = proto.Message.AppStateSyncKeyData.fromObject(
                  value as unknown as Record<string, unknown>,
                ) as unknown as SignalDataTypeMap[T];
              }
              if (value !== null) {
                data[id] = value;
              }
            }),
          );
          return data;
        },
        set: async (data) => {
          const tasks: Promise<void>[] = [];
          for (const category of Object.keys(data) as Array<
            keyof SignalDataTypeMap
          >) {
            const categoryEntries = data[category];
            if (!categoryEntries) continue;

            for (const id of Object.keys(categoryEntries)) {
              const value = categoryEntries[id];
              const file = `${category}-${id}.json`;
              tasks.push(
                value
                  ? writeEncryptedData(value, file)
                  : removeEncryptedData(file),
              );
            }
          }
          await Promise.all(tasks);
        },
      },
    },
    saveCreds: async () => {
      await writeEncryptedData(creds, "creds.json");
    },
  };
};

/**
 * Checks whether an existing paired personal WhatsApp session exists on disk.
 *
 * @returns Promise resolving to true if creds.json exists and is registered
 */
export const hasPersonalSession = async (): Promise<boolean> => {
  try {
    const data = await readEncryptedData<AuthenticationCreds>("creds.json");
    if (!data) return false;
    return Boolean(data.me || data.registered);
  } catch {
    return false;
  }
};

/**
 * Permanently removes personal WhatsApp credentials from the local filesystem.
 *
 * @returns Promise that resolves once credentials are deleted
 */
export const purgePersonalSession = async (): Promise<void> => {
  cachedKey = null;
  await sessionDir.rm({ recursive: true, force: true });
};
