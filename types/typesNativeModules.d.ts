import type {
  ExpectedStorageTypes,
  ALL_KEYS_STORAGE_TYPE,
} from "../common/both/keysStorage";
import {
  PdfCreateResult,
  PdfCreateRequest,
  ExpectedNativeWebData,
} from "./typesUtilitiesForPC";
import {
  WhatsAppBridge,
  PersonalStickerConfig,
  PersonalWhatsAppStatus,
} from "./typesWhatsApp";
import { Function } from "@types";
import {
  FolderFiles,
  VaultSettings,
  VaultBackupImportMode,
  VaultBackupExportResult,
  VaultBackupImportResult,
  VaultBackupInspectResult,
} from "./typesVault";
import { ClipboardItem } from "./screens";
import { LanguagesSupported } from "./typesTranslations";
import { ReasonNotification } from "./typesNotifications";
import type { FileInfo, PickedFile } from "./typesVault";

export type MessagesClipboard =
  | {
      id: string;
      type: "delete";
    }
  | { type: "delete-all" };

type ExpectedStorageTypesBoth = ExpectedStorageTypes &
  ExpectedStorageTypes<"UNSECURE">;

export type ChannelsIpcRenderer<
  T extends ALL_KEYS_STORAGE_TYPE = keyof ExpectedStorageTypes<"BOTH">,
> = {
  "clipboard.read": {
    functionReturn: Promise<string>;
    functionArgs: [];
    typeIpc: "invoke";
  };
  "clipboard.set": {
    functionReturn: void;
    functionArgs: [text: string];
    typeIpc: "send";
  };
  "clipboard.deleteItem": {
    functionReturn: Promise<boolean>;
    functionArgs: [id: string];
    typeIpc: "invoke";
  };
  "clipboard.deleteAllItems": {
    functionReturn: Promise<boolean>;
    functionArgs: [];
    typeIpc: "invoke";
  };
  "clipboard.getHistory": {
    functionReturn: Promise<ClipboardItem[]>;
    functionArgs: [];
    typeIpc: "invoke";
  };
  "clipboard.setHistory": {
    functionReturn: void;
    functionArgs: [items: ClipboardItem[]];
    typeIpc: "send";
  };
  "clipboard.hideWindow": {
    functionReturn: void;
    functionArgs: [];
    typeIpc: "send";
  };
  "clipboard.showWindow": {
    functionReturn: void;
    functionArgs: [];
    typeIpc: "send";
  };
  "clipboard.setDoubleCtrlCListener": {
    functionReturn: void;
    functionArgs: [enabled: boolean];
    typeIpc: "send";
  };

  "pdf.create": {
    functionReturn: Promise<PdfCreateResult | null>;
    functionArgs: [request: PdfCreateRequest];
    typeIpc: "invoke";
  };

  "pdf.readBase64": {
    functionReturn: Promise<string | null>;
    functionArgs: [uri: string];
    typeIpc: "invoke";
  };

  "storage.save": {
    functionReturn: Promise<{ success: boolean }>;
    functionArgs: [key: T, value: string];
    typeIpc: "invoke";
  };
  "storage.load": {
    functionReturn: Promise<string | null>;
    functionArgs: [key: T];
    typeIpc: "invoke";
  };
  "storage.remove": {
    functionReturn: Promise<boolean>;
    functionArgs: [key: T];
    typeIpc: "invoke";
  };

  "vault.authenticate": {
    functionReturn: Promise<boolean>;
    functionArgs: [];
    typeIpc: "invoke";
  };
  "vault.encryptFiles": {
    functionReturn: Promise<{
      success: boolean;
      errFiles?: PickedFile[];
    }>;
    functionArgs: [files: PickedFile[], password: string, folderId: string];
    typeIpc: "invoke";
  };
  "vault.loadEncryptedFiles": {
    functionReturn: Promise<FolderFiles>;
    functionArgs: [folderId: string, password: string];
    typeIpc: "invoke";
  };
  "vault.decryptFile": {
    functionReturn: Promise<{ success: boolean; item?: FolderFiles[number] }>;
    functionArgs: [
      folderId: string,
      item: FolderFiles[number],
      password: string,
    ];
    typeIpc: "invoke";
  };
  "vault.reencryptFile": {
    functionReturn: Promise<boolean>;
    functionArgs: [item: FolderFiles[number], password: string];
    typeIpc: "invoke";
  };
  "vault.changeFolderPassword": {
    functionReturn: Promise<{ updated: number; failedUris: string[] }>;
    functionArgs: [
      folderId: string,
      previousPassword: string,
      newPassword: string,
    ];
    typeIpc: "invoke";
  };
  "vault.actionWithItem": {
    functionReturn: Promise<{ success: boolean; error?: string }>;
    functionArgs: [
      action: "copy" | "move",
      item: FolderFiles[number],
      targetFolderId: string,
    ];
    typeIpc: "invoke";
  };
  "vault.renameItem": {
    functionReturn: Promise<{ success: boolean; error?: string }>;
    functionArgs: [item: FolderFiles[number], newName: string];
    typeIpc: "invoke";
  };
  "vault.deleteFolder": {
    functionReturn: Promise<void>;
    functionArgs: [folderId: string];
    typeIpc: "invoke";
  };
  "vault.renameFolder": {
    functionReturn: Promise<void>;
    functionArgs: [oldFolderId: string, newFolderId: string];
    typeIpc: "invoke";
  };
  "vault.getExistingFolders": {
    functionReturn: Promise<string[]>;
    functionArgs: [];
    typeIpc: "invoke";
  };
  "vault.getSafeFolder": {
    functionReturn: Promise<string>;
    functionArgs: [];
    typeIpc: "invoke";
  };
  "vault.clearDecryptedFolder": {
    functionReturn: Promise<void>;
    functionArgs: [];
    typeIpc: "send";
  };
  "vault.inspectTextFile": {
    functionReturn: Promise<{ size: number; isBinary: boolean } | null>;
    functionArgs: [uri: string];
    typeIpc: "invoke";
  };
  "vault.readTextFile": {
    functionReturn: Promise<string | null>;
    functionArgs: [uri: string];
    typeIpc: "invoke";
  };
  "vault.saveTextFile": {
    functionReturn: Promise<boolean>;
    functionArgs: [
      item: FolderFiles[number],
      content: string,
      password: string,
    ];
    typeIpc: "invoke";
  };
  "vault.exportBackup": {
    functionReturn: Promise<VaultBackupExportResult>;
    functionArgs: [
      zipPassword: string,
      passwords: Record<string, string>,
      settings: VaultSettings,
    ];
    typeIpc: "invoke";
  };
  "vault.pickBackupFile": {
    functionReturn: Promise<string | null>;
    functionArgs: [];
    typeIpc: "invoke";
  };
  "vault.inspectBackup": {
    functionReturn: Promise<VaultBackupInspectResult>;
    functionArgs: [zipPath: string, zipPassword: string];
    typeIpc: "invoke";
  };
  "vault.applyImportedBackup": {
    functionReturn: Promise<VaultBackupImportResult>;
    functionArgs: [
      tempDir: string,
      mode: VaultBackupImportMode,
      existingPasswords: Record<string, string>,
      existingSettings: VaultSettings,
    ];
    typeIpc: "invoke";
  };
  "vault.cleanupTempBackup": {
    functionReturn: Promise<void>;
    functionArgs: [tempDir: string];
    typeIpc: "invoke";
  };

  "file.copyToTemp": {
    functionReturn: Promise<{
      success: boolean;
      info?: FileInfo;
    }>;
    functionArgs: [base64: string, fileName: string];
    typeIpc: "invoke";
  };
  "file.remove": {
    functionReturn: Promise<{ success: boolean }>;
    functionArgs: [uri: string];
    typeIpc: "invoke";
  };
  "file.pickFolder": {
    functionReturn: Promise<"canceled" | string>;
    functionArgs: [];
    typeIpc: "invoke";
  };
  "file.pickFolderFiles": {
    functionReturn: Promise<"canceled" | PickedFile[]>;
    functionArgs: [];
    typeIpc: "invoke";
  };
  "file.getInfo": {
    functionReturn: Promise<FileInfo | null>;
    functionArgs: [filePath: string];
    typeIpc: "invoke";
  };
  "file.askPath": {
    functionReturn: Promise<string | null>;
    functionArgs: [];
    typeIpc: "invoke";
  };
  "file.zip": {
    functionReturn: Promise<string>;
    functionArgs: [
      files: string[],
      outputPath: { folderName: string; path: string },
      password?: string,
      onProgress?: (
        progress: number,
        filename: string,
        fileCount: number,
      ) => void,
      onError?: (error: Error) => void,
    ];
    typeIpc: "invoke";
  };

  "system.turnOff": {
    functionReturn: Promise<boolean>;
    functionArgs: [];
    typeIpc: "invoke";
  };
  "system.restart": {
    functionReturn: Promise<boolean>;
    functionArgs: [];
    typeIpc: "invoke";
  };
  "system.getNativeData": {
    functionReturn: Promise<ExpectedNativeWebData[keyof ExpectedNativeWebData]>;
    functionArgs: [key: keyof ExpectedNativeWebData];
    typeIpc: "invoke";
  };
  "system.setData": {
    functionReturn: void;
    functionArgs: [deviceId: string, language: LanguagesSupported];
    typeIpc: "send";
  };
  "system.notifyLoginStatus": {
    functionReturn: void;
    functionArgs: [isLoggedIn: boolean];
    typeIpc: "send";
  };
  "system.executeCommand": {
    functionReturn: Promise<string>;
    functionArgs: [command: string];
    typeIpc: "invoke";
  };
  "system.isElectronBuild": {
    functionReturn: Promise<boolean>;
    functionArgs: [];
    typeIpc: "invoke";
  };

  "notification.send": {
    functionReturn: void;
    functionArgs: [notification: NotificationElectron];
    typeIpc: "send";
  };

  "network.hasInternetConnection": {
    functionReturn: Promise<boolean>;
    functionArgs: [];
    typeIpc: "invoke";
  };

  "whatsapp.connect": {
    functionReturn: Promise<PersonalWhatsAppStatus>;
    functionArgs: [];
    typeIpc: "invoke";
  };
  "whatsapp.disconnect": {
    functionReturn: Promise<boolean>;
    functionArgs: [];
    typeIpc: "invoke";
  };
  "whatsapp.logoutAndPurge": {
    functionReturn: Promise<boolean>;
    functionArgs: [];
    typeIpc: "invoke";
  };
  "whatsapp.getStatus": {
    functionReturn: Promise<PersonalWhatsAppStatus>;
    functionArgs: [];
    typeIpc: "invoke";
  };
  "whatsapp.getConfig": {
    functionReturn: Promise<PersonalStickerConfig>;
    functionArgs: [];
    typeIpc: "invoke";
  };
  "whatsapp.updateConfig": {
    functionReturn: Promise<PersonalStickerConfig>;
    functionArgs: [config: Partial<PersonalStickerConfig>];
    typeIpc: "invoke";
  };
};

export type NotificationElectron = {
  title: string;
  body: string;
  actions?: Array<{
    type: "button";
    text: string;
  }>;
  closeButtonText?: string;
  reasonNotification: ReasonNotification;
};

export type ClipboardBridge = {
  read: () => Promise<string>;
  set: (text: string) => void;
  deleteItem: (id: string) => Promise<boolean>;
  deleteAllItems: () => Promise<boolean>;
  getHistory: () => Promise<ClipboardItem[]>;
  setHistory: (items: ClipboardItem[]) => void;
  hideWindow: () => void;
  showWindow: () => void;
  onMessage: (callback: Function<[MessagesClipboard], void>) => {
    remove: () => void;
  };
  onItemsUpdated: (callback: (items: ClipboardItem[]) => void) => {
    remove: () => void;
  };
  setDoubleCtrlCListener: (enabled: boolean) => void;
  onDoubleCtrlC: (callback: (text: string) => void) => {
    remove: () => void;
  };
};

export type PdfBridge = {
  create: (
    request: PdfCreateRequest,
    onProgress?: (progress: number) => void,
  ) => Promise<PdfCreateResult | null>;
  readBase64: (uri: string) => Promise<string | null>;
};

export type StorageBridge = {
  save: <T extends ALL_KEYS_STORAGE_TYPE>(
    key: T,
    value: string,
  ) => Promise<{ success: boolean }>;
  load: <T extends ALL_KEYS_STORAGE_TYPE>(key: T) => Promise<string | null>;
  remove: <T extends ALL_KEYS_STORAGE_TYPE>(key: T) => Promise<boolean>;
};

export type VaultBridge = {
  authenticate: () => Promise<boolean>;
  encryptFiles: (
    files: PickedFile[],
    password: string,
    folderId: string,
  ) => Promise<{ success: boolean; errFiles?: PickedFile[] }>;
  loadEncryptedFiles: (
    folderId: string,
    password: string,
  ) => Promise<FolderFiles>;
  decryptFile: (
    folderId: string,
    item: FolderFiles[number],
    password: string,
  ) => Promise<{ success: boolean; item?: FolderFiles[number] }>;
  reencryptFile: (
    item: FolderFiles[number],
    password: string,
  ) => Promise<boolean>;
  changeFolderPassword: (
    folderId: string,
    previousPassword: string,
    newPassword: string,
  ) => Promise<{ updated: number; failedUris: string[] }>;
  actionWithItem: (
    action: "copy" | "move",
    item: FolderFiles[number],
    targetFolderId: string,
  ) => Promise<{ success: boolean; error?: string }>;
  renameItem: (
    item: FolderFiles[number],
    newName: string,
  ) => Promise<{ success: boolean; error?: string }>;
  deleteFolder: (folderId: string) => Promise<void>;
  renameFolder: (oldFolderId: string, newFolderId: string) => Promise<void>;
  getExistingFolders: () => Promise<string[]>;
  getSafeFolder: () => Promise<string>;
  clearDecryptedFolder: () => Promise<void>;
  inspectTextFile: (
    uri: string,
  ) => Promise<{ size: number; isBinary: boolean } | null>;
  readTextFile: (uri: string) => Promise<string | null>;
  saveTextFile: (
    item: FolderFiles[number],
    content: string,
    password: string,
  ) => Promise<boolean>;
  exportBackup: (
    zipPassword: string,
    passwords: Record<string, string>,
    settings: VaultSettings,
  ) => Promise<VaultBackupExportResult>;
  pickBackupFile: () => Promise<string | null>;
  inspectBackup: (
    zipPath: string,
    zipPassword: string,
  ) => Promise<VaultBackupInspectResult>;
  applyImportedBackup: (
    tempDir: string,
    mode: VaultBackupImportMode,
    existingPasswords: Record<string, string>,
    existingSettings: VaultSettings,
  ) => Promise<VaultBackupImportResult>;
  cleanupTempBackup: (tempDir: string) => Promise<void>;
};

export type FileBridge = {
  copyToTemp: (
    base64: string,
    fileName: string,
  ) => Promise<{ success: boolean; info?: FileInfo }>;
  remove: (uri: string) => Promise<{ success: boolean }>;
  pickFolder: () => Promise<"canceled" | string>;
  pickFolderFiles: () => Promise<"canceled" | PickedFile[]>;
  getInfo: (filePath: string) => Promise<FileInfo | null>;
  askPath: () => Promise<string | null>;
  zip: (
    files: string[],
    outputPath: { folderName: string; path: string },
    password?: string,
    onProgress?: (
      progress: number,
      filename: string,
      fileCount: number,
    ) => void,
    onError?: (error: Error) => void,
  ) => Promise<string>;
};

export type SystemBridge = {
  turnOff: () => Promise<boolean>;
  restart: () => Promise<boolean>;
  getNativeData: <T extends keyof ExpectedNativeWebData>(
    key: T,
  ) => Promise<ExpectedNativeWebData[T]>;
  setData: (deviceId: string, language: LanguagesSupported) => void;
  notifyLoginStatus: (isLoggedIn: boolean) => void;
  executeCommand: (command: string) => Promise<string>;
  isElectronBuild: () => Promise<boolean>;
};

export type NotificationBridge = {
  send: (notification: NotificationElectron) => void;
};

export type NetworkBridge = {
  hasInternetConnection: () => Promise<boolean>;
};

export type ContextBridgeType = {
  UtilitiesForPC: {
    pdf: PdfBridge;
    file: FileBridge;
    vault: VaultBridge;
    system: SystemBridge;
    storage: StorageBridge;
    network: NetworkBridge;
    whatsapp: WhatsAppBridge;
    clipboard: ClipboardBridge;
    notification: NotificationBridge;
  };
};

export type KeyboardLayout = string[][];

export type KeyboardInputMode =
  "letters" | "symbols" | "special" | "editing" | "media";

export type KeyboardLayoutStyle = "qwerty" | "qwertz" | "azerty" | "custom";

export type KeyboardThemePreset =
  | "custom"
  | "amoled_dark"
  | "minimal_dark"
  | "minimal_light"
  | "system_dynamic";

export type KeyboardBackgroundMode =
  "system" | "dark" | "light" | "transparent";

export type KeyboardAutocompleteMode = "EN" | "ES" | "BOTH";

export type KeyboardOneHandedMode = "off" | "left" | "right";

export type KeyboardSplitMode = "off" | "auto" | "always";

export type DictionaryImportMode = "merge" | "replace";

export type KeyboardLanguagePackInfo = {
  code: string;
  displayName: string;
  version: number;
  isBuiltIn: boolean;
  isInstalled: boolean;
  isActive: boolean;
  sizeBytes: number;
  sha256: string;
  hasNeuralModel: boolean;
  hasInkModel: boolean;
  installedAtIso: string | null;
};

export type KeyboardLanguagePackInstallRequest = {
  code: string;
  localArchivePath: string;
  expectedSha256?: string;
  activateOnInstall?: boolean;
};

export type KeyboardLanguagePackInstallResult = {
  success: boolean;
  code: string;
  error: string | null;
  pack: KeyboardLanguagePackInfo | null;
};

export type KeyboardTelemetrySnapshot = {
  keyLatencyP50Ms: number;
  keyLatencyP95Ms: number;
  glideDecodeP50Ms: number;
  glideDecodeP95Ms: number;
  autocorrectAcceptedCount: number;
  autocorrectRevertedCount: number;
  autocorrectAcceptanceRate: number;
  dictionaryMemoryBytes: number;
  ngramMemoryBytes: number;
  neuralModelMemoryBytes: number;
  totalMemoryBytes: number;
  sampleWindowCount: number;
};

export type KeyboardSettingsPayload = {
  autocompleteMode: KeyboardAutocompleteMode;
  layoutStyle: KeyboardLayoutStyle;
  showNumberRow: boolean;
  oneHandedMode: KeyboardOneHandedMode;
  oneHandedWidthFactor: number;
  keyboardHeightFactor: number;
  keyGapDp: number;
  cornerRadiusDp: number;
  themePreset: KeyboardThemePreset;
  backgroundMode: KeyboardBackgroundMode;
  customThemeEnabled: boolean;
  customBgColor: string;
  customKeyColor: string;
  customAccentColor: string;
  customTextColor: string;
  customCapsNeutralColor: string;
  customCapsMediumColor: string;
  customCapsStrongColor: string;
  customCapsStrongTextColor: string;
  fontFamily: string;
  fontStyle: number;
  keyTextSizeSp: number;
  suggestionTextSizeSp: number;
  selectionTextSizeSp: number;
  clipboardTextSizeSp: number;
  keyPreviewTextSizeSp: number;
  accentTextSizeSp: number;
  hintTextSizeFactor: number;
  keyPaddingHDp: number;
  keyPaddingVDp: number;
  keyMinWidthDp: number;
  keyMinHeightDp: number;
  keyMinWideWidthDp: number;
  keyRowHeightDp: number;
  suggestionBarHeightDp: number;
  selectionBarHeightDp: number;
  clipboardBarHeightDp: number;
  keyStrokeWidthDp: number;
  keyStrokeColor: string;
  keyGradientTopBlend: number;
  keyGradientBottomBlend: number;
  keyElevationDp: number;
  keyShadowRadiusDp: number;
  keyShadowDxDp: number;
  keyShadowDyDp: number;
  keyShadowColor: string;
  keyPreviewBorderWidthDp: number;
  keyPreviewPaddingDp: number;
  animationDurationMs: number;
  animationInterpolator: string;
  longPressDelayMs: number;
  edgeRepeatIntervalMs: number;
  backspaceInitialIntervalMs: number;
  backspaceAccelerationMs: number;
  backspaceMinIntervalMs: number;
  doubleTapThresholdMs: number;
  backspaceMultiTapWindowMs: number;
  backspaceMultiTapCount: number;
  doubleSpaceWindowMs: number;
  doubleSpaceLookbackChars: number;
  deleteWordLookbackChars: number;
  autoCapLookbackChars: number;
  currentWordLookbackChars: number;
  swipeThresholdDp: number;
  swipeHStepDp: number;
  swipeVStepDp: number;
  backspaceSwipeThresholdDp: number;
  touchSlopDp: number;
  accentSwipeThresholdDp: number;
  edgeSwipeThresholdDp: number;
  autoPunctuationChars: string;
  autoCapDelimiters: string;
  pasteAddsTrailingSpace: boolean;
  autoCorrectThresholdShort: number;
  autoCorrectThresholdMedium: number;
  autoCorrectThresholdLong: number;
  maxSuggestions: number;
  vibrationDurationMs: number;
  vibrationAmplitude: number;
  vibrationPattern: string;
  vibrationPatternRepeat: number;
  soundVolume: number;
  soundRate: number;
  lettersLayoutCustom: string;
  symbolsLayoutCustom: string;
  specialLayoutCustom: string;
  keyWeightsCustom: string;
  topRowMapCustom: string;
  isSuggestionsEnabled: boolean;
  isAutoCorrectionEnabled: boolean;
  isClipboardSuggestionsEnabled: boolean;
  isSoundEnabled: boolean;
  isVibrationEnabled: boolean;
  isGestureTypingEnabled: boolean;
  isVoiceInputEnabled: boolean;
  isDoubleSpaceEnabled: boolean;
  isAutoSpaceEnabled: boolean;
  isDeleteWordEnabled: boolean;
  isBackspaceSwipeEnabled: boolean;
  isBackspaceTripleTapEnabled: boolean;
  floatingModeEnabled: boolean;
  floatingX: number;
  floatingY: number;
  floatingOpacity: number;
  splitMode: KeyboardSplitMode;
  splitGapDp: number;
  stylusHandwritingEnabled: boolean;
  activeLanguagePacks: string[];
  languagePackManifestUrl: string;
};

export type BackupBigramEntry = {
  prev: string;
  next: string;
  count: number;
};

export type BackupTrigramEntry = {
  w1: string;
  w2: string;
  w3: string;
  count: number;
};

export type BackupEmojiEntry = {
  emoji: string;
  count: number;
};

export type KeyboardBackupBundle = {
  schemaVersion: number;
  exportedAtIso: string;
  personalWords: string[];
  learnedBigrams: BackupBigramEntry[];
  learnedTrigrams: BackupTrigramEntry[];
  emojiFrequencies: BackupEmojiEntry[];
  settings?: Partial<KeyboardSettingsPayload>;
};

export type KeyboardBackupImportResult = {
  importedWords: number;
  importedBigrams: number;
  importedTrigrams: number;
  importedEmojis: number;
  appliedSettings: boolean;
};

export type KeyboardDynamicColorSource = "system" | "wallpaper" | "fallback";

export type KeyboardAutofillMode = "inline" | "legacy_popup_with_otp";

export type KeyboardSystemStatus = {
  isImeEnabled: boolean;
  isImeSelected: boolean;
  supportsInlineAutofill: boolean;
  supportsDynamicColors: boolean;
  supportsStylusHandwriting: boolean;
  neuralModelLoaded: boolean;
  activeLanguagePackCodes: string[];
  personalDictionaryCount: number;
  learnedBigramCount: number;
  learnedTrigramCount: number;
  telemetry: KeyboardTelemetrySnapshot;
  dynamicColorSource?: KeyboardDynamicColorSource;
  autofillMode?: KeyboardAutofillMode;
  supportsOtpQuickPaste?: boolean;
};

export type KeyboardModuleType = {
  enter: () => Promise<boolean>;
  sendKey: (key: string) => Promise<string>;
  backspace: () => Promise<boolean>;
  setLayout: (layout: KeyboardLayout) => Promise<boolean>;
  resetLayout: () => Promise<boolean>;
  setClipboardSuggestions: (list: ClipboardItem[]) => Promise<boolean>;
  setInputMode: (mode: KeyboardInputMode) => Promise<boolean>;
  getKeyboardSettings: () => Promise<KeyboardSettingsPayload | null>;
  updateKeyboardSettings: (
    patch: Partial<KeyboardSettingsPayload>,
  ) => Promise<boolean>;
  resetKeyboardSettings: () => Promise<boolean>;
  exportDictionaryAndNgrams: () => Promise<KeyboardBackupBundle | null>;
  importDictionaryAndNgrams: (
    bundle: KeyboardBackupBundle,
    mode: DictionaryImportMode,
  ) => Promise<KeyboardBackupImportResult>;
  openKeyboardSystemSettings: () => Promise<boolean>;
  showInputMethodPicker: () => Promise<boolean>;
  getKeyboardStatus: () => Promise<KeyboardSystemStatus>;
  installLanguagePack: (
    request: KeyboardLanguagePackInstallRequest,
  ) => Promise<KeyboardLanguagePackInstallResult>;
  removeLanguagePack: (langCode: string) => Promise<boolean>;
  listInstalledLanguagePacks: () => Promise<KeyboardLanguagePackInfo[]>;
};
