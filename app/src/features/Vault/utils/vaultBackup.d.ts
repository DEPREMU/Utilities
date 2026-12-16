import { vaultServiceManager } from "@screens/Vault/services/vault";
import {
  VaultSettings,
  VaultBackupImportMode,
  VaultBackupExportResult,
  VaultBackupImportResult,
  VaultBackupInspectResult,
} from "@types";

export type VaultDbService = ReturnType<typeof vaultServiceManager.getService>;

export declare const exportVaultBackupNative: (
  zipPassword: string,
  passwords: Record<string, string>,
  settings: VaultSettings,
  dbService: VaultDbService,
  onProgress?: (progress: number) => void,
) => Promise<VaultBackupExportResult>;

export declare const pickBackupZipNative: () => Promise<string | null>;

export declare const inspectVaultBackupNative: (
  zipUri: string,
  zipPassword: string,
) => Promise<VaultBackupInspectResult>;

export declare const applyImportedVaultBackupNative: (
  tempDirUri: string,
  mode: VaultBackupImportMode,
  existingPasswords: Record<string, string>,
  existingSettings: VaultSettings,
  dbService: VaultDbService,
  onProgress?: (progress: number) => void,
) => Promise<VaultBackupImportResult>;

export declare const cleanupTempBackupNative: (
  tempDirUri: string,
) => Promise<void>;
