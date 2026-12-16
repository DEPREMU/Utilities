import {
  VaultSettings,
  VaultBackupManifest,
  VaultBackupFileEntry,
  VaultBackupImportMode,
  VaultBackupExportResult,
  VaultBackupImportResult,
  VaultBackupInspectResult,
} from "@types";
import path from "path";
import crypto from "node:crypto";
import dataApp from "./vars/variables";
import { Paths } from "./vars";
import { Logger } from "./logger";
import { path7za } from "7zip-bin";
import { execFile } from "node:child_process";
import { app, dialog } from "electron";
import { File, Helper, Directory, EXTENSION_ENCRYPTED } from "@common";
import { encryptionTask, getStorageValue, saveStorageValue } from "./storage";

const logger = new Logger("VaultBackupElectron");

const MANIFEST_FILENAME = "manifest.json";
const BACKUP_FILE_PREFIX = "vault-backup-";

const buildBackupFileName = (): string => {
  const iso = new Date().toISOString().replace(/[:.]/g, "-").slice(0, 19);
  return `${BACKUP_FILE_PREFIX}${iso}.zip`;
};

const ensureSafeVaultDirectory = async (): Promise<string | null> => {
  const existing = await getStorageValue("VAULT_DIRECTORY");
  if (existing) {
    const dir = new Directory(existing);
    if (!(await dir.exists())) await dir.mkdir({ recursive: true });
    return existing;
  }

  let baseDir = app.getPath("documents");
  if (!baseDir) baseDir = app.getPath("appData");
  if (!baseDir) baseDir = app.getPath("userData");
  if (!baseDir) return null;

  const safeDir = path.join(baseDir, "UtilitiesForPCSafe");
  const dir = new Directory(safeDir);
  if (!(await dir.exists())) {
    await dir.mkdir({ recursive: true });
    if (!(await dir.exists())) return null;
  }

  await saveStorageValue("VAULT_DIRECTORY", safeDir);
  return safeDir;
};

const isValidManifest = (raw: unknown): raw is VaultBackupManifest => {
  if (!raw || typeof raw !== "object") return false;
  const obj = raw as Partial<VaultBackupManifest>;
  return (
    obj.version === 1 &&
    (obj.platform === "native" || obj.platform === "electron") &&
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

const resolveExtractedRootDir = async (
  baseDir: string,
): Promise<string | null> => {
  const rootManifest = path.join(baseDir, MANIFEST_FILENAME);
  if (await new File(rootManifest).exists()) return baseDir;

  try {
    const entries = await new Directory(baseDir).readDir.withFileTypes();
    for (const entry of entries) {
      if (entry.isDirectory()) {
        const nestedPath = path.join(baseDir, entry.name);
        if (await new File(path.join(nestedPath, MANIFEST_FILENAME)).exists()) {
          return nestedPath;
        }
      }
    }
  } catch {
    // Ignore readDir errors
  }

  return null;
};

const sanitizeZipFileName = (name: string): string => {
  return name.replace(/[<>:"/\\|?*]/g, "_");
};

const run7zArgs = (
  args: string[],
): Promise<{ success: boolean; errorMessage?: string }> => {
  return new Promise((resolve) => {
    execFile(
      path7za,
      args,
      { windowsHide: true, maxBuffer: 1024 * 1024 * 16 },
      (error, stdout, stderr) => {
        if (!error) {
          resolve({ success: true });
          return;
        }

        const redactedArgs = args.map((arg) =>
          arg.startsWith("-p") ? "-p***" : arg,
        );
        const stderrText = String(stderr || "").trim();
        const stdoutText = String(stdout || "").trim();
        const details = stderrText || stdoutText || error.message;
        logger.error("7za command failed:", {
          code: error.code,
          args: redactedArgs,
          stderr: stderrText,
          stdout: stdoutText,
        });
        resolve({ success: false, errorMessage: details });
      },
    );
  });
};

export const exportVaultBackupElectron = async (
  zipPassword: string,
  passwords: Record<string, string>,
  settings: VaultSettings,
): Promise<VaultBackupExportResult> => {
  const destDir = await Paths.askPath();
  if (!destDir) return { success: false, canceled: true };

  const vaultDir = await ensureSafeVaultDirectory();
  if (!vaultDir) {
    return { success: false, error: "Could not resolve vault directory." };
  }

  const stagingDir = path.join(
    Paths.TEMP,
    `vault-backup-staging-${Date.now()}`,
  );
  const fileName = buildBackupFileName();
  const outputZipPath = path.join(destDir, fileName);

  try {
    await new Directory(stagingDir).mkdir({ recursive: true });
    const foldersStagingDir = path.join(stagingDir, "folders");
    await new Directory(foldersStagingDir).mkdir({ recursive: true });

    const dirEntries = await new Directory(vaultDir).readDir.withFileTypes();
    const folderSet = new Set<string>(Object.keys(passwords));
    for (const entry of dirEntries) {
      if (entry.isDirectory()) folderSet.add(entry.name);
    }

    const allFolders = Array.from(folderSet);
    const manifestFiles: VaultBackupFileEntry[] = [];

    for (const folderId of allFolders) {
      const sourceFolderPath = path.join(vaultDir, folderId);
      const sourceFolderDir = new Directory(sourceFolderPath);
      if (!(await sourceFolderDir.exists())) continue;

      const targetFolderStaging = path.join(foldersStagingDir, folderId);
      await new Directory(targetFolderStaging).mkdir({ recursive: true });

      const files = await sourceFolderDir.readDir.withFileTypes();
      for (const fileEntry of files) {
        if (!fileEntry.isFile()) continue;
        if (fileEntry.name.toLowerCase().endsWith(".tmp")) continue;

        const sourceFilePath = path.join(sourceFolderPath, fileEntry.name);
        const destFilePath = path.join(targetFolderStaging, fileEntry.name);
        const copied = await new File(sourceFilePath).copyFile(destFilePath);
        if (copied instanceof Error) continue;

        manifestFiles.push({
          relativePath: `folders/${folderId}/${fileEntry.name}`,
          fileName: fileEntry.name,
          folderId,
          createdAt: new Date().toISOString(),
          previewRelativePath: null,
        });
      }
    }

    const manifest: VaultBackupManifest = {
      version: 1,
      platform: "electron",
      encryptionFormat: "electron-stream-gcm",
      createdAt: new Date().toISOString(),
      settings,
      passwords,
      folders: allFolders,
      database: {
        meta: [{ key: "version", value: "1.0.0" }],
        encryptedFiles: manifestFiles,
      },
    };

    await new File(path.join(stagingDir, MANIFEST_FILENAME)).writeFile(
      JSON.stringify(manifest, null, 2),
      "utf8",
    );

    const zipResult = await run7zArgs([
      "a",
      "-tzip",
      "-mem=AES256",
      `-p${zipPassword}`,
      "-r",
      "-y",
      outputZipPath,
      path.join(stagingDir, "*"),
    ]);
    if (!zipResult.success) {
      logger.error("Error creating vault backup ZIP:", zipResult.errorMessage);
      return {
        success: false,
        error: zipResult.errorMessage || "Failed to create ZIP archive.",
      };
    }

    return {
      success: true,
      filePath: outputZipPath,
      fileName,
      folderCount: allFolders.length,
      fileCount: manifestFiles.length,
    };
  } catch (error) {
    logger.error("Error exporting vault backup on Electron:", error);
    return {
      success: false,
      error: error instanceof Error ? error.message : String(error),
    };
  } finally {
    await new Directory(stagingDir).rm({ recursive: true, force: true });
  }
};

export const pickBackupZipElectron = async (): Promise<string | null> => {
  try {
    const mainWindow = dataApp.getValue("mainWindow");
    if (!mainWindow) return null;

    const result = await dialog.showOpenDialog(mainWindow, {
      properties: ["openFile"],
      filters: [{ name: "ZIP Archives", extensions: ["zip"] }],
    });

    if (result.canceled || !result.filePaths.length) return null;
    return result.filePaths[0];
  } catch (error) {
    logger.error("Error picking backup ZIP:", error);
    return null;
  }
};

export const inspectVaultBackupElectron = async (
  zipPath: string,
  zipPassword: string,
): Promise<VaultBackupInspectResult> => {
  const tempExtractDir = path.join(
    Paths.TEMP,
    `vault-backup-import-${Date.now()}`,
  );

  try {
    await new Directory(tempExtractDir).mkdir({ recursive: true });

    const extractResult = await run7zArgs([
      "x",
      zipPath,
      `-p${zipPassword}`,
      "-aoa",
      `-o${tempExtractDir}`,
      "-y",
    ]);

    if (!extractResult.success) {
      await new Directory(tempExtractDir).rm({ recursive: true, force: true });
      const msg = extractResult.errorMessage || "";
      const isWrongPassword =
        /wrong password|data error in encrypted file|headers error|cannot open encrypted/i.test(
          msg,
        );

      if (isWrongPassword) {
        return { success: false, wrongPassword: true };
      }

      logger.error("Failed extracting backup ZIP:", msg);
      return { success: false, error: msg };
    }

    const rootDir = await resolveExtractedRootDir(tempExtractDir);
    if (!rootDir) {
      await new Directory(tempExtractDir).rm({ recursive: true, force: true });
      return { success: false, invalidArchive: true };
    }

    const rawManifest = await new File(
      path.join(rootDir, MANIFEST_FILENAME),
    ).readFile("utf8");
    const parsed: unknown = JSON.parse(rawManifest);

    if (!isValidManifest(parsed)) {
      await new Directory(tempExtractDir).rm({ recursive: true, force: true });
      return { success: false, invalidArchive: true };
    }

    return {
      success: true,
      tempDir: tempExtractDir,
      manifest: parsed,
    };
  } catch (error) {
    await new Directory(tempExtractDir).rm({ recursive: true, force: true });
    logger.error("Failed inspecting vault backup on Electron:", error);
    return {
      success: false,
      error: error instanceof Error ? error.message : String(error),
    };
  }
};

export const cleanupTempBackupElectron = async (
  tempDir: string,
): Promise<void> => {
  if (!tempDir) return;
  await new Directory(tempDir).rm({ recursive: true, force: true });
};

export const applyImportedVaultBackupElectron = async (
  tempDir: string,
  mode: VaultBackupImportMode,
  existingPasswords: Record<string, string>,
  existingSettings: VaultSettings,
): Promise<VaultBackupImportResult> => {
  const workTempDir = path.join(
    Paths.TEMP,
    `vault-import-convert-${Date.now()}`,
  );

  try {
    const rootDir = await resolveExtractedRootDir(tempDir);
    if (!rootDir) {
      return { success: false, error: "Manifest not found" };
    }

    const rawManifest = await new File(
      path.join(rootDir, MANIFEST_FILENAME),
    ).readFile("utf8");
    const manifest = JSON.parse(rawManifest) as VaultBackupManifest;
    if (!isValidManifest(manifest)) {
      return { success: false, error: "Invalid manifest" };
    }

    const vaultDir = await ensureSafeVaultDirectory();
    if (!vaultDir) {
      return { success: false, error: "Could not resolve vault directory." };
    }

    await new Directory(workTempDir).mkdir({ recursive: true });

    if (mode === "replace") {
      const existingEntries = await new Directory(
        vaultDir,
      ).readDir.withFileTypes();
      for (const entry of existingEntries) {
        const entryPath = path.join(vaultDir, entry.name);
        if (entry.isDirectory()) {
          await new Directory(entryPath).rm({ recursive: true, force: true });
        } else {
          await new File(entryPath).rm({ force: true });
        }
      }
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
      await new Directory(path.join(vaultDir, folderId)).mkdir({
        recursive: true,
      });
    }

    let importedFiles = 0;
    let skippedFiles = 0;
    let failedFiles = 0;

    await Helper.Arrays.forEachQueue(
      2,
      manifest.database.encryptedFiles,
      async (entry) => {
        try {
          const sourcePath = path.join(
            rootDir,
            ...entry.relativePath.split("/").filter(Boolean),
          );
          if (!(await new File(sourcePath).exists())) {
            failedFiles++;
            return;
          }

          const targetFolderPath = path.join(vaultDir, entry.folderId);
          await new Directory(targetFolderPath).mkdir({ recursive: true });

          const safeName = sanitizeZipFileName(
            entry.fileName.endsWith(EXTENSION_ENCRYPTED)
              ? entry.fileName
              : `${entry.fileName}${EXTENSION_ENCRYPTED}`,
          );
          const destPath = path.join(targetFolderPath, safeName);

          if (mode === "merge" && (await new File(destPath).exists())) {
            skippedFiles++;
            return;
          }

          const backupFolderPassword = manifest.passwords[entry.folderId];
          const targetFolderPassword =
            nextPasswords[entry.folderId] || backupFolderPassword;

          const needsCrossFormatConversion =
            manifest.encryptionFormat !== "electron-stream-gcm";
          const needsPasswordReencryption =
            Boolean(backupFolderPassword) &&
            Boolean(targetFolderPassword) &&
            backupFolderPassword !== targetFolderPassword;

          if (!needsCrossFormatConversion && !needsPasswordReencryption) {
            const copied = await new File(sourcePath).copyFile(destPath);
            if (copied instanceof Error) failedFiles++;
            else importedFiles++;
            return;
          }

          const sourcePassword = backupFolderPassword || targetFolderPassword;
          if (!sourcePassword || !targetFolderPassword) {
            failedFiles++;
            return;
          }

          const tempDecPath = path.join(
            workTempDir,
            `${crypto.randomUUID()}_${safeName.replace(/\.enc$/i, "")}`,
          );

          try {
            const decRes = await encryptionTask.getResult({
              functionName:
                manifest.encryptionFormat === "android-chunked-gcm"
                  ? "decryptAndroidChunkedFile"
                  : "decryptFile",
              data: {
                password: sourcePassword,
                inputPath: sourcePath,
                outputPath: tempDecPath,
              },
            });

            if (decRes instanceof Error || !decRes) {
              failedFiles++;
              return;
            }

            const encRes = await encryptionTask.getResult({
              functionName: "encryptFile",
              data: {
                password: targetFolderPassword,
                inputPath: tempDecPath,
                outputPath: destPath,
              },
            });

            if (encRes instanceof Error || !encRes) {
              failedFiles++;
              return;
            }

            importedFiles++;
          } finally {
            await new File(tempDecPath).rm({ force: true });
          }
        } catch (error) {
          logger.error(
            `Failed importing backup file ${entry.fileName}:`,
            error,
          );
          failedFiles++;
        }
      },
    );

    return {
      success: true,
      importedFolders: allBackupFolders.length,
      importedFiles,
      skippedFiles,
      failedFiles,
      nextPasswords,
      nextSettings,
    };
  } catch (error) {
    logger.error("Failed applying imported vault backup:", error);
    return {
      success: false,
      error: error instanceof Error ? error.message : String(error),
    };
  } finally {
    await new Directory(workTempDir).rm({ recursive: true, force: true });
    await new Directory(tempDir).rm({ recursive: true, force: true });
  }
};
