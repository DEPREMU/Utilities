import * as ExpoFileSystem from "expo-file-system";
import { DownloadableMimeType } from "./typesStorage";

export type FileInfo = {
  uri: string;
  name: string;
  size: number;
  createdAt: Date;
  modifiedAt: Date;
  extension: string;
  mimeType?: DownloadableMimeType;
};

export type VaultSettings = {
  autoLockSeconds: number;
};

export type VaultBackupPlatform = "native" | "electron";

export type VaultEncryptionFormat =
  "android-chunked-gcm" | "electron-stream-gcm";

export type VaultBackupImportMode = "merge" | "replace";

export type VaultBackupFileEntry = {
  relativePath: string;
  fileName: string;
  folderId: string;
  createdAt: string | null;
  previewRelativePath: string | null;
};

export type VaultBackupManifest = {
  version: 1;
  platform: VaultBackupPlatform;
  encryptionFormat: VaultEncryptionFormat;
  createdAt: string;
  settings: VaultSettings;
  passwords: Record<string, string>;
  folders: string[];
  database: {
    meta: Array<{ key: string; value: string }>;
    encryptedFiles: VaultBackupFileEntry[];
  };
};

export type VaultBackupInspectResult = {
  success: boolean;
  canceled?: boolean;
  wrongPassword?: boolean;
  invalidArchive?: boolean;
  tempDir?: string;
  manifest?: VaultBackupManifest;
  error?: string;
};

export type VaultBackupExportResult = {
  success: boolean;
  canceled?: boolean;
  filePath?: string;
  cacheZipUri?: string;
  fileName?: string;
  folderCount?: number;
  fileCount?: number;
  error?: string;
};

export type VaultBackupImportResult = {
  success: boolean;
  canceled?: boolean;
  wrongPassword?: boolean;
  importedFolders?: number;
  importedFiles?: number;
  skippedFiles?: number;
  failedFiles?: number;
  nextPasswords?: Record<string, string>;
  nextSettings?: VaultSettings;
  error?: string;
};

export type VaultBackupPlatform = "native" | "electron";

export type VaultEncryptionFormat =
  | "android-chunked-gcm"
  | "electron-stream-gcm";

export type VaultBackupImportMode = "merge" | "replace";

export type VaultBackupFileEntry = {
  relativePath: string;
  fileName: string;
  folderId: string;
  createdAt: string | null;
  previewRelativePath: string | null;
};

export type VaultBackupManifest = {
  version: 1;
  platform: VaultBackupPlatform;
  encryptionFormat: VaultEncryptionFormat;
  createdAt: string;
  settings: VaultSettings;
  passwords: Record<string, string>;
  folders: string[];
  database: {
    meta: Array<{ key: string; value: string }>;
    encryptedFiles: VaultBackupFileEntry[];
  };
};

export type VaultBackupInspectResult = {
  success: boolean;
  canceled?: boolean;
  wrongPassword?: boolean;
  invalidArchive?: boolean;
  tempDir?: string;
  manifest?: VaultBackupManifest;
  error?: string;
};

export type VaultBackupExportResult = {
  success: boolean;
  canceled?: boolean;
  filePath?: string;
  cacheZipUri?: string;
  fileName?: string;
  folderCount?: number;
  fileCount?: number;
  error?: string;
};

export type VaultBackupImportResult = {
  success: boolean;
  canceled?: boolean;
  wrongPassword?: boolean;
  importedFolders?: number;
  importedFiles?: number;
  skippedFiles?: number;
  failedFiles?: number;
  nextPasswords?: Record<string, string>;
  nextSettings?: VaultSettings;
  error?: string;
};

export type PickedFile = {
  uri: string;
  name: string;
  size: number | null;
  mimeType: DownloadableMimeType | null;
};

export type VaultFolderFile = PickedFile & {
  originalUri: string;
  previewUri?: string | null;
  decrypting?: boolean;
  decryptError?: boolean;
};

export type FolderFiles = VaultFolderFile[];

export type EncryptFile = (
  inputPath: string,
  outputPath: string,
  password: string,
  onProgress?: (percentage: number) => void,
) => Promise<boolean>;

export declare const encryptFile: EncryptFile;

export type DecryptFile = (
  inputPath: string,
  outputPath: string,
  password: string,
  onProgress?: (percentage: number) => void,
) => Promise<boolean>;

export declare const decryptFile: DecryptFile;

export type DecryptFolderFiles = (
  folder: string,
  password: string,
  onDecryptedFile?: (file: FolderFiles[number]) => void,
  onProgress?: (originalUri: string, progress: number) => void,
  onFailedFile?: (file: FolderFiles[number]) => void,
) => Promise<FolderFiles>;

export declare const decryptFolderFiles: DecryptFolderFiles;

export type ActionWithVaultItem = (
  action: "copy" | "move",
  item: FolderFiles[number],
  targetFolderId: string,
) => Promise<{ success: boolean; error?: string }>;

export declare const actionWithVaultItem: ActionWithVaultItem;

export type RenameVaultItem = (
  item: FolderFiles[number],
  newName: string,
) => Promise<{ success: boolean; error?: string }>;

export declare const renameVaultItem: RenameVaultItem;

export type FetchFileInfo = (uri: string) => Promise<FileInfo | null>;

export declare const fetchFileInfo: FetchFileInfo;

export type ClearDecryptedFolderDirectory = () => Promise<void>;

export declare const clearDecryptedFolderDirectory: ClearDecryptedFolderDirectory;

export type GetDecryptedFolderDirectory = () => ExpoFileSystem.Directory;

export type HasPasswordZIP = (filePath: string) => Promise<boolean>;

export declare const hasPasswordZIP: HasPasswordZIP;

export type UnzipFile = (
  filePath: string,
  destinationPath: string,
  onPasswordRequired?: () => Promise<string | null>,
) => Promise<string[]>;

export declare const unzipFile: UnzipFile;

export type ZipFile = (
  sourcePaths: string[],
  onProgress: (percentage: number) => void,
  password?: string,
  onZip?: (path: string, deleteTempFile: () => void) => unknown,
) => Promise<string>;

export declare const zipFile: ZipFile;

export type GetFoldersVault = () => Promise<string[]>;

export declare const getFoldersVault: GetFoldersVault;

export type getDefaultVaultDirectory = () => Promise<ExpoFileSystem.Directory>;

export declare const getDefaultVaultDirectory: getDefaultVaultDirectory;

export type GetImageFromVideo = (videoUri: string) => Promise<string | null>;

export type VaultTextFileInspection = {
  size: number;
  isBinary: boolean;
};

export type InspectVaultTextFile = (
  uri: string,
) => Promise<VaultTextFileInspection | null>;

export type ReadVaultTextFile = (uri: string) => Promise<string | null>;

export type WriteVaultTextFile = (
  uri: string,
  content: string,
) => Promise<boolean>;

export declare const inspectVaultTextFile: InspectVaultTextFile;
export declare const readVaultTextFile: ReadVaultTextFile;
export declare const writeVaultTextFile: WriteVaultTextFile;

export declare const decryptSingleVaultFile: (
  item: FolderFiles[number],
  password: string,
) => Promise<{ success: boolean; item?: FolderFiles[number] }>;

export declare const reencryptVaultFile: (
  sourceDecryptedUri: string,
  targetEncryptedUri: string,
  password: string,
) => Promise<boolean>;

export declare const changeFolderPasswordNative: (
  folderUri: string,
  previousPassword: string,
  newPassword: string,
) => Promise<{ updated: number; failedUris: string[] }>;

export declare const getImageFromVideo: GetImageFromVideo;
