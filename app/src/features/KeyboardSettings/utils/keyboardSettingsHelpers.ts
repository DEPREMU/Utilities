import { KeyboardSettingsPayload } from "@types";

export const HEX_COLOR_REGEX = /^#([0-9a-fA-F]{6}|[0-9a-fA-F]{8})$/;

const HEX_COLOR_FIELDS = new Set<keyof KeyboardSettingsPayload>([
  "customBgColor",
  "customKeyColor",
  "customAccentColor",
  "customTextColor",
  "customCapsNeutralColor",
  "customCapsMediumColor",
  "customCapsStrongColor",
  "customCapsStrongTextColor",
  "keyStrokeColor",
  "keyShadowColor",
]);

export const DEFAULT_KEYBOARD_SETTINGS: KeyboardSettingsPayload = {
  autocompleteMode: "EN",
  layoutStyle: "qwerty",
  showNumberRow: false,
  oneHandedMode: "off",
  oneHandedWidthFactor: 0.82,
  keyboardHeightFactor: 1,
  keyGapDp: 1,
  cornerRadiusDp: 6,
  themePreset: "system_dynamic",
  backgroundMode: "system",
  customThemeEnabled: false,
  customBgColor: "#000000",
  customKeyColor: "#444444",
  customAccentColor: "#0000FF",
  customTextColor: "#FFFFFF",
  customCapsNeutralColor: "#00000000",
  customCapsMediumColor: "#00000000",
  customCapsStrongColor: "#00000000",
  customCapsStrongTextColor: "#FFFFFF",
  fontFamily: "",
  fontStyle: 0,
  keyTextSizeSp: 15,
  suggestionTextSizeSp: 14,
  selectionTextSizeSp: 14,
  clipboardTextSizeSp: 14,
  keyPreviewTextSizeSp: 30,
  accentTextSizeSp: 22,
  hintTextSizeFactor: 0.6,
  keyPaddingHDp: 10,
  keyPaddingVDp: 10,
  keyMinWidthDp: 36,
  keyMinHeightDp: 52,
  keyMinWideWidthDp: 64,
  keyRowHeightDp: 56,
  suggestionBarHeightDp: 56,
  selectionBarHeightDp: 56,
  clipboardBarHeightDp: 56,
  keyStrokeWidthDp: 1,
  keyStrokeColor: "#00000000",
  keyGradientTopBlend: 0.1,
  keyGradientBottomBlend: 0.04,
  keyElevationDp: 2,
  keyShadowRadiusDp: 0,
  keyShadowDxDp: 0,
  keyShadowDyDp: 0,
  keyShadowColor: "#00000000",
  keyPreviewBorderWidthDp: 1,
  keyPreviewPaddingDp: 10,
  animationDurationMs: 120,
  animationInterpolator: "accelerateDecelerate",
  longPressDelayMs: 400,
  edgeRepeatIntervalMs: 150,
  backspaceInitialIntervalMs: 260,
  backspaceAccelerationMs: 30,
  backspaceMinIntervalMs: 70,
  doubleTapThresholdMs: 350,
  backspaceMultiTapWindowMs: 450,
  backspaceMultiTapCount: 3,
  doubleSpaceWindowMs: 800,
  doubleSpaceLookbackChars: 6,
  deleteWordLookbackChars: 120,
  autoCapLookbackChars: 200,
  currentWordLookbackChars: 50,
  swipeThresholdDp: 6,
  swipeHStepDp: 12,
  swipeVStepDp: 24,
  backspaceSwipeThresholdDp: 36,
  touchSlopDp: 10,
  accentSwipeThresholdDp: 20,
  edgeSwipeThresholdDp: 36,
  autoPunctuationChars: ".,;:?!)",
  autoCapDelimiters: ".:;?!\n",
  pasteAddsTrailingSpace: true,
  autoCorrectThresholdShort: 0.75,
  autoCorrectThresholdMedium: 0.7,
  autoCorrectThresholdLong: 0.65,
  maxSuggestions: 3,
  vibrationDurationMs: 0,
  vibrationAmplitude: -1,
  vibrationPattern: "",
  vibrationPatternRepeat: -1,
  soundVolume: 1,
  soundRate: 1,
  lettersLayoutCustom: "",
  symbolsLayoutCustom: "",
  specialLayoutCustom: "",
  keyWeightsCustom: "",
  topRowMapCustom: "",
  isSuggestionsEnabled: true,
  isAutoCorrectionEnabled: true,
  isClipboardSuggestionsEnabled: true,
  isSoundEnabled: true,
  isVibrationEnabled: true,
  isGestureTypingEnabled: true,
  isVoiceInputEnabled: true,
  isDoubleSpaceEnabled: true,
  isAutoSpaceEnabled: true,
  isDeleteWordEnabled: true,
  isBackspaceSwipeEnabled: true,
  isBackspaceTripleTapEnabled: true,
  floatingModeEnabled: false,
  floatingX: 0.5,
  floatingY: 0.75,
  floatingOpacity: 0.95,
  splitMode: "auto",
  splitGapDp: 88,
  stylusHandwritingEnabled: true,
  activeLanguagePacks: ["en", "es"],
  languagePackManifestUrl: "",
};

export const sanitizeKeyboardSettingsPatch = (
  patch: Partial<KeyboardSettingsPayload>,
): Partial<KeyboardSettingsPayload> => {
  const sanitized: Partial<KeyboardSettingsPayload> = {};
  (Object.keys(patch) as Array<keyof KeyboardSettingsPayload>).forEach(
    (key) => {
      const value = patch[key];
      if (HEX_COLOR_FIELDS.has(key)) {
        if (typeof value === "string" && HEX_COLOR_REGEX.test(value.trim())) {
          (sanitized as Record<string, unknown>)[key] = value.trim();
        }
        return;
      }
      if (value !== undefined) {
        (sanitized as Record<string, unknown>)[key] = value;
      }
    },
  );
  return sanitized;
};

export const toggleActiveLanguagePack = (
  currentPacks: string[],
  code: string,
  enabled: boolean,
): string[] => {
  const currentSet = new Set(currentPacks);
  if (enabled) {
    currentSet.add(code);
  } else {
    currentSet.delete(code);
  }
  const nextList = Array.from(currentSet);
  return nextList.length > 0 ? nextList : ["en"];
};

type SettingsPatchSchedulerOptions<TTimer = ReturnType<typeof setTimeout>> = {
  sendPatch: (patch: Partial<KeyboardSettingsPayload>) => Promise<unknown>;
  onError?: (error: unknown) => void;
  setTimer?: (fn: () => void, ms: number) => TTimer;
  clearTimer?: (timer: TTimer) => void;
  debounceMs?: number;
};

export type SettingsPatchScheduler = {
  apply: (
    patch: Partial<KeyboardSettingsPayload>,
    immediate?: boolean,
  ) => Promise<void>;
  flush: () => Promise<void>;
  dispose: () => Promise<void>;
};

export const createSettingsPatchScheduler = <
  TTimer = ReturnType<typeof setTimeout>,
>({
  sendPatch,
  onError,
  setTimer = (fn, ms) => setTimeout(fn, ms) as unknown as TTimer,
  clearTimer = (timer) =>
    clearTimeout(timer as unknown as ReturnType<typeof setTimeout>),
  debounceMs = 120,
}: SettingsPatchSchedulerOptions<TTimer>): SettingsPatchScheduler => {
  let pendingPatch: Partial<KeyboardSettingsPayload> = {};
  let timerId: TTimer | null = null;

  const flush = async (): Promise<void> => {
    const toSend = pendingPatch;
    pendingPatch = {};
    if (Object.keys(toSend).length === 0) return;

    try {
      await sendPatch(toSend);
    } catch (error) {
      onError?.(error);
    }
  };

  const apply = (
    patch: Partial<KeyboardSettingsPayload>,
    immediate: boolean = false,
  ): Promise<void> => {
    const sanitized = sanitizeKeyboardSettingsPatch(patch);
    if (Object.keys(sanitized).length > 0) {
      pendingPatch = { ...pendingPatch, ...sanitized };
    }

    if (timerId !== null) {
      clearTimer(timerId);
      timerId = null;
    }

    if (immediate) {
      return flush();
    }

    if (Object.keys(pendingPatch).length === 0) {
      return Promise.resolve();
    }

    timerId = setTimer(() => {
      timerId = null;
      void flush();
    }, debounceMs);
    return Promise.resolve();
  };

  const dispose = (): Promise<void> => {
    if (timerId !== null) {
      clearTimer(timerId);
      timerId = null;
    }
    return flush();
  };

  return {
    apply,
    flush,
    dispose,
  };
};
