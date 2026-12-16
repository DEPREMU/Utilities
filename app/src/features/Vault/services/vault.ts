import { eq } from "drizzle-orm";
import { Timers } from "@common";
import migrations from "./drizzle/migrations";
import { migrate } from "drizzle-orm/expo-sqlite/migrator";
import * as ExpoSQL from "expo-sqlite";
import { FolderFiles } from "@types";
import { getImageFromVideo } from "../utils";
import { drizzle, ExpoSQLiteDatabase } from "drizzle-orm/expo-sqlite";
import { encryptedFiles, EncryptedFileRow, meta } from "./schemas";
import { Logger, sanitizeFileName, getMimeTypeFromExtension } from "@utils";

const logger = new Logger("VaultService");

const DB_NAME = "vault.db";
const DB_VERSION = "1.0.0";

const vaultSchema = { meta, encryptedFiles };

type VaultDb = ExpoSQLiteDatabase<typeof vaultSchema> & {
  $client: ExpoSQL.SQLiteDatabase;
};

type SaveEncFileOptions = {
  isVideo?: boolean;
  previewSourceUri?: string;
};

type DeleteByUriResult = {
  success: boolean;
  deletedRow: EncryptedFileRow | null;
};

type DeleteByFolderIdResult = {
  success: boolean;
  deletedRows: EncryptedFileRow[];
};

class VaultService {
  #initPromise: Promise<void> | null;
  #initialized = false;

  #db: VaultDb | null = null;

  public destroy = async () => {
    try {
      this.#initPromise = null;
      this.#initialized = false;
      await this.#db?.$client.closeAsync();
      this.#db = null;
    } catch (error) {
      logger.error("Failed to clean up database:", error);
    }
  };

  #getDisplayNameFromEncryptedUri = (uri: string) => {
    const noQuery = uri.split("?")[0] || "";
    const noProtocol = noQuery.replace(/^file:\/\//, "");
    const rawName = decodeURIComponent(noProtocol.split("/").pop() || "");
    const nameWithoutEnc = rawName.replace(/\.enc$/i, "");
    return sanitizeFileName(nameWithoutEnc || rawName || "unknown");
  };

  public mapRowsToFolderFiles = (rows: EncryptedFileRow[]): FolderFiles => {
    return rows.map((row) => {
      const name = this.#getDisplayNameFromEncryptedUri(row.uri);
      const extension = name.includes(".") ? name.split(".").pop() || "" : "";

      return {
        uri: row.uri,
        originalUri: row.uri,
        name,
        size: null,
        mimeType: getMimeTypeFromExtension(extension),
        previewUri: row.video,
        decrypting: true,
      };
    });
  };

  #getDb = (): VaultDb => {
    if (!this.#db) throw new Error("Vault database is not initialized");
    return this.#db;
  };

  private _initDB = async () => {
    try {
      const db = this.#getDb();
      await migrate(db, migrations);

      const [versionRow] = await db
        .select({ value: meta.value })
        .from(meta)
        .where(eq(meta.key, "version"))
        .limit(1);

      if (!versionRow) {
        await db.insert(meta).values({
          key: "version",
          value: DB_VERSION,
        });
      } else if (versionRow.value !== DB_VERSION) {
        await db
          .update(meta)
          .set({ value: DB_VERSION })
          .where(eq(meta.key, "version"));
      }
    } catch (e) {
      logger.error("Failed to initialize database schema", e);
    }
  };

  private _init = async () => {
    try {
      if (this.#initialized && this.#db) return;

      const client = await ExpoSQL.openDatabaseAsync(DB_NAME);
      this.#db = drizzle(client, { schema: vaultSchema });
      await this._initDB();
    } catch (e) {
      logger.error("Failed to initialize VaultService", e);
    } finally {
      this.#initialized = true;
      this.#initPromise = null;
    }
  };

  public waitUntilLoaded = async () => {
    if (this.#initialized) return;
    if (this.#initPromise) return this.#initPromise;

    this.#initPromise = this._init();
    return this.#initPromise;
  };

  public saveEncFile = async (
    folderName: string,
    encryptedFileUri: string,
    options?: SaveEncFileOptions,
  ) => {
    try {
      await this.waitUntilLoaded();
      const db = this.#getDb();

      let videoUri: string | null = null;
      if (options?.isVideo) {
        const uriToGeneratePreview =
          options.previewSourceUri || encryptedFileUri || "";
        if (uriToGeneratePreview) {
          videoUri = await getImageFromVideo(uriToGeneratePreview);
        }
      }

      const res = await db.insert(encryptedFiles).values({
        uri: encryptedFileUri,
        video: videoUri,
        folderId: folderName,
      });

      return res;
    } catch (error) {
      logger.error("Failed to save encrypted file:", encryptedFileUri, error);
      return null;
    }
  };

  public getEncFilesByFolderId = async (folderId: string) => {
    try {
      await this.waitUntilLoaded();
      const db = this.#getDb();

      return await db
        .select()
        .from(encryptedFiles)
        .where(eq(encryptedFiles.folderId, folderId));
    } catch (error) {
      logger.error(
        "Failed to get encrypted files for folder:",
        folderId,
        error,
      );
      return [];
    }
  };

  public getFolderFilesFromDB = async (
    folderId: string,
  ): Promise<FolderFiles> => {
    const rows = await this.getEncFilesByFolderId(folderId);
    return this.mapRowsToFolderFiles(rows);
  };

  public deleteByUri = async (uri: string): Promise<DeleteByUriResult> => {
    const res: DeleteByUriResult = { success: false, deletedRow: null };

    try {
      await this.waitUntilLoaded();
      const db = this.#getDb();

      const [row] = await db
        .select()
        .from(encryptedFiles)
        .where(eq(encryptedFiles.uri, uri))
        .limit(1);
      res.deletedRow = row || null;

      const result = await db
        .delete(encryptedFiles)
        .where(eq(encryptedFiles.uri, uri));

      res.success = result.changes > 0;
    } catch (error) {
      logger.error("Failed to delete encrypted file with uri:", uri, error);
    }

    return res;
  };

  public deleteByFolderId = async (
    folderId: string,
  ): Promise<DeleteByFolderIdResult> => {
    const res: DeleteByFolderIdResult = {
      success: false,
      deletedRows: [],
    };

    try {
      await this.waitUntilLoaded();
      const db = this.#getDb();

      const rows = await db
        .select()
        .from(encryptedFiles)
        .where(eq(encryptedFiles.folderId, folderId));
      res.deletedRows = rows;

      const result = await db
        .delete(encryptedFiles)
        .where(eq(encryptedFiles.folderId, folderId));

      res.success = result.changes >= 0;
    } catch (error) {
      logger.error(
        "Failed to delete encrypted files in folder:",
        folderId,
        error,
      );
    }

    return res;
  };

  public renameFolderId = async (
    previousFolderId: string,
    newFolderId: string,
  ): Promise<{ success: boolean; changes: number }> => {
    const result = { success: false, changes: 0 };

    try {
      await this.waitUntilLoaded();
      const db = this.#getDb();

      const updateRes = await db
        .update(encryptedFiles)
        .set({ folderId: newFolderId })
        .where(eq(encryptedFiles.folderId, previousFolderId));

      result.success = true;
      result.changes = updateRes.changes;
    } catch (error) {
      logger.error(
        "Failed to rename folder in db:",
        previousFolderId,
        newFolderId,
        error,
      );
    }

    return result;
  };

  public moveEncFile = async (
    previousUri: string,
    nextUri: string,
    folderId: string,
  ): Promise<{ success: boolean }> => {
    const result = { success: false };

    try {
      await this.waitUntilLoaded();
      const db = this.#getDb();

      await db
        .update(encryptedFiles)
        .set({ uri: nextUri, folderId })
        .where(eq(encryptedFiles.uri, previousUri));

      result.success = true;
    } catch (error) {
      logger.error(
        "Failed to move encrypted file:",
        previousUri,
        nextUri,
        error,
      );
    }

    return result;
  };

  public renameEncFile = async (
    previousUri: string,
    nextUri: string,
  ): Promise<{ success: boolean }> => {
    const result = { success: false };

    try {
      await this.waitUntilLoaded();
      const db = this.#getDb();

      await db
        .update(encryptedFiles)
        .set({ uri: nextUri })
        .where(eq(encryptedFiles.uri, previousUri));

      result.success = true;
    } catch (error) {
      logger.error(
        "Failed to rename encrypted file:",
        previousUri,
        nextUri,
        error,
      );
    }

    return result;
  };

  public exportDatabaseSnapshot = async (): Promise<{
    meta: Array<{ key: string; value: string }>;
    encryptedFiles: EncryptedFileRow[];
  }> => {
    try {
      await this.waitUntilLoaded();
      const db = this.#getDb();

      const [metaRows, fileRows] = await Promise.all([
        db.select().from(meta),
        db.select().from(encryptedFiles),
      ]);

      return { meta: metaRows, encryptedFiles: fileRows };
    } catch (error) {
      logger.error("Failed to export vault database snapshot:", error);
      return { meta: [], encryptedFiles: [] };
    }
  };

  public serializeDatabase = async (): Promise<Uint8Array | null> => {
    try {
      await this.waitUntilLoaded();
      const db = this.#getDb();
      return await db.$client.serializeAsync();
    } catch (error) {
      logger.error("Failed to serialize vault database:", error);
      return null;
    }
  };

  public clearAllEncryptedFiles = async (): Promise<boolean> => {
    try {
      await this.waitUntilLoaded();
      const db = this.#getDb();
      await db.delete(encryptedFiles);
      return true;
    } catch (error) {
      logger.error("Failed to clear encrypted files table:", error);
      return false;
    }
  };

  public upsertImportedEncFile = async (
    folderId: string,
    encryptedFileUri: string,
    videoPreviewUri: string | null,
    createdAt?: string | null,
  ): Promise<boolean> => {
    try {
      await this.waitUntilLoaded();
      const db = this.#getDb();

      const [existing] = await db
        .select()
        .from(encryptedFiles)
        .where(eq(encryptedFiles.uri, encryptedFileUri))
        .limit(1);

      if (existing) {
        await db
          .update(encryptedFiles)
          .set({
            folderId,
            video: videoPreviewUri ?? existing.video,
          })
          .where(eq(encryptedFiles.uri, encryptedFileUri));
      } else {
        await db.insert(encryptedFiles).values({
          uri: encryptedFileUri,
          folderId,
          video: videoPreviewUri,
          ...(createdAt ? { createdAt } : {}),
        });
      }

      return true;
    } catch (error) {
      logger.error(
        "Failed to upsert imported encrypted file:",
        encryptedFileUri,
        error,
      );
      return false;
    }
  };

  constructor() {
    this.#initPromise = this._init();
  }
}

class VaultServiceManager {
  #service: VaultService | null = null;
  #timeoutId: number | null = null;

  public getService = () => {
    if (!this.#service) {
      this.#service = new VaultService();
    }
    if (this.#timeoutId) {
      Timers.clearTimeout(this.#timeoutId);
      this.#timeoutId = null;
    }
    return this.#service;
  };

  public cleanUp = async (
    afterTimeout?: () => Promise<void> | void,
    force?: boolean,
  ) => {
    if (this.#timeoutId !== null && !force) return;

    const func = async () => {
      await afterTimeout?.();
      this.#timeoutId = null;
      if (this.#service) {
        await this.#service.destroy();
        this.#service = null;
      }
    };
    if (force) return func();

    this.#timeoutId = Timers.setTimeout(func, 5 * 60 * 1000);
  };
}

export const vaultServiceManager = new VaultServiceManager();
