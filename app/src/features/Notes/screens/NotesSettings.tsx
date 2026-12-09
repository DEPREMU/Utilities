import { useLanguage } from "@context/LanguageContext";
import { useNotesStore } from "@screens/Notes/services/zustand";
import { Pressable, View } from "react-native";
import useStylesNotesScreen from "@screens/Notes/styles/useStylesNotesScreen";
import { Button, Switch, Text } from "react-native-paper";
import { getFormattedDate, memoDeep } from "@utils";
import React, { useCallback, useMemo } from "react";
import Animated, { FadeInDown, FadeOutDown } from "react-native-reanimated";

const NotesSettings: React.FC = () => {
  const { t } = useLanguage();
  const settings = useNotesStore((s) => s.settings);
  const isSyncing = useNotesStore((s) => s.isSyncing);
  const lastSyncedAt = useNotesStore((s) => s.lastSyncedAt);
  const syncNotes = useNotesStore((s) => s.syncNotes);
  const { styles } = useStylesNotesScreen();
  const updateSettings = useNotesStore((s) => s.updateSettings);

  const handleVaultPasswordChange = useCallback(
    (value: boolean) => {
      updateSettings({ useVaultPassword: value });
    },
    [updateSettings],
  );

  const handleSyncEnabledChange = useCallback(
    (value: boolean) => {
      updateSettings({ syncEnabled: value });
    },
    [updateSettings],
  );

  const handleToggleSyncHint = useCallback(() => {
    updateSettings({ syncEnabled: !settings.syncEnabled });
  }, [settings.syncEnabled, updateSettings]);

  const handleSyncNow = useCallback(() => {
    void syncNotes({ showFeedback: true });
  }, [syncNotes]);

  const lastSyncedLabel = useMemo(() => {
    if (!lastSyncedAt) return null;
    const formatted = getFormattedDate(new Date(lastSyncedAt), undefined, {
      dateStyle: "short",
      timeStyle: "short",
    });
    return t("notes.lastSynced", { time: formatted });
  }, [lastSyncedAt, t]);

  return (
    <View style={styles.settingsScreenContainer}>
      <Animated.View
        style={styles.settingsCard}
        entering={FadeInDown.duration(220)}
        exiting={FadeOutDown.duration(160)}
      >
        <View style={styles.settingsRow}>
          <Text style={styles.settingsText}>{t("notes.useVaultPassword")}</Text>
          <Switch
            value={settings.useVaultPassword}
            onValueChange={handleVaultPasswordChange}
          />
        </View>

        <View style={styles.settingsRow}>
          <Text style={styles.settingsText}>{t("notes.syncEnabled")}</Text>
          <Switch
            value={settings.syncEnabled}
            onValueChange={handleSyncEnabledChange}
          />
        </View>

        {settings.syncEnabled && (
          <View style={styles.settingsRow}>
            <Text style={styles.settingsHintText}>
              {lastSyncedLabel || t("notes.syncHint")}
            </Text>
            <Button
              mode="contained-tonal"
              loading={isSyncing}
              disabled={isSyncing}
              onPress={handleSyncNow}
            >
              {isSyncing ? t("notes.syncing") : t("notes.syncNow")}
            </Button>
          </View>
        )}

        <Animated.View
          entering={FadeInDown.duration(180).delay(60)}
          exiting={FadeOutDown.duration(120)}
        >
          <Pressable
            style={styles.settingsHintCard}
            onPress={handleToggleSyncHint}
          >
            <Text style={styles.settingsHintText}>{t("notes.syncHint")}</Text>
          </Pressable>
        </Animated.View>
      </Animated.View>
    </View>
  );
};

export default memoDeep(NotesSettings);
