import {
  VaultSettings,
  VaultBackupManifest,
  VaultBackupFileEntry,
  VaultBackupImportMode,
  VaultBackupExportResult,
  VaultBackupImportResult,
  VaultBackupInspectResult,
} from "@types";
import * as ZIP from "react-native-zip-archive";
import { VaultDbService } from "./vaultBackup";
import * as ExpoFileSystem from "expo-file-system";
import * as DocumentPicker from "expo-document-picker";
import { NativeFunctionsModule } from "@modules";
import { Helper, URI_EXTENSION, EXTENSION_ENCRYPTED } from "@common";
import { Logger, sanitizeFileName, storageManagement } from "@utils";
import { encryptFile, decryptFile, getDefaultVaultDirectory } from "./vault";

const logger = new Logger("VaultBackupNative");

const MANIFEST_FILENAME = "manifest.json";
const PREVIEWS_DIR_NAME = "vault_previews";
const BACKUP_FILE_PREFIX = "vault-backup-";

const safeDecodeURIComponent = (value: string): string => {
  try {
    return decodeURIComponent(value);
  } catch {
    return value;
  }
};

const toNativePath = (uriOrPath: string): string => {
  const withoutScheme = uriOrPath.startsWith(URI_EXTENSION)
    ? uriOrPath.slice(URI_EXTENSION.length)
    : uriOrPath;
  return safeDecodeURIComponent(withoutScheme);
};

const createDir = (
  ...uris: (ExpoFileSystem.Directory | string)[]
): ExpoFileSystem.Directory => {
  const dir = new ExpoFileSystem.Directory(...uris);

  if (!dir.exists) dir.create({ idempotent: true, intermediates: true });

  return dir;
};

const deleteQuietly = (_: ExpoFileSystem.Directory | ExpoFileSystem.File) => {
  try {
    if (_.exists) _.delete();
  } catch {
    // Ignore error
  }
};

const buildBackupFileName = (): string => {
  const iso = new Date().toISOString().replace(/[:.]/g, "-").slice(0, 19);

  return `${BACKUP_FILE_PREFIX}${iso}.zip`;
};

const getVaultRootDirectory = async (): Promise<ExpoFileSystem.Directory> => {
  const configured = storageManagement.get("VAULT_DIRECTORY", "");

  if (configured) return createDir(configured);

  return await getDefaultVaultDirectory();
};

const getPreviewsRootDirectory = (): ExpoFileSystem.Directory => {
  return createDir(ExpoFileSystem.Paths.document, PREVIEWS_DIR_NAME);
};

const cleanupOldCacheBackupZips = () => {
  try {
    const cacheDir = new ExpoFileSystem.Directory(ExpoFileSystem.Paths.cache);
    for (const entry of cacheDir.list()) {
      if (
        entry instanceof ExpoFileSystem.File &&
        entry.name.startsWith(BACKUP_FILE_PREFIX) &&
        entry.name.endsWith(".zip")
      ) {
        deleteQuietly(entry);
      }
    }
  } catch {
    // Ignore errors
  }
};

const findFileInDirectory = (
  dir: ExpoFileSystem.Directory,
  fileName: string,
): ExpoFileSystem.File | undefined => {
  try {
    return dir
      .list()
      .find(
        (entry): entry is ExpoFileSystem.File =>
          entry instanceof ExpoFileSystem.File && entry.name === fileName,
      );
  } catch {
    return undefined;
  }
};

const copyFileToSafDestination = async (
  sourceFile: ExpoFileSystem.File,
  destDir: ExpoFileSystem.Directory,
  fileName: string,
): Promise<string> => {
  if (sourceFile.name === fileName) {
    try {
      await sourceFile.copy(destDir, { overwrite: true });
      const createdFile = findFileInDirectory(destDir, fileName);
      return createdFile?.uri ?? destDir.uri;
    } catch (error) {
      logger.warn(
        "Direct SAF directory copy failed, falling back to stream:",
        error,
      );
      const partialFile = findFileInDirectory(destDir, fileName);
      if (partialFile) deleteQuietly(partialFile);
    }
  }

  const destFile = destDir.createFile(fileName, "application/zip");
  await sourceFile.readableStream().pipeTo(destFile.writableStream());
  return destFile.uri;
};

const isValidManifest = (raw: unknown): raw is VaultBackupManifest => {
  if (!raw || typeof raw !== "object") return false;

  const obj = raw as Partial<VaultBackupManifest>;
  return (
    obj.version === 1 &&
    obj.platform !== undefined &&
    (obj.encryptionFormat === "android-chunked-gcm" ||
      obj.encryptionFormat === "electron-stream-gcm") &&
    typeof obj.passwords === "object" &&
    obj.passwords !== null &&
    Array.isArray(obj.folders) &&
    typeof obj.database === "object" &&
    obj.database !== null &&
    Array.isArray(obj.database.encryptedFiles)
  );
};

const resolveExtractedRootDir = (
  baseDir: ExpoFileSystem.Directory,
): ExpoFileSystem.Directory | null => {
  const rootManifest = new ExpoFileSystem.File(baseDir, MANIFEST_FILENAME);
  if (rootManifest.exists) return baseDir;

  try {
    for (const entry of baseDir.list()) {
      if (entry instanceof ExpoFileSystem.Directory) {
        const nestedManifest = new ExpoFileSystem.File(
          entry,
          MANIFEST_FILENAME,
        );
        if (nestedManifest.exists) return entry;
      }
    }
  } catch {
    // Ignore listing error
  }

  return null;
};

const decryptElectronStreamFile = async (
  inputUri: string,
  outputUri: string,
  password: string,
): Promise<boolean> => {
  try {
    const inputFile = new ExpoFileSystem.File(inputUri);
    if (!inputFile.exists) return false;

    return await NativeFunctionsModule.decryptElectronFile(
      toNativePath(inputUri),
      toNativePath(outputUri),
      password,
    );
  } catch (error) {
    logger.error("Failed decrypting electron stream file:", error);
    return false;
  }
};

export const exportVaultBackupNative = async (
  zipPassword: string,
  passwords: Record<string, string>,
  settings: VaultSettings,
  dbService: VaultDbService,
  onProgress?: (progress: number) => void,
): Promise<VaultBackupExportResult> => {
  let destDir: ExpoFileSystem.Directory | null;
  try {
    destDir = await ExpoFileSystem.Directory.pickDirectoryAsync();
  } catch {
    return { success: false, canceled: true };
  }
  if (!destDir) return { success: false, canceled: true };

  cleanupOldCacheBackupZips();

  const fileName = buildBackupFileName();
  const cacheZipFile = new ExpoFileSystem.File(
    ExpoFileSystem.Paths.cache,
    fileName,
  );

  let subscription: { remove: () => void } | null = null;
  let zipPollTimer: ReturnType<typeof setInterval> | null = null;
  let safCopyTimer: ReturnType<typeof setInterval> | null = null;
  let currentProgress = 0;

  const reportProgress = (value: number) => {
    const clamped = Math.max(0, Math.min(1, value));
    if (clamped <= currentProgress) return;
    currentProgress = clamped;
    onProgress?.(clamped);
  };

  const stagingDir = createDir(
    ExpoFileSystem.Paths.cache,
    `vault_backup_staging_${Date.now()}`,
  );

  try {
    const dbStagingDir = createDir(stagingDir, "db");
    const foldersStagingDir = createDir(stagingDir, "folders");
    const previewsStagingDir = createDir(stagingDir, "previews");

    const [vaultRootDir, dbBytes, dbSnapshot] = await Promise.all([
      getVaultRootDirectory(),
      dbService.serializeDatabase(),
      dbService.exportDatabaseSnapshot(),
    ]);

    if (dbBytes && dbBytes.length > 0) {
      const dbBackupFile = new ExpoFileSystem.File(dbStagingDir, "vault.db");
      dbBackupFile.write(dbBytes);
    }

    const dbRowByUri = new Map<
      string,
      (typeof dbSnapshot.encryptedFiles)[number]
    >();
    for (const row of dbSnapshot.encryptedFiles) {
      dbRowByUri.set(safeDecodeURIComponent(row.uri), row);
    }

    const folderSet = new Set<string>(Object.keys(passwords));
    try {
      for (const entry of vaultRootDir.list()) {
        if (entry instanceof ExpoFileSystem.Directory)
          folderSet.add(entry.name);
      }
    } catch {
      // Ignore errors
    }

    for (const row of dbSnapshot.encryptedFiles) {
      if (row.folderId) folderSet.add(row.folderId);
    }

    const allFolders = Array.from(folderSet);
    const manifestFiles: VaultBackupFileEntry[] = [];
    const stageTasks: Array<{
      folderId: string;
      entry: ExpoFileSystem.File;
      size: number;
    }> = [];

    for (const folderId of allFolders) {
      const sourceFolderDir = new ExpoFileSystem.Directory(
        vaultRootDir,
        folderId,
      );
      if (!sourceFolderDir.exists) continue;

      const entries = sourceFolderDir.list();
      for (const entry of entries) {
        if (!(entry instanceof ExpoFileSystem.File)) continue;
        if (entry.name.toLowerCase().endsWith(".tmp")) continue;
        stageTasks.push({
          folderId,
          entry,
          size: entry.size ?? 0,
        });
      }
    }

    const totalStageBytes = stageTasks.reduce(
      (sum, task) => sum + task.size,
      0,
    );
    const ensuredFolderDirs = new Set<string>();
    let stagedCount = 0;
    let stagedBytes = 0;
    let stagedPreviewBytes = 0;

    reportProgress(0.02);

    for (const { folderId, entry, size } of stageTasks) {
      const targetFolderStaging = createDir(foldersStagingDir, folderId);

      if (!ensuredFolderDirs.has(folderId)) {
        ensuredFolderDirs.add(folderId);
      }

      const targetEncFile = new ExpoFileSystem.File(
        targetFolderStaging,
        entry.name,
      );
      await entry.copy(targetEncFile, { overwrite: true });

      const matchedRow =
        dbRowByUri.get(safeDecodeURIComponent(entry.uri)) ??
        dbRowByUri.get(entry.uri);

      let previewRelativePath: string | null = null;
      if (matchedRow?.video) {
        try {
          const previewFile = new ExpoFileSystem.File(matchedRow.video);
          if (previewFile.exists) {
            const targetPreviewFolder = createDir(previewsStagingDir, folderId);

            const previewName = previewFile.name || `${entry.name}.jpg`;
            const targetPreviewFile = targetPreviewFolder.createFile(
              previewName,
              previewFile.type || null,
            );

            await previewFile.copy(targetPreviewFile, { overwrite: true });
            stagedPreviewBytes += previewFile.size ?? 0;
            previewRelativePath = `previews/${folderId}/${previewName}`;
          }
        } catch (error) {
          logger.warn("Skipping missing video preview:", error);
        }
      }

      manifestFiles.push({
        folderId,
        previewRelativePath,
        fileName: entry.name,
        createdAt: matchedRow?.createdAt ?? null,
        relativePath: `folders/${folderId}/${entry.name}`,
      });

      stagedCount++;
      stagedBytes += size;
      const stageRatio =
        totalStageBytes > 0
          ? stagedBytes / totalStageBytes
          : stagedCount / stageTasks.length;
      reportProgress(0.02 + stageRatio * 0.43);
    }

    reportProgress(0.45);

    const manifest: VaultBackupManifest = {
      settings,
      passwords,
      version: 1,
      folders: allFolders,
      platform: "native",
      createdAt: new Date().toISOString(),
      encryptionFormat: "android-chunked-gcm",
      database: {
        meta: dbSnapshot.meta,
        encryptedFiles: manifestFiles,
      },
    };

    const manifestFile = new ExpoFileSystem.File(stagingDir, MANIFEST_FILENAME);
    const manifestJson = JSON.stringify(manifest, null, 2);
    manifestFile.write(manifestJson);

    const totalStagingBytes = Math.max(
      1,
      totalStageBytes +
        (dbBytes?.length ?? 0) +
        stagedPreviewBytes +
        manifestJson.length,
    );

    subscription = ZIP.subscribe(({ progress }) => {
      const clampedZip = Math.max(0, Math.min(0.98, progress));
      reportProgress(0.45 + clampedZip * 0.39);
    });

    zipPollTimer = setInterval(() => {
      try {
        if (!cacheZipFile.exists) return;
        const currentZipSize = cacheZipFile.size ?? 0;

        if (currentZipSize <= 0) return;
        const byteRatio = Math.min(0.98, currentZipSize / totalStagingBytes);

        reportProgress(0.45 + byteRatio * 0.39);
      } catch {
        // Ignore errors
      }
    }, 250);

    try {
      await ZIP.zipWithPassword(
        toNativePath(stagingDir.uri),
        toNativePath(cacheZipFile.uri),
        zipPassword,
        "AES-256",
      );
    } finally {
      if (zipPollTimer) {
        clearInterval(zipPollTimer);
        zipPollTimer = null;
      }
    }

    reportProgress(0.85);

    safCopyTimer = setInterval(() => {
      reportProgress(currentProgress + (0.98 - currentProgress) * 0.2);
    }, 300);

    let destFileUri: string;
    try {
      destFileUri = await copyFileToSafDestination(
        cacheZipFile,
        destDir,
        fileName,
      );
    } finally {
      if (safCopyTimer) {
        clearInterval(safCopyTimer);
        safCopyTimer = null;
      }
    }

    reportProgress(1);

    return {
      success: true,
      filePath: destFileUri,
      cacheZipUri: cacheZipFile.uri,
      fileName,
      folderCount: allFolders.length,
      fileCount: manifestFiles.length,
    };
  } catch (error) {
    logger.error("Failed exporting native vault backup:", error);
    deleteQuietly(cacheZipFile);
    return {
      success: false,
      error: error instanceof Error ? error.message : String(error),
    };
  } finally {
    if (zipPollTimer) clearInterval(zipPollTimer);
    if (safCopyTimer) clearInterval(safCopyTimer);
    subscription?.remove();
    deleteQuietly(stagingDir);
  }
};

export const pickBackupZipNative = async (): Promise<string | null> => {
  try {
    const picked = await DocumentPicker.getDocumentAsync({
      type: [
        "application/zip",
        "application/x-zip-compressed",
        "application/octet-stream",
        "*/*",
      ],
      copyToCacheDirectory: true,
      multiple: false,
    });

    if (picked.canceled || !picked.assets?.[0]?.uri) return null;
    return picked.assets[0].uri;
  } catch (error) {
    logger.error("Failed picking backup ZIP:", error);
    return null;
  }
};

export const inspectVaultBackupNative = async (
  zipUri: string,
  zipPassword: string,
): Promise<VaultBackupInspectResult> => {
  const tempExtractDir = createDir(
    ExpoFileSystem.Paths.cache,
    `vault_backup_import_${Date.now()}`,
  );

  try {
    const nativeZipPath = toNativePath(zipUri);
    const nativeDestPath = toNativePath(tempExtractDir.uri);

    const isProtected = await ZIP.isPasswordProtected(nativeZipPath).catch(
      () => true,
    );

    if (isProtected) {
      await ZIP.unzipWithPassword(nativeZipPath, nativeDestPath, zipPassword);
    } else {
      await ZIP.unzip(nativeZipPath, nativeDestPath);
    }

    const rootDir = resolveExtractedRootDir(tempExtractDir);
    if (!rootDir) {
      deleteQuietly(tempExtractDir);
      return { success: false, invalidArchive: true };
    }

    const manifestFile = new ExpoFileSystem.File(rootDir, MANIFEST_FILENAME);
    const rawText = await manifestFile.text();
    const parsed: unknown = JSON.parse(rawText);

    if (!isValidManifest(parsed)) {
      deleteQuietly(tempExtractDir);
      return { success: false, invalidArchive: true };
    }

    return {
      success: true,
      tempDir: tempExtractDir.uri,
      manifest: parsed,
    };
  } catch (error) {
    deleteQuietly(tempExtractDir);
    const msg = error instanceof Error ? error.message : String(error);
    const code = (error as { code?: string })?.code;
    const isWrongPassword =
      code === "ERR_WRONG_PASSWORD" ||
      /wrong password|password|bad password/i.test(msg);

    if (isWrongPassword) {
      return { success: false, wrongPassword: true };
    }

    logger.error("Failed inspecting vault backup:", error);
    return { success: false, error: msg };
  }
};

export const cleanupTempBackupNative = async (
  tempDirUri: string,
): Promise<void> => {
  if (!tempDirUri) return;

  deleteQuietly(new ExpoFileSystem.Directory(tempDirUri));
};

export const applyImportedVaultBackupNative = async (
  tempDirUri: string,
  mode: VaultBackupImportMode,
  existingPasswords: Record<string, string>,
  existingSettings: VaultSettings,
  dbService: VaultDbService,
  onProgress?: (progress: number) => void,
): Promise<VaultBackupImportResult> => {
  const baseExtractDir = new ExpoFileSystem.Directory(tempDirUri);
  const rootDir = resolveExtractedRootDir(baseExtractDir);
  const workTempDir = createDir(
    ExpoFileSystem.Paths.cache,
    `vault_import_convert_${Date.now()}`,
  );

  try {
    if (!rootDir) {
      return { success: false, error: "Manifest not found" };
    }

    const manifestFile = new ExpoFileSystem.File(rootDir, MANIFEST_FILENAME);
    if (!manifestFile.exists) {
      return { success: false, error: "Manifest not found" };
    }

    const manifest = JSON.parse(
      await manifestFile.text(),
    ) as VaultBackupManifest;
    if (!isValidManifest(manifest)) {
      return { success: false, error: "Invalid manifest" };
    }

    const vaultRootDir = await getVaultRootDirectory();
    const previewsRootDir = getPreviewsRootDirectory();

    if (mode === "replace") {
      try {
        for (const entry of vaultRootDir.list()) {
          if (entry instanceof ExpoFileSystem.Directory) {
            deleteQuietly(entry);
          } else if (entry instanceof ExpoFileSystem.File) {
            deleteQuietly(entry);
          }
        }
      } catch {
        // Ignore cleanup errors
      }
      deleteQuietly(previewsRootDir);
      await dbService.clearAllEncryptedFiles();
    }

    const nextPasswords: Record<string, string> =
      mode === "replace" ? { ...manifest.passwords } : { ...existingPasswords };

    for (const [folderId, pass] of Object.entries(manifest.passwords)) {
      if (mode === "merge" && !nextPasswords[folderId]) {
        nextPasswords[folderId] = pass;
      }
    }

    const nextSettings: VaultSettings =
      mode === "replace"
        ? manifest.settings || existingSettings
        : existingSettings || manifest.settings;

    const allBackupFolders = Array.from(
      new Set([
        ...manifest.folders,
        ...Object.keys(manifest.passwords),
        ...manifest.database.encryptedFiles.map((f) => f.folderId),
      ]),
    );

    for (const folderId of allBackupFolders) {
      createDir(vaultRootDir, folderId);
    }

    const totalFiles = manifest.database.encryptedFiles.length;
    let processed = 0;
    let failedFiles = 0;
    let skippedFiles = 0;
    let importedFiles = 0;

    await Helper.Arrays.forEachQueue(
      2,
      manifest.database.encryptedFiles,
      async (entry) => {
        try {
          const segments = entry.relativePath.split("/").filter(Boolean);
          const sourceFile = new ExpoFileSystem.File(rootDir, ...segments);
          if (!sourceFile.exists) {
            failedFiles++;
            return;
          }

          const targetFolderDir = createDir(vaultRootDir, entry.folderId);

          const safeFileName = sanitizeFileName(
            entry.fileName.endsWith(EXTENSION_ENCRYPTED)
              ? entry.fileName
              : `${entry.fileName}${EXTENSION_ENCRYPTED}`,
          );
          const destFile = new ExpoFileSystem.File(
            targetFolderDir,
            safeFileName,
          );

          let previewDestUri: string | null = null;
          if (entry.previewRelativePath) {
            try {
              const previewSegments = entry.previewRelativePath
                .split("/")
                .filter(Boolean);
              const sourcePreview = new ExpoFileSystem.File(
                rootDir,
                ...previewSegments,
              );
              if (sourcePreview.exists) {
                const targetPreviewFolder = createDir(
                  previewsRootDir,
                  entry.folderId,
                );

                const targetPreview = new ExpoFileSystem.File(
                  targetPreviewFolder,
                  sourcePreview.name,
                );
                await sourcePreview.copy(targetPreview, { overwrite: true });
                previewDestUri = targetPreview.uri;
              }
            } catch {
              // Non-fatal preview error
            }
          }

          if (mode === "merge" && destFile.exists) {
            await dbService.upsertImportedEncFile(
              entry.folderId,
              destFile.uri,
              previewDestUri,
              entry.createdAt,
            );
            skippedFiles++;
            return;
          }

          const backupFolderPassword = manifest.passwords[entry.folderId];
          const targetFolderPassword =
            nextPasswords[entry.folderId] || backupFolderPassword;

          const needsCrossFormatConversion =
            manifest.encryptionFormat !== "android-chunked-gcm";
          const needsPasswordReencryption =
            Boolean(backupFolderPassword) &&
            Boolean(targetFolderPassword) &&
            backupFolderPassword !== targetFolderPassword;

          if (!needsCrossFormatConversion && !needsPasswordReencryption) {
            await sourceFile.copy(destFile, { overwrite: true });
            await dbService.upsertImportedEncFile(
              entry.folderId,
              destFile.uri,
              previewDestUri,
              entry.createdAt,
            );
            importedFiles++;
            return;
          }

          const sourcePassword = backupFolderPassword || targetFolderPassword;
          if (!sourcePassword || !targetFolderPassword) {
            failedFiles++;
            return;
          }

          const tempDecrypted = new ExpoFileSystem.File(
            workTempDir,
            `${Date.now()}_${Math.random().toString(36).slice(2)}_${safeFileName.replace(/\.enc$/i, "")}`,
          );

          try {
            const decryptedOk =
              manifest.encryptionFormat === "electron-stream-gcm"
                ? await decryptElectronStreamFile(
                    sourceFile.uri,
                    tempDecrypted.uri,
                    sourcePassword,
                  )
                : await decryptFile(
                    sourceFile.uri,
                    tempDecrypted.uri,
                    sourcePassword,
                  );

            if (!decryptedOk || !tempDecrypted.exists) {
              failedFiles++;
              return;
            }

            const encryptedOk = await encryptFile(
              tempDecrypted.uri,
              destFile.uri,
              targetFolderPassword,
            );
            if (!encryptedOk) {
              failedFiles++;
              return;
            }

            await dbService.upsertImportedEncFile(
              entry.folderId,
              destFile.uri,
              previewDestUri,
              entry.createdAt,
            );
            importedFiles++;
          } finally {
            deleteQuietly(tempDecrypted);
          }
        } catch (error) {
          logger.error("Failed importing backup file:", entry.fileName, error);
          failedFiles++;
        } finally {
          processed++;
          if (totalFiles > 0) {
            onProgress?.(processed / totalFiles);
          }
        }
      },
    );

    onProgress?.(1);

    return {
      failedFiles,
      nextSettings,
      skippedFiles,
      importedFiles,
      nextPasswords,
      success: true,
      importedFolders: allBackupFolders.length,
    };
  } catch (error) {
    logger.error("Failed applying imported backup on native:", error);
    return {
      error: error instanceof Error ? error.message : String(error),
      success: false,
    };
  } finally {
    deleteQuietly(workTempDir);
    deleteQuietly(baseExtractDir);
  }
};
