import {
  File,
  Task,
  Helper,
  Command,
  Directory,
  isSecureKey,
  Validations,
  ExecuteOnce,
  URI_EXTENSION,
  ALL_KEYS_STORAGE,
  EXTENSION_ENCRYPTED,
  ALL_KEYS_STORAGE_TYPE,
  getMimeTypeFromExtension,
} from "@common";
import fs from "node:fs";
import path from "path";
import Store from "electron-store";
import crypto from "node:crypto";
import dataApp from "./vars/variables";
import { exec } from "child_process";
import { Paths } from "./vars";
import { Logger } from "./logger";
import { app, safeStorage } from "electron";
import { FileInfo, PickedFile, FolderFiles, ElectronStoreType } from "@types";

const logger = new Logger("Storage");

ExecuteOnce.execute("createSecureStorageDir", undefined, async () => {
  try {
    const dirPath = path.join(app.getPath("userData"), "secure-storage");

    const dir = new Directory(dirPath);

    if (!(await dir.exists())) await dir.mkdir({ recursive: true });
  } catch (err) {
    logger.error("Error initializing secure storage:", err);
  }
});

const store = new Store({
  cwd: app.getPath("userData"),
  name: "secure-storage",
  encryptionKey: dataApp.getValue("machineId"),
  clearInvalidConfig: true,
}) as unknown as ElectronStoreType;

const getMachineKey = async (): Promise<Buffer> => {
  try {
    let machineId = "";
    let file = new File("/etc/machine-id");
    if (await file.exists()) {
      machineId = await file.readFile();
    } else {
      file = new File("/var/lib/dbus/machine-id");
      if (await file.exists()) {
        machineId = await file.readFile();
      } else {
        machineId = "fallback-machine-id-utilities-pc";
      }
    }

    return crypto.createHash("sha256").update(machineId.trim()).digest();
  } catch (error) {
    logger.error("Error getting machine ID:", error);
    return crypto.createHash("sha256").update("fallback-error-key").digest();
  }
};

const encryptFallback = async (text: string): Promise<string> => {
  const iv = crypto.randomBytes(16);
  const key = await getMachineKey();
  const cipher = crypto.createCipheriv("aes-256-cbc", key, iv);
  let encrypted = cipher.update(text, "utf8", "hex");
  encrypted += cipher.final("hex");
  return `fb:${iv.toString("hex")}:${encrypted}`;
};

const decryptFallback = async (text: string): Promise<string | null> => {
  try {
    const textParts = text.split(":");
    if (textParts.length < 2) return null;

    const isPrefixed = text.startsWith("fb:");
    const ivHex = isPrefixed ? textParts[1] : textParts[0];
    const encryptedText = isPrefixed
      ? textParts.slice(2).join(":")
      : textParts.slice(1).join(":");

    if (ivHex.length !== 32 || encryptedText.length === 0) return null;
    const iv = Buffer.from(ivHex, "hex");
    const key = await getMachineKey();
    const decipher = crypto.createDecipheriv("aes-256-cbc", key, iv);
    let decrypted = decipher.update(encryptedText, "hex", "utf8");
    decrypted += decipher.final("utf8");
    return decrypted;
  } catch (error) {
    logger.error("Error decrypting fallback:", error);
    return null;
  }
};

const decryptSafeStorage = async (text: string): Promise<string | null> => {
  try {
    if (!text.startsWith("ss:")) return null;
    const base64Payload = text.slice(3);
    if (!base64Payload) return null;
    const buffer = Buffer.from(base64Payload, "base64");
    return (await safeStorage.decryptStringAsync(buffer)).result;
  } catch (error) {
    logger.error("Error decrypting safeStorage:", error);
    return null;
  }
};

const verifyCommandStructure = (str: string): string | null => {
  try {
    const parsed = JSON.parse(str);
    return Array.isArray(parsed)
      ? JSON.stringify(
          parsed.filter((item: Command) => "command" in item && "when" in item),
        )
      : null;
  } catch {
    return null;
  }
};

export const getStorageValue = async (
  key: ALL_KEYS_STORAGE_TYPE,
): Promise<string | null> => {
  try {
    const keyValue = ALL_KEYS_STORAGE[key];

    if (!isSecureKey(key)) return (store.get(keyValue) as string) ?? null;

    const storedValue = store.get(keyValue);
    if (!storedValue) return null;

    const tryVerifyCommands = (value: string): string | null => {
      if (key !== "TERMINAL_COMMANDS") return value;
      const verified = verifyCommandStructure(value);
      return verified ?? null;
    };

    if (storedValue.startsWith("ss:")) {
      if (!(await safeStorage.isAsyncEncryptionAvailable())) {
        logger.error(
          `Encryption not available for key ${String(key)}(${keyValue})`,
        );
        return null;
      }
      const decrypted = await decryptSafeStorage(storedValue);
      if (!decrypted) return null;
      return tryVerifyCommands(decrypted);
    }

    if (storedValue.startsWith("fb:")) {
      const fallbackDecrypted = await decryptFallback(storedValue);
      if (!fallbackDecrypted) return null;
      return tryVerifyCommands(fallbackDecrypted);
    }

    if (await safeStorage.isAsyncEncryptionAvailable()) {
      try {
        const buffer = Buffer.from(storedValue, "base64");
        const decrypted = (await safeStorage.decryptStringAsync(buffer)).result;
        return tryVerifyCommands(decrypted);
      } catch (e) {
        const fallbackDecrypted = await decryptFallback(storedValue);
        if (fallbackDecrypted) return tryVerifyCommands(fallbackDecrypted);
        logger.error(`Error decrypting key ${String(key)}(${keyValue}):`, e);
        return null;
      }
    }

    const fallbackDecrypted = await decryptFallback(storedValue);
    if (fallbackDecrypted) return tryVerifyCommands(fallbackDecrypted);

    logger.error(
      `Encryption not available and fallback failed for key ${String(key)}(${keyValue})`,
    );
    return null;
  } catch (err) {
    logger.error(`Error reading key ${String(key)}:`, err);
    return null;
  }
};

export const saveStorageValue = async <T extends ALL_KEYS_STORAGE_TYPE>(
  key: T,
  value: string,
): Promise<boolean> => {
  try {
    const keyValue = ALL_KEYS_STORAGE[key];

    const jsonValue = typeof value === "string" ? value : JSON.stringify(value);
    if (isSecureKey(key)) {
      if (await safeStorage.isAsyncEncryptionAvailable()) {
        try {
          const encrypted = await safeStorage.encryptStringAsync(jsonValue);
          store.set(keyValue, `ss:${encrypted.toString("base64")}`);
        } catch {
          const fallbackEncrypted = await encryptFallback(jsonValue);
          store.set(keyValue, fallbackEncrypted);
        }
      } else {
        const fallbackEncrypted = await encryptFallback(jsonValue);
        store.set(keyValue, fallbackEncrypted);
      }
    } else {
      store.set(keyValue, value);
    }
    return true;
  } catch (err) {
    logger.error(`Error saving key ${String(key)}:`, err);
    return false;
  }
};

export const removeStorageValue = async (
  key: ALL_KEYS_STORAGE_TYPE,
): Promise<boolean> => {
  try {
    const keyValue = ALL_KEYS_STORAGE[key];
    store.delete(keyValue);

    return true;
  } catch (err) {
    logger.error(`Error removing key ${String(key)}: `, err);
    return false;
  }
};

await ExecuteOnce.execute(
  "initDeviceId",
  undefined,
  async (): Promise<void> => {
    try {
      const deviceId = await getStorageValue("DEVICE_ID");
      const machineId = dataApp.getValue("machineId");
      const hashedId = crypto
        .createHash("sha256")
        .update(machineId)
        .digest("hex");

      if (deviceId === hashedId) return;

      dataApp.setValue("deviceId", hashedId);
      await saveStorageValue("DEVICE_ID", hashedId);
    } catch (error) {
      logger.error("Error initializing device ID:", error);
    }
  },
);

await ExecuteOnce.execute("initEncryptionEnv", undefined, async () => {
  let iv: string | null = null;
  let secureKey: string | null = null;
  try {
    [iv, secureKey] = await Promise.all([
      getStorageValue("IV"),
      getStorageValue("SECRET_KEY_TO_ENCRYPTION"),
    ]);

    if (!secureKey) {
      const randomKey = crypto.randomBytes(64).toString("hex");
      const success = await saveStorageValue(
        "SECRET_KEY_TO_ENCRYPTION",
        randomKey,
      );
      if (success) secureKey = randomKey;
    }

    if (!iv) {
      const randomIv = crypto.randomBytes(16).toString("hex").slice(0, 16);
      const success = await saveStorageValue("IV", randomIv);
      if (success) iv = randomIv;
    }
  } catch (error) {
    logger.error("Error initializing env to encrypt:", error);
  } finally {
    process.env.IV = iv || Math.random().toString(36).substring(2).slice(0, 16);
    process.env.SECRET_KEY_TO_ENCRYPTION =
      secureKey || crypto.randomBytes(64).toString("hex");
  }
});

export const executeTerminalCommands = async (when: Command["when"]) => {
  if (!dataApp.getValue("hasSudo")) return;

  const commands = await getStorageValue("TERMINAL_COMMANDS");
  if (!commands) return;

  try {
    const commandsParsed = JSON.parse(commands) as Command[];
    await Promise.all(
      commandsParsed
        ?.filter((cmd) => cmd.when === when)
        ?.map((cmd) => {
          return new Promise<void>((resolve) => {
            exec(cmd.command, (error, stdout, stderr) => {
              if (error) {
                logger.error(
                  `Command execution error for "${cmd.command}" for ${when}: ${error.message}`,
                );
              }
              if (stderr) {
                logger.error(
                  `Command execution stderr for "${cmd.command}" for ${when}: ${stderr}`,
                );
              }
              if (stdout) {
                logger.log(
                  `Command execution stdout for "${cmd.command}" for ${when}: ${stdout}`,
                );
              }

              resolve();
            });
          });
        }),
    );
  } catch (error) {
    logger.error(`Error executing terminal commands for ${when}:`, error);
  }
};

const filesInTemp: Set<string> = new Set();

export const copyFileToTemp = async (
  base64: string,
  fileName: string,
): Promise<FileInfo | null> => {
  try {
    if (base64.includes("base64,")) base64 = base64.split("base64,")[1];

    const tempDir = app.getPath("temp");
    const filePath = path.join(tempDir, fileName);
    const buffer = Buffer.from(base64, "base64");
    const success = await new File(filePath).writeFile(buffer);
    if (!success) return null;

    const stats = await new File(filePath).stats();
    const extension = path.extname(fileName).slice(1);
    const mimeType = getMimeTypeFromExtension(extension);

    const info: FileInfo = {
      uri: URI_EXTENSION + filePath,
      name: fileName,
      size: stats ? Number(stats.size) : buffer.length,
      createdAt: stats ? stats.birthtime : new Date(),
      modifiedAt: stats ? stats.mtime : new Date(),
      extension,
      ...(mimeType ? { mimeType } : {}),
    };
    filesInTemp.add(filePath);

    return info;
  } catch (error) {
    logger.error("Error copying file to temp:", error);
    return null;
  }
};

const collectFilePaths = async (dirPath: string): Promise<string[]> => {
  const entries = await new Directory(dirPath).readDir.withFileTypes();
  const results: string[] = [];

  await Helper.Arrays.forEachQueue(3, entries, async (entry) => {
    const fullPath = path.join(dirPath, entry.name);
    if (entry.isDirectory())
      results.push(...(await collectFilePaths(fullPath)));
    else if (entry.isFile()) results.push(fullPath);
  });

  return results;
};

export const copyFolderFilesToTemp = async (
  folderPath: string,
): Promise<PickedFile[]> => {
  try {
    const filePaths = await collectFilePaths(folderPath);

    const tempDir = new Directory(path.join(Paths.TEMP, ".vault", "import"));
    if (!(await tempDir.exists())) await tempDir.mkdir({ recursive: true });

    const pickedFiles: PickedFile[] = [];

    await Helper.Arrays.forEachQueue(3, filePaths, async (sourcePath) => {
      try {
        const name = path.basename(sourcePath);
        const ext = path.extname(name);
        const destPath = path.join(
          tempDir.path,
          `${crypto.randomUUID()}${ext}`,
        );

        const destFile = await new File(sourcePath).copyFile(destPath);

        if (destFile instanceof Error) throw destFile;

        filesInTemp.add(destPath);

        const stats = await destFile.stats();
        const mimeType = getMimeTypeFromExtension(ext.slice(1));

        pickedFiles.push({
          uri: URI_EXTENSION + destPath,
          name,
          size: stats ? Number(stats.size) : 0,
          mimeType,
        });
      } catch (error) {
        logger.error("Error copying folder file to temp:", sourcePath, error);
      }
    });

    return pickedFiles;
  } catch (error) {
    logger.error("Error reading folder files:", error);
    return [];
  }
};

export const clearTempFiles = async (): Promise<void> => {
  try {
    await Promise.all(
      Array.from(filesInTemp).map((filePath) => {
        return new File(filePath).rm({ force: true });
      }),
    );
    filesInTemp.clear();
  } catch (error) {
    logger.error("Error clearing temp files:", error);
  }
};

export const removeFileWithUri = async (
  uri: string,
): Promise<{ success: boolean }> => {
  try {
    const filePath = uri.replace(URI_EXTENSION, "");
    const file = new File(filePath);
    if (await file.exists()) await file.rm({ force: true });

    filesInTemp.delete(filePath);
    return { success: true };
  } catch (error) {
    logger.error(`Error removing file with URI ${uri}: `, error);
    return { success: false };
  }
};

export const encryptionTask = new Task<boolean, "ENCRYPTION">({
  fileWorker: "ENCRYPTION",
  doNotDestroy: true,
});

const encryptFile = async (
  inputPath: string,
  outputPath: string,
  password: string,
): Promise<boolean> => {
  const result = await encryptionTask.getResult({
    functionName: "encryptFile",
    data: { password, inputPath, outputPath },
  });
  if (result instanceof Error) {
    logger.error(`Error encrypting file "${inputPath}": ${result.message}`);
    return false;
  }

  return true;
};

const decryptFile = async (
  inputPath: string,
  outputPath: string,
  password: string,
): Promise<boolean> => {
  const result = await encryptionTask.getResult({
    functionName: "decryptFile",
    data: { password, inputPath, outputPath },
  });

  if (result instanceof Error) {
    logger.error(`Error decrypting file "${inputPath}": ${result.message}`);
    return false;
  }
  return true;
};

export const encryptFiles = async (
  files: PickedFile[],
  password: string,
  folderId: string,
): Promise<{ success: boolean; errFiles?: PickedFile[] }> => {
  try {
    const errorFiles: PickedFile[] = [];

    const directory = (await getStorageValue("VAULT_DIRECTORY")) as string;
    const outputDir = path.join(directory, folderId);
    const dir = new Directory(outputDir);
    if (!(await dir.exists())) {
      await dir.mkdir({ recursive: true });
      if (!(await dir.exists()))
        return {
          success: false,
          errFiles: files,
        };
    }

    if (errorFiles.length === 0)
      await Promise.all(
        files.map(async (file) => {
          const inputPath = file.uri.replace(URI_EXTENSION, "");

          const outputPath = path.join(
            outputDir,
            file.name + EXTENSION_ENCRYPTED,
          );

          const success = await encryptFile(inputPath, outputPath, password);
          if (!success) errorFiles.push(file);
        }),
      );

    return {
      success: errorFiles.length === 0,
      ...(errorFiles.length > 0 ? { errFiles: errorFiles } : {}),
    };
  } catch {
    return {
      success: false,
      errFiles: files,
    };
  }
};

const getTempFolderPathForDecryptedFiles = async (
  folderId: string,
): Promise<[string, string]> => {
  const directory = (await getStorageValue("VAULT_DIRECTORY")) as string;
  const folderPath = path.join(directory, folderId);
  const dir = new Directory(folderPath);
  if (!folderId || !(await dir.exists())) return ["", ""];

  return [path.join(Paths.TEMP, "decrypted", folderId), folderPath];
};

export const decryptFiles = async (
  folderId: string,
  password: string,
): Promise<FolderFiles> => {
  try {
    const [tempFolder, folderPath] =
      await getTempFolderPathForDecryptedFiles(folderId);

    if (!tempFolder) return [];

    const dir = new Directory(tempFolder);
    if (!(await dir.exists())) {
      await dir.mkdir({ recursive: true });
      if (!(await dir.exists())) return [];
    }

    const folder = new Directory(folderPath);
    if (!(await folder.exists())) return [];
    const files = await folder.readDir();
    const decryptedFiles = await Promise.all(
      files
        .filter((file) => file.endsWith(EXTENSION_ENCRYPTED))
        .map(async (file) => {
          const originalName = file.replace(EXTENSION_ENCRYPTED, "");
          const outputPath = path.join(tempFolder, originalName);

          const filePath = path.join(folderPath, file);
          const success = await decryptFile(filePath, outputPath, password);

          const mimeType = getMimeTypeFromExtension(
            path.extname(originalName).slice(1),
          );

          if (!success) {
            const encStats = await new File(filePath).stats();
            const failedInfo: FolderFiles[number] = {
              uri: "",
              name: originalName,
              size: Number(encStats?.size ?? 0),
              mimeType,
              decrypting: false,
              originalUri: URI_EXTENSION + filePath,
              decryptError: true,
            };
            return failedInfo;
          }

          const stats = await new File(outputPath).stats();

          const info: FolderFiles[number] = {
            uri: URI_EXTENSION + outputPath,
            name: originalName,
            size: stats?.size ?? 0,
            mimeType,
            originalUri: URI_EXTENSION + filePath,
            decrypting: false,
            decryptError: false,
          };
          return info;
        }),
    );

    return decryptedFiles.filter((f): f is FolderFiles[number] => !!f);
  } catch (error) {
    logger.error(
      `Error loading encrypted files from folder ${folderId}: `,
      error,
    );
    return [];
  }
};

export const decryptSingleVaultItem = async (
  folderId: string,
  item: FolderFiles[number],
  password: string,
): Promise<{ success: boolean; item?: FolderFiles[number] }> => {
  try {
    const [tempFolder] = await getTempFolderPathForDecryptedFiles(folderId);
    if (!tempFolder) return { success: false };

    const dir = new Directory(tempFolder);
    if (!(await dir.exists())) {
      const res = await dir.mkdir({ recursive: true });
      if (res instanceof Error) return { success: false };
    }

    const filePath = item.originalUri.replace(URI_EXTENSION, "");
    const originalName =
      path.basename(filePath).replace(EXTENSION_ENCRYPTED, "") || item.name;
    const outputFile = new File(path.join(tempFolder, originalName));

    const success = await decryptFile(filePath, outputFile.path, password);
    if (!success) return { success: false };

    const stats = await outputFile.stats();
    const mimeType =
      item.mimeType ||
      getMimeTypeFromExtension(path.extname(originalName).slice(1));

    return {
      success: true,
      item: {
        ...item,
        uri: URI_EXTENSION + outputFile.path,
        name: originalName,
        size: Number(stats?.size ?? item.size ?? 0),
        mimeType,
        originalUri: item.originalUri,
        decrypting: false,
        decryptError: false,
      },
    };
  } catch (error) {
    logger.error(`Error decrypting single vault item ${item.name}:`, error);
    return { success: false };
  }
};

export const reencryptVaultItem = async (
  item: FolderFiles[number],
  password: string,
): Promise<boolean> => {
  const inputPath = item.uri.replace(URI_EXTENSION, "");
  const outputPath = item.originalUri.replace(URI_EXTENSION, "");
  const tempOutputPath = `${outputPath}.tmp`;
  const tempOutputFile = new File(tempOutputPath);

  try {
    const success = await encryptFile(inputPath, tempOutputPath, password);
    if (!success) return false;

    const res = await tempOutputFile.rename(outputPath);
    return !(res instanceof Error);
  } catch (error) {
    logger.error(`Error re-encrypting vault item ${item.name}:`, error);
    return false;
  } finally {
    await new File(tempOutputPath).rm({ force: true });
  }
};

export const changeFolderPassword = async (
  folderId: string,
  previousPassword: string,
  newPassword: string,
): Promise<{ updated: number; failedUris: string[] }> => {
  const failedUris: string[] = [];
  let updated = 0;

  const tempDir = new Directory(
    path.join(Paths.TEMP, "reencrypt", `${folderId}_${Date.now()}`),
  );

  try {
    const directory = (await getStorageValue("VAULT_DIRECTORY")) as string;
    if (!directory || !folderId) return { updated: 0, failedUris: [] };

    const folder = new Directory(path.join(directory, folderId));
    if (!(await folder.exists())) return { updated: 0, failedUris: [] };

    if (!(await tempDir.exists())) await tempDir.mkdir({ recursive: true });

    const files = (await folder.readDir()).filter((file) =>
      file.endsWith(EXTENSION_ENCRYPTED),
    );

    await Helper.Arrays.forEachQueue(2, files, async (file) => {
      const filePath = path.join(folder.path, file);
      const originalName = file.replace(EXTENSION_ENCRYPTED, "");

      const tempEncPath = `${filePath}.tmp`;
      const tempEncFile = new File(tempEncPath);
      const tempDecPath = path.join(
        tempDir.path,
        `${Date.now()}_${Math.random().toString(36).slice(2)}_${originalName}`,
      );

      try {
        const decrypted = await decryptFile(
          filePath,
          tempDecPath,
          previousPassword,
        );
        if (!decrypted) {
          failedUris.push(URI_EXTENSION + filePath);
          return;
        }

        const encrypted = await encryptFile(
          tempDecPath,
          tempEncPath,
          newPassword,
        );
        if (!encrypted) {
          failedUris.push(URI_EXTENSION + filePath);
          return;
        }

        const renameRes = await tempEncFile.rename(filePath);
        if (renameRes instanceof Error) {
          failedUris.push(URI_EXTENSION + filePath);
          return;
        }
        updated++;
      } catch (error) {
        logger.error(
          `Error updating password for vault file ${filePath}:`,
          error,
        );
        failedUris.push(URI_EXTENSION + filePath);
      } finally {
        await Promise.all([
          new File(tempDecPath).rm({ force: true }),
          new File(tempEncPath).rm({ force: true }),
        ]);
      }
    });
  } catch (error) {
    logger.error(`Error changing password for folder ${folderId}:`, error);
  } finally {
    await tempDir.rm({ force: true, recursive: true });
  }

  return { updated, failedUris };
};

export const actionWithVaultItem = async (
  action: "copy" | "move",
  item: FolderFiles[number],
  targetFolderId: string,
): Promise<{ success: boolean; error?: string }> => {
  try {
    const directory = (await getStorageValue("VAULT_DIRECTORY")) as string;

    const sourcePath = item.originalUri.replace(URI_EXTENSION, "");
    const targetDir = path.join(directory, targetFolderId);

    const dir = new Directory(targetDir);
    if (!(await dir.exists())) {
      await dir.mkdir({ recursive: true });
      if (!(await dir.exists()))
        return { success: false, error: "Target folder does not exist." };
    }

    const fileName = path.basename(sourcePath);
    const targetPath = path.join(targetDir, fileName);
    const sourceFile = new File(sourcePath);

    if (action === "copy") await sourceFile.copyFile(targetPath);
    else if (action === "move") await sourceFile.rename(targetPath);
    else return { success: false, error: "Invalid action." };

    return { success: true };
  } catch (error) {
    const errMsg =
      error instanceof Error ? error.message : "Unknown error occurred.";
    logger.error(
      `Error performing ${action} on vault item ${item.name}: ${errMsg}`,
    );
    return { success: false, error: errMsg };
  }
};

export const renameVaultItem = async (
  item: FolderFiles[number],
  newName: string,
): Promise<{ success: boolean; error?: string }> => {
  try {
    const sourcePath = item.originalUri.replace(URI_EXTENSION, "");
    const targetDir = path.dirname(sourcePath);
    const sanitizedName = newName.replace(/[<>:"/\\|?*]/g, "_");
    const finalFileName = sanitizedName.endsWith(EXTENSION_ENCRYPTED)
      ? sanitizedName
      : `${sanitizedName}${EXTENSION_ENCRYPTED}`;
    const targetPath = path.join(targetDir, finalFileName);

    await new File(sourcePath).rename(targetPath);

    return { success: true };
  } catch (error) {
    const errMsg = error instanceof Error ? error.message : String(error);
    logger.error(
      `Error renaming vault item ${item.name} to ${newName}: ${errMsg}`,
    );
    return { success: false, error: errMsg };
  }
};

export const getFileInfo = async (
  filePath: string,
): Promise<FileInfo | null> => {
  try {
    const stats = await new File(filePath).stats();
    const fileName = path.basename(filePath);
    const extension = path.extname(fileName).slice(1);
    const mimeType = getMimeTypeFromExtension(extension);

    const info: FileInfo = {
      uri: URI_EXTENSION + filePath,
      name: fileName,
      size: Number(stats?.size ?? 0),
      createdAt: stats?.birthtime ?? new Date(),
      modifiedAt: stats?.mtime ?? new Date(),
      extension,
      ...(mimeType ? { mimeType } : {}),
    };

    return info;
  } catch (error) {
    logger.error(`Error getting file info for ${filePath}:`, error);
    return null;
  }
};

const TEXT_SAMPLE_BYTES = 8192;

export const inspectVaultTextFile = async (
  uri: string,
): Promise<{ size: number; isBinary: boolean } | null> => {
  try {
    const filePath = uri.replace(URI_EXTENSION, "");
    const stats = await new File(filePath).stats();
    if (!stats?.isFile()) return null;

    const size = Number(stats.size ?? 0);
    if (size === 0) return { size: 0, isBinary: false };

    const handle = await fs.promises.open(filePath, "r");
    try {
      const sampleLen = Math.min(TEXT_SAMPLE_BYTES, size);
      const buffer = Buffer.alloc(sampleLen);
      const { bytesRead } = await handle.read(buffer, 0, sampleLen, 0);

      return {
        size,
        isBinary: Validations.isBinaryBytes(buffer.subarray(0, bytesRead)),
      };
    } finally {
      await handle.close();
    }
  } catch (error) {
    logger.error(`Error inspecting vault text file ${uri}:`, error);
    return null;
  }
};

export const readVaultTextFile = async (
  uri: string,
): Promise<string | null> => {
  try {
    return await new File(uri.replace(URI_EXTENSION, "")).readFile();
  } catch (error) {
    logger.error(`Error reading vault text file ${uri}:`, error);
    return null;
  }
};

export const saveVaultTextFile = async (
  item: FolderFiles[number],
  content: string,
  password: string,
): Promise<boolean> => {
  try {
    const inputPath = item.uri.replace(URI_EXTENSION, "");
    const outputPath = item.originalUri.replace(URI_EXTENSION, "");

    await new File(inputPath).writeFile(content, "utf8");
    return await encryptFile(inputPath, outputPath, password);
  } catch (error) {
    logger.error(`Error saving vault text file ${item.name}:`, error);
    return false;
  }
};
