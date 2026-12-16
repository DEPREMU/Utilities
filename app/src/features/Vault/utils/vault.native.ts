import {
  Timers,
  Helper,
  Validations,
  URI_EXTENSION,
  EXTENSION_ENCRYPTED,
  getMimeTypeFromExtension,
} from "@common";
import {
  ZipFile,
  FileInfo,
  UnzipFile,
  FolderFiles,
  HasPasswordZIP,
  GetFoldersVault,
  ReadVaultTextFile,
  GetImageFromVideo,
  WriteVaultTextFile,
  InspectVaultTextFile,
  GetDecryptedFolderDirectory,
  ClearDecryptedFolderDirectory,
} from "@types";
import * as ZIP from "react-native-zip-archive";
import { Directories } from "@/utils/cross/platform.native";
import * as ExpoFileSystem from "expo-file-system";
import { createThumbnail } from "react-native-create-thumbnail";
import { NativeFunctionsModule } from "@modules";
import { Logger, sanitizeFileName, storageManagement } from "@utils";
import { FetchFileInfo, DecryptFolderFiles, ActionWithVaultItem } from "@types";

const logger = new Logger("FunctionsVaultNative");

type ProgressCallback = (percentage: number) => void;

const safeDecodeURIComponent = (value: string): string => {
  try {
    return decodeURIComponent(value);
  } catch {
    return value;
  }
};

const decodeUriFully = (value: string): string => {
  let current = value;
  for (let i = 0; i < 2; i++) {
    const decoded = safeDecodeURIComponent(current);
    if (decoded === current) break;
    current = decoded;
  }
  return current;
};

const toNativePath = (uriOrPath: string): string => {
  const withoutScheme = uriOrPath.startsWith(URI_EXTENSION)
    ? uriOrPath.slice(URI_EXTENSION.length)
    : uriOrPath;
  return safeDecodeURIComponent(withoutScheme);
};

export const getDecryptedFolderDirectory: GetDecryptedFolderDirectory = () => {
  return new ExpoFileSystem.Directory(
    ExpoFileSystem.Paths.cache,
    Directories.DECRYPTED,
  );
};

export const clearDecryptedFolderDirectory: ClearDecryptedFolderDirectory =
  async () => {
    const outputDir = getDecryptedFolderDirectory();

    try {
      if (!outputDir.exists) return;

      outputDir.delete();
    } catch (error) {
      logger.error("Error clearing decrypted folder directory:", error);
    }
  };

export const encryptFile = async (
  inputPath: string,
  outputPath: string,
  password: string,
  onProgress?: ProgressCallback,
): Promise<boolean> => {
  if (!inputPath.startsWith(URI_EXTENSION))
    inputPath = URI_EXTENSION + inputPath;
  if (!outputPath.startsWith(URI_EXTENSION))
    outputPath = URI_EXTENSION + outputPath;

  let removeListener = () => {};

  try {
    const file = new ExpoFileSystem.File(inputPath);
    if (!file.exists) return false;

    const cleanedInputPath = toNativePath(inputPath);
    const cleanedOutputPath = toNativePath(outputPath);

    if (onProgress) {
      removeListener = NativeFunctionsModule.subscribeToProgressEncrypt(
        (per, uri) => {
          if (uri === cleanedInputPath) onProgress(per);
        },
      );
    }

    const success = await NativeFunctionsModule.encryptFile(
      cleanedInputPath,
      cleanedOutputPath,
      password,
    );

    return success;
  } catch (error) {
    logger.error("Encryption failed:", error);

    return false;
  } finally {
    removeListener();
  }
};

export const decryptFile = async (
  inputPath: string,
  outputPath: string,
  password: string,
  onProgress?: ProgressCallback,
): Promise<boolean> => {
  if (!inputPath.startsWith(URI_EXTENSION))
    inputPath = URI_EXTENSION + inputPath;
  if (!outputPath.startsWith(URI_EXTENSION))
    outputPath = URI_EXTENSION + outputPath;

  let remove = () => {};

  let outputFile: ExpoFileSystem.File | null = null;

  try {
    const inputFile = new ExpoFileSystem.File(inputPath);
    outputFile = new ExpoFileSystem.File(outputPath);

    if (!inputFile.exists) {
      try {
        if (outputFile.exists) outputFile.delete();
      } catch {
        // Ignore error
      }
      return false;
    }
    if (outputFile.exists) return true;

    const cleanedInputPath = toNativePath(inputPath);
    const cleanedOutputPath = toNativePath(outputPath);

    if (onProgress) {
      remove = NativeFunctionsModule.subscribeToProgressDecrypt((per, uri) => {
        if (uri !== cleanedInputPath) return;
        if (Number.isNaN(per) || !Number.isFinite(per)) return;
        if (per < 0 || per > 100) return;

        onProgress(per);
      });
    }

    const success = await NativeFunctionsModule.decryptFile(
      cleanedInputPath,
      cleanedOutputPath,
      password,
    );

    if (!success) {
      try {
        if (outputFile.exists) outputFile.delete();
      } catch {
        // Ignore error
      }
    }

    return success;
  } catch (error) {
    logger.error("Decryption failed:", error);
    try {
      if (outputFile?.exists) outputFile.delete();
    } catch {
      // Ignore error
    }

    return false;
  } finally {
    remove();
  }
};

export const decryptFolderFiles: DecryptFolderFiles = async (
  folder,
  password,
  onDecryptedFile,
  onProgress,
  onFailedFile,
) => {
  if (!folder.startsWith(URI_EXTENSION)) folder = URI_EXTENSION + folder;

  try {
    const files = new ExpoFileSystem.Directory(folder).list();

    const outputDir = getDecryptedFolderDirectory();

    try {
      if (!outputDir.exists)
        outputDir.create({
          idempotent: true,
          intermediates: true,
        });
    } catch {
      // Ignore errors
    }

    const decryptedFiles: FolderFiles = [];

    await Helper.Arrays.forEachQueue(3, files, async (file) => {
      if (!(file instanceof ExpoFileSystem.File)) return;
      if (file.name.toLowerCase().endsWith(".tmp")) return;

      const decodedName = decodeUriFully(file.name);
      const finalFilename = sanitizeFileName(
        decodedName.replace(/\.enc$/i, ""),
      );

      const fileDecrypted: FolderFiles[number] = {
        uri: "",
        size: file.size,
        name: finalFilename,
        mimeType: getMimeTypeFromExtension(
          finalFilename.split(".").pop() || "",
        ),
        originalUri: file.uri,
        decrypting: false,
        decryptError: false,
      };

      try {
        const outputPath = new ExpoFileSystem.File(outputDir, finalFilename)
          .uri;

        const success = await decryptFile(
          fileDecrypted.originalUri,
          outputPath,
          password,
          (progress) => onProgress?.(fileDecrypted.originalUri, progress),
        );

        if (!success) {
          const failedFile: FolderFiles[number] = {
            ...fileDecrypted,
            uri: "",
            decrypting: false,
            decryptError: true,
          };
          decryptedFiles.push(failedFile);
          onFailedFile?.(failedFile);
          return;
        }

        fileDecrypted.uri = outputPath;

        decryptedFiles.push(fileDecrypted);
        if (onDecryptedFile) onDecryptedFile(fileDecrypted);

        await Timers.sleep(10);
      } catch (error) {
        logger.error(`Error decrypting file ${file.name}:`, error);
        const failedFile: FolderFiles[number] = {
          ...fileDecrypted,
          uri: "",
          decrypting: false,
          decryptError: true,
        };
        decryptedFiles.push(failedFile);
        onFailedFile?.(failedFile);
      }
    });

    return decryptedFiles.filter((f): f is FolderFiles[number] => !!f);
  } catch (error) {
    logger.error("Error decrypting folder files:", error);
    return [];
  }
};

export const decryptSingleVaultFile = async (
  item: FolderFiles[number],
  password: string,
): Promise<{ success: boolean; item?: FolderFiles[number] }> => {
  try {
    const outputDir = getDecryptedFolderDirectory();
    if (!outputDir.exists)
      outputDir.create({
        idempotent: true,
        intermediates: true,
      });

    const sourceFile = new ExpoFileSystem.File(item.originalUri);
    const decodedName = decodeUriFully(sourceFile.name);
    const finalFilename =
      sanitizeFileName(decodedName.replace(/\.enc$/i, "")) || item.name;
    const outputFile = new ExpoFileSystem.File(outputDir, finalFilename);

    try {
      if (outputFile.exists) outputFile.delete();
    } catch {
      // Ignore error
    }

    const success = await decryptFile(
      item.originalUri,
      outputFile.uri,
      password,
    );

    if (!success) return { success: false };

    const info = outputFile.info();
    const mimeType =
      item.mimeType ||
      getMimeTypeFromExtension(finalFilename.split(".").pop() || "");

    return {
      success: true,
      item: {
        ...item,
        uri: outputFile.uri,
        name: finalFilename,
        size: info.size ?? item.size ?? 0,
        mimeType,
        decrypting: false,
        decryptError: false,
      },
    };
  } catch (error) {
    logger.error(`Error decrypting single file ${item.name}:`, error);
    return { success: false };
  }
};

export const reencryptVaultFile = async (
  sourceDecryptedUri: string,
  targetEncryptedUri: string,
  password: string,
): Promise<boolean> => {
  const tempDir = new ExpoFileSystem.Directory(
    ExpoFileSystem.Paths.cache,
    "temp_vault_reencrypt",
  );

  try {
    if (!tempDir.exists) {
      tempDir.create({
        idempotent: true,
        intermediates: true,
      });
    }
  } catch {
    // Ignore error
  }

  const tempEncFile = new ExpoFileSystem.File(
    tempDir,
    `${Date.now()}_${Math.random().toString(36).slice(2)}.enc.tmp`,
  );

  try {
    const success = await encryptFile(
      sourceDecryptedUri,
      tempEncFile.uri,
      password,
    );
    if (!success || !tempEncFile.exists) return false;

    const destFile = new ExpoFileSystem.File(targetEncryptedUri);
    await tempEncFile.copy(destFile, { overwrite: true });
    return true;
  } catch (error) {
    logger.error(`Error re-encrypting file ${targetEncryptedUri}:`, error);
    return false;
  } finally {
    try {
      if (tempEncFile.exists) tempEncFile.delete();
    } catch {
      // Ignore error
    }
  }
};

export const changeFolderPasswordNative = async (
  folderUri: string,
  previousPassword: string,
  newPassword: string,
): Promise<{ updated: number; failedUris: string[] }> => {
  const failedUris: string[] = [];
  let updated = 0;

  const tempDir = new ExpoFileSystem.Directory(
    ExpoFileSystem.Paths.cache,
    `temp_folder_reencrypt_${Date.now()}`,
  );

  try {
    if (!tempDir.exists) {
      tempDir.create({
        idempotent: true,
        intermediates: true,
      });
    }

    const folderDir = new ExpoFileSystem.Directory(folderUri);
    if (!folderDir.exists) return { updated: 0, failedUris: [] };

    const entries = folderDir
      .list()
      .filter(
        (entry): entry is ExpoFileSystem.File =>
          entry instanceof ExpoFileSystem.File &&
          !entry.name.toLowerCase().endsWith(".tmp"),
      );

    await Helper.Arrays.forEachQueue(2, entries, async (encFile) => {
      const decodedName = decodeUriFully(encFile.name);
      const plainName = sanitizeFileName(decodedName.replace(/\.enc$/i, ""));
      const tempDecFile = new ExpoFileSystem.File(
        tempDir,
        `${Date.now()}_${Math.random().toString(36).slice(2)}_${plainName}`,
      );

      try {
        const decrypted = await decryptFile(
          encFile.uri,
          tempDecFile.uri,
          previousPassword,
        );
        if (!decrypted) {
          failedUris.push(encFile.uri);
          return;
        }

        const reencrypted = await reencryptVaultFile(
          tempDecFile.uri,
          encFile.uri,
          newPassword,
        );
        if (reencrypted) updated++;
        else failedUris.push(encFile.uri);
      } catch (error) {
        logger.error(
          `Error updating password for vault file ${encFile.name}:`,
          error,
        );
        failedUris.push(encFile.uri);
      } finally {
        try {
          if (tempDecFile.exists) tempDecFile.delete();
        } catch {
          // Ignore error
        }
      }
    });
  } catch (error) {
    logger.error("Error changing folder password:", error);
  } finally {
    try {
      if (tempDir.exists) tempDir.delete();
    } catch {
      // Ignore error
    }
  }

  return { updated, failedUris };
};

export const actionWithVaultItem: ActionWithVaultItem = async (
  action,
  item,
  targetFolderId,
) => {
  try {
    const directory = storageManagement.get("VAULT_DIRECTORY", "");

    const targetDir = new ExpoFileSystem.Directory(directory, targetFolderId);
    try {
      if (!targetDir.exists)
        targetDir.create({
          idempotent: true,
          intermediates: true,
        });
    } catch {
      return { success: false, error: "Failed to create target folder." };
    }

    const oldFile = new ExpoFileSystem.File(item.originalUri);
    const newFile = new ExpoFileSystem.File(targetDir, item.name);

    if (action === "copy") oldFile.copy(newFile);
    else if (action === "move") oldFile.move(newFile);
    else return { success: false, error: "Invalid action." };

    return { success: true };
  } catch (error) {
    logger.error(`Error performing ${action} on vault item:`, error);
    return { success: false, error: "An error occurred." };
  }
};

export const renameVaultItem = async (
  item: FolderFiles[number],
  newName: string,
): Promise<{ success: boolean; error?: string }> => {
  try {
    const file = new ExpoFileSystem.File(item.originalUri);
    const baseName = newName.endsWith(EXTENSION_ENCRYPTED)
      ? newName
      : newName + EXTENSION_ENCRYPTED;
    file.rename(sanitizeFileName(baseName));

    return { success: true };
  } catch (error) {
    logger.error(`Error renaming vault item:`, error);
    return { success: false, error: "An error occurred." };
  }
};

export const fetchFileInfo: FetchFileInfo = async (uri) => {
  try {
    const fileInfo = new ExpoFileSystem.File(uri).info();

    if (!fileInfo.exists) return null;

    const name = uri.split("/").pop() || "";
    const mimeType = getMimeTypeFromExtension(uri.split(".").pop() || "");

    const info: FileInfo = {
      size: fileInfo.size || 0,
      ...(mimeType ? { mimeType } : {}),
      createdAt: fileInfo.creationTime
        ? new Date(fileInfo.creationTime)
        : new Date(),
      modifiedAt: fileInfo.modificationTime
        ? new Date(fileInfo.modificationTime)
        : new Date(),
      uri,
      name,
      extension: name.includes(".") ? name.split(".").pop() || "" : "",
    };

    return info;
  } catch {
    return null;
  }
};

export const hasPasswordZIP: HasPasswordZIP = async (zipPath) => {
  try {
    return await ZIP.isPasswordProtected(zipPath);
  } catch (error) {
    logger.error("Error checking if ZIP has password:", error);
    return false;
  }
};

export const zipFile: ZipFile = async (files, onProgress, password, onZip) => {
  const tempDir = new ExpoFileSystem.Directory(
    ExpoFileSystem.Paths.cache,
    Directories.TEMP_ZIP,
  );

  try {
    if (!tempDir.exists)
      tempDir.create({
        idempotent: true,
        intermediates: true,
      });
  } catch {
    // Ignore errors
  }

  await Helper.Arrays.forEachQueue(3, files, async (f) => {
    try {
      const file = new ExpoFileSystem.File(f);
      const destFile = new ExpoFileSystem.File(tempDir, file.name);

      if (!destFile.exists) await file.copy(destFile);
    } catch (error) {
      logger.error(`Error copying file ${f} to temp directory:`, error);
    }
  });

  const sub = ZIP.subscribe(({ progress }) => {
    onProgress(progress);
  });

  const source = decodeURIComponent(
    tempDir.uri.startsWith(URI_EXTENSION)
      ? tempDir.uri.slice(URI_EXTENSION.length)
      : tempDir.uri,
  );
  const zip = new ExpoFileSystem.File(ExpoFileSystem.Paths.cache, "temp.zip")
    .uri;

  const outputPath = decodeURIComponent(
    zip.startsWith(URI_EXTENSION) ? zip.slice(URI_EXTENSION.length) : zip,
  );

  try {
    let path = "";
    if (password)
      path = await ZIP.zipWithPassword(source, outputPath, password);
    else path = await ZIP.zip(source, outputPath);

    path = path.startsWith(URI_EXTENSION) ? path : URI_EXTENSION + path;

    onZip?.(path, () => {
      try {
        new ExpoFileSystem.File(path).delete();
      } catch {
        // Ignore errors
      }
    });

    try {
      sub.remove();
      tempDir.delete();
    } catch {
      // Ignore errors
    }

    return path;
  } catch (error) {
    logger.error("Error getting ZIP file list:", error);
    return "";
  }
};

export const unzipFile: UnzipFile = async (
  zipPath,
  outputFolderPath,
  onPasswordRequired?,
) => {
  try {
    zipPath = decodeURIComponent(zipPath);
    outputFolderPath = decodeURIComponent(outputFolderPath);

    zipPath = zipPath.startsWith(URI_EXTENSION)
      ? zipPath.slice(URI_EXTENSION.length)
      : zipPath;
    outputFolderPath = outputFolderPath.startsWith(URI_EXTENSION)
      ? outputFolderPath.slice(URI_EXTENSION.length)
      : outputFolderPath;

    const isProtected = await ZIP.isPasswordProtected(zipPath);
    let password: string | undefined | null;
    if (isProtected) {
      password = await onPasswordRequired?.();
      if (!password) return [];
    }

    let extractedPath = "";
    if (password)
      extractedPath = await ZIP.unzipWithPassword(
        zipPath,
        outputFolderPath,
        password,
      );
    else extractedPath = await ZIP.unzip(zipPath, outputFolderPath);

    const files = new ExpoFileSystem.Directory(extractedPath).list();
    return files.map((f) => f.uri);
  } catch (error) {
    logger.error("Error getting UNZIP file list:", error);
    return [];
  }
};

export const getDefaultVaultDirectory =
  async (): Promise<ExpoFileSystem.Directory> => {
    let directory = storageManagement.get("VAULT_DIRECTORY");
    if (!directory) {
      directory = new ExpoFileSystem.Directory(
        ExpoFileSystem.Paths.document.uri,
        Directories.VAULT,
      ).uri;
    }

    const vaultDir = new ExpoFileSystem.Directory(directory);

    try {
      if (!vaultDir.exists)
        vaultDir.create({
          idempotent: true,
          intermediates: true,
        });
    } catch {
      // Ignore errors
    }

    return vaultDir;
  };

export const getFoldersVault: GetFoldersVault = async () => {
  try {
    const directory = storageManagement.get("VAULT_DIRECTORY");

    const vaultDir = directory
      ? new ExpoFileSystem.Directory(directory)
      : await getDefaultVaultDirectory();

    const items = vaultDir.list();

    const folders = items
      .filter((item) => {
        try {
          return new ExpoFileSystem.Directory(item.uri).exists;
        } catch {
          return false;
        }
      })
      .map((folder) => new ExpoFileSystem.Directory(folder.uri).name);

    return folders;
  } catch {
    return [];
  }
};

export const getImageFromVideo: GetImageFromVideo = async (videoUri) => {
  try {
    if (!new ExpoFileSystem.File(videoUri).exists) return null;

    const thumbnail = await createThumbnail({
      url: videoUri,
    });

    if (new ExpoFileSystem.File(thumbnail.path).exists) {
      return thumbnail.path;
    } else {
      logger.error("Thumbnail file does not exist after creation:", thumbnail);
      return null;
    }
  } catch (error) {
    logger.error("Error getting image from video:", error);
    return null;
  }
};

const TEXT_SAMPLE_BYTES = 8192;

export const inspectVaultTextFile: InspectVaultTextFile = async (uri) => {
  try {
    const file = new ExpoFileSystem.File(uri);
    const info = file.info();
    if (!info.exists) return null;

    const size = info.size || 0;
    if (size === 0) return { size: 0, isBinary: false };

    const handle = file.open();
    try {
      const sample = await handle.readBytes(Math.min(TEXT_SAMPLE_BYTES, size));
      return {
        size,
        isBinary: Validations.isBinaryBytes(sample),
      };
    } finally {
      handle.close();
    }
  } catch (error) {
    logger.error("Error inspecting vault text file:", error);
    return null;
  }
};

export const readVaultTextFile: ReadVaultTextFile = async (uri) => {
  try {
    const file = new ExpoFileSystem.File(uri);
    if (!file.exists) return null;

    return await file.text();
  } catch (error) {
    logger.error("Error reading vault text file:", error);
    return null;
  }
};

export const writeVaultTextFile: WriteVaultTextFile = async (uri, content) => {
  try {
    const file = new ExpoFileSystem.File(uri);
    await file.write(content);
    return true;
  } catch (error) {
    logger.error("Error writing vault text file:", error);
    return false;
  }
};
