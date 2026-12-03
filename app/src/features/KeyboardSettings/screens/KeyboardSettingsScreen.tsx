import {
  DEFAULT_KEYBOARD_SETTINGS,
  createSettingsPatchScheduler,
} from "../utils/keyboardSettingsHelpers";
import {
  Screens,
  KeyboardSplitMode,
  KeyboardThemePreset,
  KeyboardLayoutStyle,
  KeyboardSystemStatus,
  KeyboardOneHandedMode,
  KeyboardBackgroundMode,
  KeyboardSettingsPayload,
  KeyboardAutocompleteMode,
} from "@types";
import Slider from "@react-native-community/slider";
import { useLanguage } from "@context/LanguageContext";
import BackupSyncSection from "../components/BackupSyncSection";
import { keyboardModule } from "@modules";
import KeyboardStatusCard from "../components/KeyboardStatusCard";
import { ScrollView, View } from "react-native";
import LanguagePacksSection from "../components/LanguagePacksSection";
import { Logger, memoDeep, Timers } from "@utils";
import useStylesKeyboardSettingsScreen from "../styles/useStylesKeyboardSettingsScreen";
import { Chip, Switch, Text, TextInput } from "react-native-paper";
import React, { useMemo, useState, useEffect, useCallback } from "react";

const logger = new Logger("KeyboardSettingsScreen");

type SettingsTabKey =
  "appearance" | "typography" | "layouts" | "typing" | "dictionary";

const DEFAULT_STATUS: KeyboardSystemStatus = {
  isImeEnabled: false,
  isImeSelected: false,
  supportsInlineAutofill: false,
  supportsDynamicColors: false,
  supportsStylusHandwriting: false,
  neuralModelLoaded: false,
  activeLanguagePackCodes: [],
  personalDictionaryCount: 0,
  learnedBigramCount: 0,
  learnedTrigramCount: 0,
  dynamicColorSource: "fallback",
  autofillMode: "legacy_popup_with_otp",
  supportsOtpQuickPaste: false,
  telemetry: {
    keyLatencyP50Ms: 0,
    keyLatencyP95Ms: 0,
    glideDecodeP50Ms: 0,
    glideDecodeP95Ms: 0,
    autocorrectAcceptedCount: 0,
    autocorrectRevertedCount: 0,
    autocorrectAcceptanceRate: 0,
    dictionaryMemoryBytes: 0,
    ngramMemoryBytes: 0,
    neuralModelMemoryBytes: 0,
    totalMemoryBytes: 0,
    sampleWindowCount: 0,
  },
};

const layoutStyles: KeyboardLayoutStyle[] = [
  "qwerty",
  "qwertz",
  "azerty",
  "custom",
];

const autocompleteModes: KeyboardAutocompleteMode[] = ["EN", "ES", "BOTH"];

const KeyboardSettingsScreen: React.FC<Screens["KeyboardSettings"]> = () => {
  const { t } = useLanguage();
  const { styles, colors } = useStylesKeyboardSettingsScreen();

  const [settings, setSettings] = useState<KeyboardSettingsPayload>(
    DEFAULT_KEYBOARD_SETTINGS,
  );
  const [status, setStatus] = useState<KeyboardSystemStatus>(DEFAULT_STATUS);
  const [activeTab, setActiveTab] = useState<SettingsTabKey>("appearance");

  const patchScheduler = useMemo(
    () =>
      createSettingsPatchScheduler<number>({
        sendPatch: (toSend) => keyboardModule.updateKeyboardSettings(toSend),
        onError: (error) => {
          logger.error("Failed updating keyboard settings:", error);
        },
        setTimer: (fn, ms) => Timers.setTimeout(fn, ms),
        clearTimer: (timer) => Timers.clearTimeout(timer),
        debounceMs: 120,
      }),
    [],
  );

  const tabs = useMemo<Array<{ key: SettingsTabKey; label: string }>>(
    () => [
      { key: "appearance", label: t("keyboardSettings.tabs.appearance") },
      { key: "typography", label: t("keyboardSettings.tabs.typography") },
      { key: "layouts", label: t("keyboardSettings.tabs.layouts") },
      { key: "typing", label: t("keyboardSettings.tabs.typing") },
      { key: "dictionary", label: t("keyboardSettings.tabs.dictionary") },
    ],
    [t],
  );

  const themePresets = useMemo<
    Array<{ value: KeyboardThemePreset; label: string }>
  >(
    () => [
      {
        value: "system_dynamic",
        label: t("keyboardSettings.appearance.presetDynamic"),
      },
      {
        value: "amoled_dark",
        label: t("keyboardSettings.appearance.presetAmoled"),
      },
      {
        value: "minimal_light",
        label: t("keyboardSettings.appearance.presetMinimalLight"),
      },
      {
        value: "minimal_dark",
        label: t("keyboardSettings.appearance.presetMinimalDark"),
      },
      { value: "custom", label: t("keyboardSettings.appearance.presetCustom") },
    ],
    [t],
  );

  const bgModes = useMemo<
    Array<{ value: KeyboardBackgroundMode; label: string }>
  >(
    () => [
      { value: "system", label: t("keyboardSettings.appearance.bgSystem") },
      { value: "dark", label: t("keyboardSettings.appearance.bgDark") },
      { value: "light", label: t("keyboardSettings.appearance.bgLight") },
      {
        value: "transparent",
        label: t("keyboardSettings.appearance.bgTransparent"),
      },
    ],
    [t],
  );

  const oneHandedOptions = useMemo<
    Array<{
      value: KeyboardOneHandedMode;
      label: string;
    }>
  >(
    () => [
      { value: "off", label: t("keyboardSettings.layouts.oneHandedOff") },
      { value: "left", label: t("keyboardSettings.layouts.oneHandedLeft") },
      { value: "right", label: t("keyboardSettings.layouts.oneHandedRight") },
    ],
    [t],
  );

  const splitModeOptions = useMemo<
    Array<{
      value: KeyboardSplitMode;
      label: string;
    }>
  >(
    () => [
      { value: "off", label: t("keyboardSettings.layouts.splitOff") },
      { value: "auto", label: t("keyboardSettings.layouts.splitAuto") },
      { value: "always", label: t("keyboardSettings.layouts.splitAlways") },
    ],
    [t],
  );

  const refreshState = useCallback(async () => {
    try {
      const [loadedSettings, loadedStatus] = await Promise.all([
        keyboardModule.getKeyboardSettings(),
        keyboardModule.getKeyboardStatus(),
      ]);
      if (loadedSettings) {
        setSettings((prev) => ({ ...prev, ...loadedSettings }));
      }
      setStatus(loadedStatus);
    } catch (error) {
      logger.error("Failed loading keyboard settings:", error);
    }
  }, []);

  const applyPatch = useCallback(
    (
      patch: Partial<KeyboardSettingsPayload>,
      immediate: boolean = false,
    ): Promise<void> => {
      setSettings((prev) => ({ ...prev, ...patch }));
      return patchScheduler.apply(patch, immediate);
    },
    [patchScheduler],
  );

  const handleResetSettings = useCallback(async () => {
    await keyboardModule.resetKeyboardSettings();
    await refreshState();
  }, [refreshState]);

  const renderToggle = useCallback(
    (label: string, value: boolean, key: keyof KeyboardSettingsPayload) => (
      <View style={styles.rowBetween} key={String(key)}>
        <Text style={styles.rowLabel}>{label}</Text>
        <Switch
          color={colors.primary}
          value={value}
          onValueChange={(next) => applyPatch({ [key]: next }, true)}
        />
      </View>
    ),
    [applyPatch, colors.primary, styles.rowBetween, styles.rowLabel],
  );

  const renderSlider = useCallback(
    (
      label: string,
      value: number,
      min: number,
      max: number,
      step: number,
      key: keyof KeyboardSettingsPayload,
    ) => (
      <View style={styles.sliderBlock} key={String(key)}>
        <Text style={styles.sliderHeader}>{label}</Text>
        <Slider
          minimumValue={min}
          maximumValue={max}
          step={step}
          value={value}
          minimumTrackTintColor={colors.primary}
          maximumTrackTintColor={colors.accent}
          thumbTintColor={colors.primary}
          onValueChange={(next) => applyPatch({ [key]: next }, false)}
        />
      </View>
    ),
    [
      applyPatch,
      colors.accent,
      colors.primary,
      styles.sliderBlock,
      styles.sliderHeader,
    ],
  );

  useEffect(() => {
    refreshState().catch(() => {});

    return () => {
      patchScheduler.dispose().catch((error) => {
        logger.error("Failed flushing keyboard settings on unmount:", error);
      });
    };
  }, [patchScheduler, refreshState]);

  return (
    <View style={styles.container}>
      <View style={styles.contentWrapper}>
        <Text style={styles.title}>{t("keyboardSettings.title")}</Text>

        <ScrollView
          horizontal
          showsHorizontalScrollIndicator={false}
          style={styles.tabsScroll}
          contentContainerStyle={styles.tabsRow}
        >
          {tabs.map((tab) => (
            <Chip
              key={tab.key}
              selected={activeTab === tab.key}
              onPress={() => setActiveTab(tab.key)}
            >
              {tab.label}
            </Chip>
          ))}
        </ScrollView>

        <ScrollView
          style={styles.scrollView}
          contentContainerStyle={styles.scrollViewContent}
        >
          <KeyboardStatusCard
            status={status}
            onRefreshStatus={() => void refreshState()}
          />

          {activeTab === "appearance" && (
            <View style={styles.section}>
              <Text style={styles.subtitle}>
                {t("keyboardSettings.appearance.themePreset")}
              </Text>
              <View style={styles.chipsWrap}>
                {themePresets.map((preset) => (
                  <Chip
                    key={preset.value}
                    selected={settings.themePreset === preset.value}
                    onPress={() =>
                      applyPatch(
                        {
                          themePreset: preset.value,
                          customThemeEnabled: preset.value === "custom",
                        },
                        true,
                      )
                    }
                  >
                    {preset.label}
                  </Chip>
                ))}
              </View>

              <Text style={styles.subtitle}>
                {t("keyboardSettings.appearance.backgroundMode")}
              </Text>
              <View style={styles.chipsWrap}>
                {bgModes.map((mode) => (
                  <Chip
                    key={mode.value}
                    selected={settings.backgroundMode === mode.value}
                    onPress={() =>
                      applyPatch({ backgroundMode: mode.value }, true)
                    }
                  >
                    {mode.label}
                  </Chip>
                ))}
              </View>

              {renderSlider(
                t("keyboardSettings.appearance.cornerRadius", {
                  value: String(Math.round(settings.cornerRadiusDp)),
                }),
                settings.cornerRadiusDp,
                0,
                20,
                1,
                "cornerRadiusDp",
              )}
              {renderSlider(
                t("keyboardSettings.appearance.elevation", {
                  value: String(Math.round(settings.keyElevationDp)),
                }),
                settings.keyElevationDp,
                0,
                12,
                1,
                "keyElevationDp",
              )}
              {renderSlider(
                t("keyboardSettings.appearance.strokeWidth", {
                  value: String(Math.round(settings.keyStrokeWidthDp)),
                }),
                settings.keyStrokeWidthDp,
                0,
                4,
                1,
                "keyStrokeWidthDp",
              )}
              {renderSlider(
                t("keyboardSettings.appearance.animDuration", {
                  value: String(Math.round(settings.animationDurationMs)),
                }),
                settings.animationDurationMs,
                0,
                400,
                10,
                "animationDurationMs",
              )}

              {settings.themePreset === "custom" && (
                <View style={styles.sliderBlock}>
                  <TextInput
                    mode="outlined"
                    label={t("keyboardSettings.appearance.customBgColor")}
                    value={settings.customBgColor}
                    onChangeText={(val) =>
                      applyPatch({ customBgColor: val }, false)
                    }
                  />
                  <TextInput
                    mode="outlined"
                    label={t("keyboardSettings.appearance.customKeyColor")}
                    value={settings.customKeyColor}
                    onChangeText={(val) =>
                      applyPatch({ customKeyColor: val }, false)
                    }
                  />
                  <TextInput
                    mode="outlined"
                    label={t("keyboardSettings.appearance.customAccentColor")}
                    value={settings.customAccentColor}
                    onChangeText={(val) =>
                      applyPatch({ customAccentColor: val }, false)
                    }
                  />
                  <TextInput
                    mode="outlined"
                    label={t("keyboardSettings.appearance.customTextColor")}
                    value={settings.customTextColor}
                    onChangeText={(val) =>
                      applyPatch({ customTextColor: val }, false)
                    }
                  />
                </View>
              )}
            </View>
          )}

          {activeTab === "typography" && (
            <View style={styles.section}>
              <TextInput
                mode="outlined"
                label={t("keyboardSettings.typography.fontFamily")}
                value={settings.fontFamily}
                onChangeText={(val) => applyPatch({ fontFamily: val }, false)}
              />
              {renderSlider(
                t("keyboardSettings.typography.heightFactor", {
                  value: String(
                    Math.round(settings.keyboardHeightFactor * 100),
                  ),
                }),
                settings.keyboardHeightFactor,
                0.6,
                1.6,
                0.05,
                "keyboardHeightFactor",
              )}
              {renderSlider(
                t("keyboardSettings.typography.keyTextSize", {
                  value: String(Math.round(settings.keyTextSizeSp)),
                }),
                settings.keyTextSizeSp,
                10,
                24,
                1,
                "keyTextSizeSp",
              )}
              {renderSlider(
                t("keyboardSettings.typography.suggestionTextSize", {
                  value: String(Math.round(settings.suggestionTextSizeSp)),
                }),
                settings.suggestionTextSizeSp,
                10,
                22,
                1,
                "suggestionTextSizeSp",
              )}
              {renderSlider(
                t("keyboardSettings.typography.previewTextSize", {
                  value: String(Math.round(settings.keyPreviewTextSizeSp)),
                }),
                settings.keyPreviewTextSizeSp,
                18,
                42,
                1,
                "keyPreviewTextSizeSp",
              )}
              {renderSlider(
                t("keyboardSettings.typography.hintFactor", {
                  value: String(Math.round(settings.hintTextSizeFactor * 100)),
                }),
                settings.hintTextSizeFactor,
                0.3,
                1.0,
                0.05,
                "hintTextSizeFactor",
              )}
              {renderSlider(
                t("keyboardSettings.typography.keyGap", {
                  value: String(Math.round(settings.keyGapDp)),
                }),
                settings.keyGapDp,
                0,
                10,
                1,
                "keyGapDp",
              )}
              {renderSlider(
                t("keyboardSettings.typography.rowHeight", {
                  value: String(Math.round(settings.keyRowHeightDp)),
                }),
                settings.keyRowHeightDp,
                40,
                76,
                2,
                "keyRowHeightDp",
              )}
            </View>
          )}

          {activeTab === "layouts" && (
            <View style={styles.section}>
              <Text style={styles.subtitle}>
                {t("keyboardSettings.layouts.layoutStyle")}
              </Text>
              <View style={styles.chipsWrap}>
                {layoutStyles.map((styleOpt) => (
                  <Chip
                    key={styleOpt}
                    selected={settings.layoutStyle === styleOpt}
                    onPress={() => applyPatch({ layoutStyle: styleOpt }, true)}
                  >
                    {styleOpt.toUpperCase()}
                  </Chip>
                ))}
              </View>

              {renderToggle(
                t("keyboardSettings.layouts.showNumberRow"),
                settings.showNumberRow,
                "showNumberRow",
              )}

              <Text style={styles.subtitle}>
                {t("keyboardSettings.layouts.oneHandedMode")}
              </Text>
              <View style={styles.chipsWrap}>
                {oneHandedOptions.map((opt) => (
                  <Chip
                    key={opt.value}
                    selected={settings.oneHandedMode === opt.value}
                    onPress={() =>
                      applyPatch({ oneHandedMode: opt.value }, true)
                    }
                  >
                    {opt.label}
                  </Chip>
                ))}
              </View>

              {settings.oneHandedMode !== "off" &&
                renderSlider(
                  t("keyboardSettings.layouts.oneHandedWidth", {
                    value: String(
                      Math.round(settings.oneHandedWidthFactor * 100),
                    ),
                  }),
                  settings.oneHandedWidthFactor,
                  0.65,
                  0.95,
                  0.01,
                  "oneHandedWidthFactor",
                )}

              {renderToggle(
                t("keyboardSettings.layouts.floatingMode"),
                settings.floatingModeEnabled,
                "floatingModeEnabled",
              )}

              {settings.floatingModeEnabled &&
                renderSlider(
                  t("keyboardSettings.layouts.floatingOpacity", {
                    value: String(Math.round(settings.floatingOpacity * 100)),
                  }),
                  settings.floatingOpacity,
                  0.4,
                  1.0,
                  0.05,
                  "floatingOpacity",
                )}

              <Text style={styles.subtitle}>
                {t("keyboardSettings.layouts.splitMode")}
              </Text>
              <View style={styles.chipsWrap}>
                {splitModeOptions.map((opt) => (
                  <Chip
                    key={opt.value}
                    selected={settings.splitMode === opt.value}
                    onPress={() => applyPatch({ splitMode: opt.value }, true)}
                  >
                    {opt.label}
                  </Chip>
                ))}
              </View>

              {settings.splitMode !== "off" &&
                renderSlider(
                  t("keyboardSettings.layouts.splitGap", {
                    value: String(Math.round(settings.splitGapDp)),
                  }),
                  settings.splitGapDp,
                  40,
                  160,
                  4,
                  "splitGapDp",
                )}

              {renderToggle(
                t("keyboardSettings.layouts.stylusHandwriting"),
                settings.stylusHandwritingEnabled,
                "stylusHandwritingEnabled",
              )}

              <TextInput
                mode="outlined"
                label={t("keyboardSettings.layouts.customLetters")}
                multiline
                value={settings.lettersLayoutCustom}
                onChangeText={(val) =>
                  applyPatch({ lettersLayoutCustom: val }, false)
                }
              />
              <TextInput
                mode="outlined"
                label={t("keyboardSettings.layouts.customWeights")}
                value={settings.keyWeightsCustom}
                onChangeText={(val) =>
                  applyPatch({ keyWeightsCustom: val }, false)
                }
              />
              <TextInput
                mode="outlined"
                label={t("keyboardSettings.layouts.customTopRow")}
                value={settings.topRowMapCustom}
                onChangeText={(val) =>
                  applyPatch({ topRowMapCustom: val }, false)
                }
              />
            </View>
          )}

          {activeTab === "typing" && (
            <View style={styles.section}>
              <Text style={styles.subtitle}>
                {t("keyboardSettings.typing.autocompleteMode")}
              </Text>
              <View style={styles.chipsWrap}>
                {autocompleteModes.map((mode) => (
                  <Chip
                    key={mode}
                    selected={settings.autocompleteMode === mode}
                    onPress={() => applyPatch({ autocompleteMode: mode }, true)}
                  >
                    {mode}
                  </Chip>
                ))}
              </View>

              {renderToggle(
                t("keyboardSettings.typing.suggestionsEnabled"),
                settings.isSuggestionsEnabled,
                "isSuggestionsEnabled",
              )}
              {renderToggle(
                t("keyboardSettings.typing.autocorrectEnabled"),
                settings.isAutoCorrectionEnabled,
                "isAutoCorrectionEnabled",
              )}
              {renderToggle(
                t("keyboardSettings.typing.glideTypingEnabled"),
                settings.isGestureTypingEnabled,
                "isGestureTypingEnabled",
              )}
              {renderToggle(
                t("keyboardSettings.typing.voiceInputEnabled"),
                settings.isVoiceInputEnabled,
                "isVoiceInputEnabled",
              )}
              {renderToggle(
                t("keyboardSettings.typing.clipboardEnabled"),
                settings.isClipboardSuggestionsEnabled,
                "isClipboardSuggestionsEnabled",
              )}
              {renderToggle(
                t("keyboardSettings.typing.soundEnabled"),
                settings.isSoundEnabled,
                "isSoundEnabled",
              )}
              {renderToggle(
                t("keyboardSettings.typing.vibrationEnabled"),
                settings.isVibrationEnabled,
                "isVibrationEnabled",
              )}
              {renderToggle(
                t("keyboardSettings.typing.doubleSpaceEnabled"),
                settings.isDoubleSpaceEnabled,
                "isDoubleSpaceEnabled",
              )}
              {renderToggle(
                t("keyboardSettings.typing.autoSpaceEnabled"),
                settings.isAutoSpaceEnabled,
                "isAutoSpaceEnabled",
              )}
              {renderToggle(
                t("keyboardSettings.typing.deleteWordEnabled"),
                settings.isDeleteWordEnabled,
                "isDeleteWordEnabled",
              )}
              {renderToggle(
                t("keyboardSettings.typing.backspaceSwipeEnabled"),
                settings.isBackspaceSwipeEnabled,
                "isBackspaceSwipeEnabled",
              )}
              {renderToggle(
                t("keyboardSettings.typing.backspaceTripleTapEnabled"),
                settings.isBackspaceTripleTapEnabled,
                "isBackspaceTripleTapEnabled",
              )}

              {renderSlider(
                t("keyboardSettings.typing.maxSuggestions", {
                  value: String(Math.round(settings.maxSuggestions)),
                }),
                settings.maxSuggestions,
                1,
                8,
                1,
                "maxSuggestions",
              )}
              {renderSlider(
                t("keyboardSettings.typing.vibrationDuration", {
                  value: String(Math.round(settings.vibrationDurationMs)),
                }),
                settings.vibrationDurationMs,
                0,
                100,
                5,
                "vibrationDurationMs",
              )}
              {renderSlider(
                t("keyboardSettings.typing.longPressDelay", {
                  value: String(Math.round(settings.longPressDelayMs)),
                }),
                settings.longPressDelayMs,
                180,
                900,
                20,
                "longPressDelayMs",
              )}

              <TextInput
                mode="outlined"
                label={t("keyboardSettings.typing.autoPunctuationChars")}
                value={settings.autoPunctuationChars}
                onChangeText={(val) =>
                  applyPatch({ autoPunctuationChars: val }, false)
                }
              />
              <TextInput
                mode="outlined"
                label={t("keyboardSettings.typing.autoCapDelimiters")}
                value={settings.autoCapDelimiters}
                onChangeText={(val) =>
                  applyPatch({ autoCapDelimiters: val }, false)
                }
              />
            </View>
          )}

          {activeTab === "dictionary" && (
            <>
              <LanguagePacksSection
                manifestUrl={settings.languagePackManifestUrl}
                activeLanguagePacks={settings.activeLanguagePacks}
                onUpdateManifestUrl={(nextUrl) =>
                  applyPatch({ languagePackManifestUrl: nextUrl }, false)
                }
                onActivePacksChanged={async (nextPacks) => {
                  await applyPatch({ activeLanguagePacks: nextPacks }, true);
                  await refreshState();
                }}
                onPacksUpdated={refreshState}
              />
              <BackupSyncSection
                onBackupApplied={refreshState}
                onResetSettings={handleResetSettings}
              />
            </>
          )}
        </ScrollView>
      </View>
    </View>
  );
};

export default memoDeep(KeyboardSettingsScreen);
