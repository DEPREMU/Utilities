import {
  useVaultStore,
  DEFAULT_VAULT_DATA,
} from "@screens/Vault/services/zustand";
import React from "react";
import { View } from "react-native";
import { useLanguage } from "@context/LanguageContext";
import { useStylesVaultScreen } from "../styles/useStylesVaultScreen";
import { Text, Button, Divider, TextInput } from "react-native-paper";

const SettingsScreen: React.FC = () => {
  const { styles } = useStylesVaultScreen();
  const settings = useVaultStore((s) => s.settings);
  const setSettings = useVaultStore((s) => s.setSettings);
  const selectPassword = useVaultStore((s) => s.selectPassword);
  const currentFolderId = useVaultStore((s) => s.currentFolderId);
  const { t } = useLanguage();

  return (
    <View style={styles.container}>
      <Text style={styles.title}>{t("vault.settings.title")}</Text>

      <View style={styles.sectionContainer}>
        <Text style={styles.sectionTitle}>
          {t("vault.settings.setAuthPasswordMessage", {
            folderName:
              currentFolderId || DEFAULT_VAULT_DATA.DEFAULT_FOLDER_NAME,
          })}
        </Text>
        <Button mode="contained" onPress={selectPassword}>
          {t("vault.settings.authPassword")}
        </Button>
      </View>

      <Divider style={styles.divider} />

      <View style={styles.sectionContainer}>
        <Text style={styles.sectionTitle}>
          {t("vault.settings.setAutoLockTime")}
        </Text>
        <TextInput
          label={t("vault.settings.autoLockTimeInMinutes")}
          value={(settings.autoLockSeconds / 60).toString()}
          keyboardType="numeric"
          onChangeText={(text) =>
            setSettings((prev) => ({
              ...prev,
              autoLockSeconds: (parseInt(text) || 0) * 60,
            }))
          }
        />
      </View>
    </View>
  );
};

export default SettingsScreen;
