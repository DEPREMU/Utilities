import {
  KeyboardAutofillMode,
  KeyboardSystemStatus,
  KeyboardDynamicColorSource,
} from "@types";
import Button from "@components/Button/screens";
import { View } from "react-native";
import { memoDeep } from "@utils";
import { Chip, Text } from "react-native-paper";
import { useLanguage } from "@context/LanguageContext";
import { keyboardModule } from "@modules";
import React, { useCallback } from "react";
import useStylesKeyboardSettingsScreen from "../styles/useStylesKeyboardSettingsScreen";

type KeyboardStatusCardProps = {
  status: KeyboardSystemStatus;
  onRefreshStatus: () => void;
};

const KeyboardStatusCard: React.FC<KeyboardStatusCardProps> = ({
  status,
  onRefreshStatus,
}) => {
  const { t } = useLanguage();
  const { styles } = useStylesKeyboardSettingsScreen();

  const handleOpenSettings = useCallback(async () => {
    await keyboardModule.openKeyboardSystemSettings();
    onRefreshStatus();
  }, [onRefreshStatus]);

  const handleShowPicker = useCallback(async () => {
    await keyboardModule.showInputMethodPicker();
    onRefreshStatus();
  }, [onRefreshStatus]);

  const dynamicColorSource: KeyboardDynamicColorSource =
    status.dynamicColorSource ??
    (status.supportsDynamicColors ? "system" : "fallback");

  const autofillMode: KeyboardAutofillMode =
    status.autofillMode ??
    (status.supportsInlineAutofill ? "inline" : "legacy_popup_with_otp");

  return (
    <View style={styles.section}>
      <Text style={styles.subtitle}>{t("keyboardSettings.status.title")}</Text>

      <View style={styles.chipsWrap}>
        <Chip icon={status.isImeEnabled ? "check-circle" : "alert-circle"}>
          {status.isImeEnabled
            ? t("keyboardSettings.status.enabled")
            : t("keyboardSettings.status.disabled")}
        </Chip>
        <Chip icon={status.isImeSelected ? "keyboard" : "keyboard-outline"}>
          {status.isImeSelected
            ? t("keyboardSettings.status.selected")
            : t("keyboardSettings.status.notSelected")}
        </Chip>
        <Chip icon={status.neuralModelLoaded ? "brain" : "chip"}>
          {status.neuralModelLoaded
            ? t("keyboardSettings.status.neuralLoaded")
            : t("keyboardSettings.status.neuralFallback")}
        </Chip>

        <Chip
          icon={
            dynamicColorSource === "fallback" ? "palette-outline" : "palette"
          }
        >
          {dynamicColorSource === "system"
            ? t("keyboardSettings.status.dynamicColorsSystem")
            : dynamicColorSource === "wallpaper"
              ? t("keyboardSettings.status.dynamicColorsWallpaper")
              : t("keyboardSettings.status.dynamicColorsFallback")}
        </Chip>

        <Chip
          icon={
            autofillMode === "inline"
              ? "form-textbox-password"
              : "cellphone-key"
          }
        >
          {autofillMode === "inline"
            ? t("keyboardSettings.status.autofillInline")
            : t("keyboardSettings.status.autofillLegacyOtp")}
        </Chip>

        {status.supportsStylusHandwriting && (
          <Chip icon="pen">{t("keyboardSettings.status.stylusSupported")}</Chip>
        )}
      </View>

      <View style={styles.chipsWrap}>
        <Text style={styles.statsText}>
          {t("keyboardSettings.status.statsWords", {
            count: String(status.personalDictionaryCount),
          })}
        </Text>
        <Text style={styles.statsText}>
          {t("keyboardSettings.status.statsBigrams", {
            count: String(status.learnedBigramCount),
          })}
        </Text>
        <Text style={styles.statsText}>
          {t("keyboardSettings.status.statsTrigrams", {
            count: String(status.learnedTrigramCount),
          })}
        </Text>
        <Text style={styles.statsText}>
          {t("keyboardSettings.status.activePacks", {
            packs:
              status.activeLanguagePackCodes.length > 0
                ? status.activeLanguagePackCodes.join(", ").toUpperCase()
                : "EN, ES",
          })}
        </Text>
      </View>

      <View style={styles.sliderBlock}>
        <Text style={styles.sliderHeader}>
          {t("keyboardSettings.status.telemetryTitle")}
        </Text>
        <Text style={styles.statsText}>
          {t("keyboardSettings.status.keyLatency", {
            p50: status.telemetry.keyLatencyP50Ms.toFixed(2),
            p95: status.telemetry.keyLatencyP95Ms.toFixed(2),
          })}
        </Text>
        <Text style={styles.statsText}>
          {t("keyboardSettings.status.glideLatency", {
            p50: status.telemetry.glideDecodeP50Ms.toFixed(2),
            p95: status.telemetry.glideDecodeP95Ms.toFixed(2),
          })}
        </Text>
        <Text style={styles.statsText}>
          {t("keyboardSettings.status.autocorrectRate", {
            rate: String(
              Math.round(status.telemetry.autocorrectAcceptanceRate * 100),
            ),
            accepted: String(status.telemetry.autocorrectAcceptedCount),
            reverted: String(status.telemetry.autocorrectRevertedCount),
          })}
        </Text>
        <Text style={styles.statsText}>
          {t("keyboardSettings.status.memoryFootprint", {
            kb: String(Math.round(status.telemetry.totalMemoryBytes / 1024)),
          })}
        </Text>
      </View>

      <View style={styles.rowBetween}>
        <View style={styles.flexItem}>
          <Button
            label={t("keyboardSettings.status.openSystemSettings")}
            handlePress={() => void handleOpenSettings()}
            customStyles={{
              button: styles.button,
              textButton: styles.buttonLabel,
            }}
          />
        </View>
        <View style={styles.flexItem}>
          <Button
            label={t("keyboardSettings.status.chooseKeyboard")}
            handlePress={() => void handleShowPicker()}
            customStyles={{
              button: styles.button,
              textButton: styles.buttonLabel,
            }}
          />
        </View>
      </View>
    </View>
  );
};

export default memoDeep(KeyboardStatusCard);
