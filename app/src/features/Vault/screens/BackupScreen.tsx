import { View } from "react-native";
import { modalRef } from "@refs";
import { shareAsync } from "expo-sharing";
import { useLanguage } from "@context/LanguageContext";
import { useVaultStore } from "@screens/Vault/services/zustand";
import { useStylesVaultScreen } from "@screens/Vault/styles/useStylesVaultScreen";
import { Text, Button, Divider, ProgressBar } from "react-native-paper";
import React, { useCallback, useMemo, useState } from "react";
import { Logger, REPLACERS, storageManagement, tTyped } from "@utils";

const logger = new Logger("VaultBackupScreen");

const BackupScreen: React.FC = () => {
  const { t } = useLanguage();
  const { styles } = useStylesVaultScreen();

  const folders = useVaultStore((s) => s.folders);
  const exportBackup = useVaultStore((s) => s.exportBackup);
  const importBackup = useVaultStore((s) => s.importBackup);

  const [isBusy, setIsBusy] = useState(false);
  const [progress, setProgress] = useState(0);
  const [statusLabel, setStatusLabel] = useState("");

  const summary = useMemo(() => {
    const folderCount = Object.keys(folders).length;
    const passwordsCount = Object.keys(
      storageManagement.get("VAULT_PASSWORD", {} as Record<string, string>),
    ).length;

    return { folderCount, passwordsCount };
  }, [folders]);

  const handleExportBackup = useCallback(async () => {
    if (isBusy) return;

    setIsBusy(true);
    setProgress(0);
    setStatusLabel(t("vault.backup.exportingProgress"));

    try {
      const result = await exportBackup((p) => {
        setProgress(Math.max(0, Math.min(1, p)));
      });

      if (result.canceled) return;

      if (!result.success) {
        modalRef.openModal?.(
          tTyped("common.error"),
          result.error || tTyped("vault.backup.exportError"),
          <Button mode="contained" onPress={() => modalRef.closeModal?.()}>
            {t("labels.continue")}
          </Button>,
        );
        return;
      }

      const displayPath = result.fileName || result.filePath || "";
      const shareTarget = result.cacheZipUri;

      modalRef.openModal?.(
        tTyped("vault.backup.exportSuccessTitle"),
        tTyped("vault.backup.exportSuccessMessage", {
          folders: String(result.folderCount ?? 0),
          files: String(result.fileCount ?? 0),
          path: displayPath,
        }),
        <>
          {REPLACERS.isNative && !!shareTarget && (
            <Button
              mode="outlined"
              onPress={async () => {
                try {
                  await shareAsync(shareTarget, {
                    mimeType: "application/zip",
                  });
                } catch (error) {
                  logger.error("Error sharing backup ZIP:", error);
                }
              }}
            >
              {t("vault.backup.shareBackup")}
            </Button>
          )}
          <Button mode="contained" onPress={() => modalRef.closeModal?.()}>
            {t("labels.continue")}
          </Button>
        </>,
      );
    } finally {
      setIsBusy(false);
      setStatusLabel("");
    }
  }, [exportBackup, isBusy, t]);

  const handleImportBackup = useCallback(async () => {
    if (isBusy) return;

    setIsBusy(true);
    setProgress(0);
    setStatusLabel(t("vault.backup.importingProgress"));

    try {
      const result = await importBackup((p) => {
        setProgress(Math.max(0, Math.min(1, p)));
      });

      if (result.canceled) return;

      if (!result.success) {
        const message = result.wrongPassword
          ? tTyped("vault.backup.wrongZipPassword")
          : result.error || tTyped("vault.backup.importError");

        modalRef.openModal?.(
          tTyped("common.error"),
          message,
          <Button mode="contained" onPress={() => modalRef.closeModal?.()}>
            {t("labels.continue")}
          </Button>,
        );
        return;
      }

      const hasFailures = (result.failedFiles ?? 0) > 0;
      const message = hasFailures
        ? tTyped("vault.backup.importPartialMessage", {
            folders: String(result.importedFolders ?? 0),
            files: String(result.importedFiles ?? 0),
            failed: String(result.failedFiles ?? 0),
          })
        : tTyped("vault.backup.importSuccessMessage", {
            folders: String(result.importedFolders ?? 0),
            files: String(result.importedFiles ?? 0),
          });

      modalRef.openModal?.(
        tTyped("vault.backup.importSuccessTitle"),
        message,
        <Button mode="contained" onPress={() => modalRef.closeModal?.()}>
          {t("labels.continue")}
        </Button>,
      );
    } finally {
      setIsBusy(false);
      setStatusLabel("");
    }
  }, [importBackup, isBusy, t]);

  return (
    <View style={styles.container}>
      <Text style={styles.title}>{t("vault.backup.title")}</Text>

      <Text style={styles.lockedMessage}>
        {t("vault.backup.summaryInfo", {
          folders: String(summary.folderCount),
          passwords: String(summary.passwordsCount),
        })}
      </Text>

      <View style={styles.sectionContainer}>
        <Text style={styles.sectionTitle}>
          {t("vault.backup.exportBackup")}
        </Text>
        <Text style={styles.lockedMessage}>
          {REPLACERS.isNative
            ? t("vault.backup.androidExportDescription")
            : t("vault.backup.description")}
        </Text>

        <Button
          mode="contained"
          icon="archive-arrow-up"
          disabled={isBusy}
          loading={
            isBusy && statusLabel === t("vault.backup.exportingProgress")
          }
          onPress={handleExportBackup}
        >
          {t("vault.backup.exportBackup")}
        </Button>
      </View>

      <Divider style={styles.divider} />

      <View style={styles.sectionContainer}>
        <Text style={styles.sectionTitle}>
          {t("vault.backup.importBackup")}
        </Text>
        <Text style={styles.lockedMessage}>
          {t("vault.backup.importDescription")}
        </Text>

        <Button
          mode="outlined"
          icon="archive-arrow-down"
          disabled={isBusy}
          loading={
            isBusy && statusLabel === t("vault.backup.importingProgress")
          }
          onPress={handleImportBackup}
        >
          {t("vault.backup.importBackup")}
        </Button>
      </View>

      {isBusy && (
        <View style={styles.sectionContainer}>
          <Text style={styles.lockedMessage}>{statusLabel}</Text>
          <ProgressBar progress={progress} style={styles.progressBar} />
        </View>
      )}
    </View>
  );
};

export default BackupScreen;
