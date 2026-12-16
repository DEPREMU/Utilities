import {
  Falsy,
  PickedFile,
  FolderFiles,
  VaultSettings,
  GetStatesZustand,
  DownloadableMimeType,
  VaultBackupExportResult,
  VaultBackupImportResult,
} from "@types";
import { create } from "zustand";
import { ModalData } from "@screens/Vault/screens/VaultViewer";
import { getValueState } from "@common";
import { storageManagement } from "@utils";

export type VaultData = {
  sessionId: string;
  isUnlocked: boolean;
  initializedAt: string;
};

type FilesSelected = {
  files: { [folder: string]: { [fileUri: string]: boolean } };
  selecting: boolean;
  lastIndex: number | null;
};

export type VaultFunctions = {
  lock: (callback?: () => void) => void;
  unlock: (callback?: (success: boolean) => void) => Promise<void>;
  pickFiles: () => Promise<PickedFile[] | "canceled">;
  pickFolder: () => Promise<PickedFile[] | "canceled">;
  removeFile: (fileToRemove: PickedFile) => void;
  deleteFile: (file: FolderFiles[number], folderId?: string) => void;
  renameFile: (item: FolderFiles[number], newName: string) => void;
  unlockFolder: () => void;
  retryFailedFile: (item: FolderFiles[number]) => Promise<void>;
  encryptFiles: () => Promise<void>;
  selectPassword: () => Promise<boolean>;
  actionWithFile: (
    action: "copy" | "move",
    item: FolderFiles[number],
    folderId: string,
  ) => void;
  getTypeModalData: (
    mimeType: DownloadableMimeType | Falsy,
  ) => ModalData["type"];
  selectFile: (item: FolderFiles[number]) => Promise<void>;
  renameFolder: (folderId: string, newName: string) => Promise<void>;
  deleteFolder: (folderId: string) => void;
  saveTextFile: (
    item: FolderFiles[number],
    content: string,
  ) => Promise<boolean>;
  exportBackup: (
    onProgress?: (progress: number) => void,
  ) => Promise<VaultBackupExportResult>;
  importBackup: (
    onProgress?: (progress: number) => void,
  ) => Promise<VaultBackupImportResult>;
};

export type VaultDomainState = {
  data: VaultData | null;
  files: PickedFile[];
  folders: Record<string, FolderFiles | "locked">;
  settings: VaultSettings;
  filesSelected: FilesSelected;
  filesUploading: Record<string, number>;
  filesDecrypting: Record<string, number>;
  currentFolderId: string;
};

export const normalizeVaultUri = (uri: string): string => {
  let current = uri;
  for (let i = 0; i < 2; i++) {
    try {
      const decoded = decodeURIComponent(current);
      if (decoded === current) break;
      current = decoded;
    } catch {
      break;
    }
  }
  return current;
};

export const DEFAULT_VAULT_DATA = {
  MIN_LENGTH_PASSWORD: 32,
  DEFAULT_FOLDER_NAME: "Default",
};

export const defaultFilesSelected: FilesSelected = {
  files: {},
  selecting: false,
  lastIndex: null,
};

export const getDefaultVaultSettings = (): VaultSettings => ({
  autoLockSeconds: 60,
});

const getInitialState = (): VaultDomainState & { loading: boolean } => ({
  data: null,
  files: [],
  folders: {},
  loading: true,
  settings: getDefaultVaultSettings(),
  filesSelected: defaultFilesSelected,
  filesUploading: {},
  filesDecrypting: {},
  currentFolderId: DEFAULT_VAULT_DATA.DEFAULT_FOLDER_NAME,
});

type States = GetStatesZustand<VaultDomainState & { loading: boolean }>;

type Actions = VaultFunctions & {
  reset: () => void;
};

type VaultStore = States & Actions;

let vaultFunctionsGetter: (() => VaultFunctions) | null = null;

export const registerVaultFunctionsGetter = (getter: () => VaultFunctions) => {
  vaultFunctionsGetter = getter;
};

const getVaultFunctions = (): VaultFunctions => {
  if (!vaultFunctionsGetter) {
    throw new Error("VaultDomainService functions are not registered yet");
  }
  return vaultFunctionsGetter();
};

export const useVaultStore = create<VaultStore>((set, get) => ({
  ...getInitialState(),

  lock: (callback) => getVaultFunctions().lock(callback),
  unlock: (callback) => getVaultFunctions().unlock(callback),
  pickFiles: () => getVaultFunctions().pickFiles(),
  pickFolder: () => getVaultFunctions().pickFolder(),
  removeFile: (fileToRemove) => getVaultFunctions().removeFile(fileToRemove),
  deleteFile: (file, folderId) =>
    getVaultFunctions().deleteFile(file, folderId),
  selectFile: (item) => getVaultFunctions().selectFile(item),
  renameFile: (item, newName) => getVaultFunctions().renameFile(item, newName),
  unlockFolder: () => getVaultFunctions().unlockFolder(),
  retryFailedFile: (item) => getVaultFunctions().retryFailedFile(item),
  encryptFiles: () => getVaultFunctions().encryptFiles(),
  deleteFolder: (folderId) => getVaultFunctions().deleteFolder(folderId),
  saveTextFile: (item, content) =>
    getVaultFunctions().saveTextFile(item, content),
  exportBackup: (onProgress) => getVaultFunctions().exportBackup(onProgress),
  importBackup: (onProgress) => getVaultFunctions().importBackup(onProgress),
  renameFolder: (folderId, newName) =>
    getVaultFunctions().renameFolder(folderId, newName),
  selectPassword: () => getVaultFunctions().selectPassword(),
  actionWithFile: (action, item, folderId) =>
    getVaultFunctions().actionWithFile(action, item, folderId),
  getTypeModalData: (mimeType) =>
    getVaultFunctions().getTypeModalData(mimeType),

  setData: (v) => set({ data: getValueState(v, () => get().data) }),
  setFiles: (v) => set({ files: getValueState(v, () => get().files) }),
  setFolders: (v) => set({ folders: getValueState(v, () => get().folders) }),
  setSettings: (v) => {
    const nextSettings = getValueState(v, () => get().settings);
    storageManagement.save("VAULT_SETTINGS", nextSettings);
    set({ settings: nextSettings });
  },
  setFilesSelected: (v) =>
    set({ filesSelected: getValueState(v, () => get().filesSelected) }),
  setCurrentFolderId: (v) =>
    set({ currentFolderId: getValueState(v, () => get().currentFolderId) }),
  setFilesUploading: (v) =>
    set({ filesUploading: getValueState(v, () => get().filesUploading) }),
  setFilesDecrypting: (v) =>
    set({ filesDecrypting: getValueState(v, () => get().filesDecrypting) }),
  setLoading: (v) => set({ loading: getValueState(v, () => get().loading) }),

  reset: () => set({ ...getInitialState() }),
}));
