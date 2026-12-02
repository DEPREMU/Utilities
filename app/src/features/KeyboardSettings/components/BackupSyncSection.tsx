import Button from "@components/Button/screens";
import { View } from "react-native";
import { Text } from "react-native-paper";
import * as Sharing from "expo-sharing";
import { File, Paths } from "expo-file-system";
import { useLanguage } from "@context/LanguageContext";
import { keyboardModule } from "@modules";
import * as DocumentPicker from "expo-document-picker";
import useStylesKeyboardSettingsScreen from "../styles/useStylesKeyboardSettingsScreen";
import React, { useCallback, useState } from "react";
import { DictionaryImportMode, KeyboardBackupBundle } from "@types";
import { alerts, Logger, memoDeep, storageManagement } from "@utils";

const logger = new Logger("KeyboardBackupSyncSection");

type BackupSyncSectionProps = {
  onBackupApplied: () => Promise<void>;
  onResetSettings: () => Promise<void>;
};

const isValidBackupBundle = (value: unknown): value is KeyboardBackupBundle => {
  if (!value || typeof value !== "object") return false;
  const candidate = value as Partial<KeyboardBackupBundle>;
  return (
    typeof candidate.schemaVersion === "number" &&
    Array.isArray(candidate.personalWords) &&
    Array.isArray(candidate.learnedBigrams) &&
    Array.isArray(candidate.learnedTrigrams) &&
    Array.isArray(candidate.emojiFrequencies)
  );
};

const BackupSyncSection: React.FC<BackupSyncSectionProps> = ({
  onBackupApplied,
  onResetSettings,
}) => {
  const { t } = useLanguage();
  const { styles } = useStylesKeyboardSettingsScreen();

  const [feedbackText, setFeedbackText] = useState<string>("");

  const applyImportWithMode = useCallback(
    async (bundle: KeyboardBackupBundle, mode: DictionaryImportMode) => {
      try {
        const result = await keyboardModule.importDictionaryAndNgrams(
          bundle,
          mode,
        );
        storageManagement.save("KEYBOARD_BACKUP", bundle);
        await onBackupApplied();
        setFeedbackText(
          `+${result.importedWords} / +${result.importedBigrams} / +${result.importedTrigrams}`,
        );
      } catch (error) {
        logger.error("Failed applying keyboard backup:", error);
        setFeedbackText(t("keyboardSettings.dictionary.actionFailed"));
      }
    },
    [onBackupApplied, t],
  );

  const promptImportMode = useCallback(
    (bundle: KeyboardBackupBundle) => {
      alerts.showAlert(
        "keyboardSettings.dictionary.importModeTitle",
        "keyboardSettings.dictionary.importModeMessage",
        async (replace, success) => {
          if (replace) await applyImportWithMode(bundle, "replace");
          else if (success) await applyImportWithMode(bundle, "merge");
        },
        {
          addDoNotAskAgain: true,
          doNotAskAgainButtonText: "keyboardSettings.dictionary.replace",
          acceptButtonText: "keyboardSettings.dictionary.merge",
        },
      );
    },
    [applyImportWithMode],
  );

  const handleExportFile = useCallback(async () => {
    try {
      const bundle = await keyboardModule.exportDictionaryAndNgrams();
      if (!bundle) {
        setFeedbackText(t("keyboardSettings.dictionary.actionFailed"));
        return;
      }

      storageManagement.save("KEYBOARD_BACKUP", bundle);
      const outFile = new File(
        Paths.cache,
        `keyboard-backup-${Date.now()}.json`,
      );

      await outFile.write(JSON.stringify(bundle, null, 2));

      if (await Sharing.isAvailableAsync())
        await Sharing.shareAsync(outFile.uri, {
          mimeType: "application/json",
        });

      setFeedbackText(t("keyboardSettings.dictionary.exportBackup"));
    } catch (error) {
      logger.error("Failed exporting keyboard backup:", error);
      setFeedbackText(t("keyboardSettings.dictionary.actionFailed"));
    }
  }, [t]);

  const handleImportFile = useCallback(async () => {
    try {
      const picked = await DocumentPicker.getDocumentAsync({
        type: ["application/json", "text/plain"],
        copyToCacheDirectory: true,
      });
      if (picked.canceled || !picked.assets?.[0]?.uri) return;

      const sourceFile = new File(picked.assets[0].uri);
      const raw = await sourceFile.text();
      const parsed: unknown = JSON.parse(raw);

      if (!isValidBackupBundle(parsed)) {
        setFeedbackText(t("keyboardSettings.dictionary.invalidBackup"));
        return;
      }
      promptImportMode(parsed);
    } catch (error) {
      logger.error("Failed importing keyboard backup:", error);
      setFeedbackText(t("keyboardSettings.dictionary.actionFailed"));
    }
  }, [promptImportMode, t]);

  const handleSyncToLocalStorage = useCallback(async () => {
    try {
      const bundle = await keyboardModule.exportDictionaryAndNgrams();
      if (!bundle) {
        setFeedbackText(t("keyboardSettings.dictionary.actionFailed"));
        return;
      }

      storageManagement.save("KEYBOARD_BACKUP", bundle);
      setFeedbackText(t("keyboardSettings.dictionary.syncLocalStorage"));
    } catch (error) {
      logger.error("Failed syncing keyboard backup to local storage:", error);
      setFeedbackText(t("keyboardSettings.dictionary.actionFailed"));
    }
  }, [t]);

  const handleRestoreFromLocalStorage = useCallback(() => {
    try {
      const saved = storageManagement.get("KEYBOARD_BACKUP");
      if (!isValidBackupBundle(saved)) {
        setFeedbackText(t("keyboardSettings.dictionary.invalidBackup"));
        return;
      }
      promptImportMode(saved);
    } catch (error) {
      logger.error(
        "Failed restoring keyboard backup from local storage:",
        error,
      );
      setFeedbackText(t("keyboardSettings.dictionary.actionFailed"));
    }
  }, [promptImportMode, t]);

  return (
    <View style={styles.section}>
      <Text style={styles.subtitle}>
        {t("keyboardSettings.dictionary.title")}
      </Text>

      {!!feedbackText && <Text style={styles.statsText}>{feedbackText}</Text>}

      <Button
        label={t("keyboardSettings.dictionary.exportBackup")}
        handlePress={handleExportFile}
        customStyles={{ button: styles.button, textButton: styles.buttonLabel }}
      />
      <Button
        label={t("keyboardSettings.dictionary.importBackup")}
        handlePress={handleImportFile}
        customStyles={{ button: styles.button, textButton: styles.buttonLabel }}
      />
      <Button
        label={t("keyboardSettings.dictionary.syncLocalStorage")}
        handlePress={handleSyncToLocalStorage}
        customStyles={{ button: styles.button, textButton: styles.buttonLabel }}
      />
      <Button
        label={t("keyboardSettings.dictionary.restoreFromApp")}
        handlePress={handleRestoreFromLocalStorage}
        customStyles={{ button: styles.button, textButton: styles.buttonLabel }}
      />
      <Button
        label={t("keyboardSettings.dictionary.resetSettings")}
        handlePress={onResetSettings}
        customStyles={{ button: styles.button, textButton: styles.buttonLabel }}
      />
    </View>
  );
};

export default memoDeep(BackupSyncSection);
