export const exportVaultBackupNative = async () => ({
  success: false,
  error: "Unsupported on web",
});

export const pickBackupZipNative = async (): Promise<string | null> => null;

export const inspectVaultBackupNative = async () => ({
  success: false,
  error: "Unsupported on web",
});

export const applyImportedVaultBackupNative = async () => ({
  success: false,
  error: "Unsupported on web",
});

export const cleanupTempBackupNative = async () => {};
