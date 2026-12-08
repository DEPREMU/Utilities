import {
  it,
  jest,
  expect,
  describe,
  afterEach,
  beforeEach,
} from "@jest/globals";
import {
  HEX_COLOR_REGEX,
  toggleActiveLanguagePack,
  DEFAULT_KEYBOARD_SETTINGS,
  createSettingsPatchScheduler,
  sanitizeKeyboardSettingsPatch,
} from "@appSrc/src/features/KeyboardSettings/utils/keyboardSettingsHelpers";
import fs from "fs";
import path from "path";
import * as ts from "typescript";

describe("KeyboardModule native/web guard", () => {
  afterEach(() => {
    jest.resetModules();
    jest.clearAllMocks();
  });

  it("resolves TurboModuleRegistry enforcing proxy on native and returns null on non-native targets", () => {
    const fakeNativeModule = { updateKeyboardSettings: jest.fn() };
    const getEnforcing = jest.fn().mockReturnValue(fakeNativeModule);

    jest.isolateModules(() => {
      jest.doMock("@common", () => ({
        REPLACERS: { isNative: true, isWeb: false },
      }));
      jest.doMock(
        "react-native",
        () => ({
          TurboModuleRegistry: { getEnforcing },
        }),
        { virtual: true },
      );

      // eslint-disable-next-line @typescript-eslint/no-require-imports
      const mod = require("@appSrc/src/utils/modules/KeyboardModule") as {
        keyboardModule: unknown;
      };
      expect(getEnforcing).toHaveBeenCalledWith("KeyboardModule");
      expect(mod.keyboardModule).toBe(fakeNativeModule);
    });

    jest.resetModules();
    const getEnforcingWeb = jest.fn();
    jest.isolateModules(() => {
      jest.doMock("@common", () => ({
        REPLACERS: { isNative: false, isWeb: true },
      }));
      jest.doMock(
        "react-native",
        () => ({
          TurboModuleRegistry: { getEnforcing: getEnforcingWeb },
        }),
        { virtual: true },
      );

      // eslint-disable-next-line @typescript-eslint/no-require-imports
      const mod = require("@appSrc/src/utils/modules/KeyboardModule") as {
        keyboardModule: unknown;
      };
      expect(getEnforcingWeb).not.toHaveBeenCalled();
      expect(mod.keyboardModule).toBeNull();
    });
  });
});

describe("KeyboardSettings companion helpers", () => {
  beforeEach(() => {
    jest.useFakeTimers();
  });

  afterEach(() => {
    jest.useRealTimers();
    jest.clearAllMocks();
  });

  it("matches KeyboardSettingsRepository default contract values across aligned fields", () => {
    expect(DEFAULT_KEYBOARD_SETTINGS.autocompleteMode).toBe("EN");
    expect(DEFAULT_KEYBOARD_SETTINGS.keyGapDp).toBe(1);
    expect(DEFAULT_KEYBOARD_SETTINGS.customAccentColor).toBe("#0000FF");
    expect(DEFAULT_KEYBOARD_SETTINGS.customCapsNeutralColor).toBe("#00000000");
    expect(DEFAULT_KEYBOARD_SETTINGS.customCapsMediumColor).toBe("#00000000");
    expect(DEFAULT_KEYBOARD_SETTINGS.customCapsStrongColor).toBe("#00000000");
    expect(DEFAULT_KEYBOARD_SETTINGS.swipeThresholdDp).toBe(6);
    expect(DEFAULT_KEYBOARD_SETTINGS.swipeVStepDp).toBe(24);
    expect(DEFAULT_KEYBOARD_SETTINGS.touchSlopDp).toBe(10);
    expect(DEFAULT_KEYBOARD_SETTINGS.edgeSwipeThresholdDp).toBe(36);
    expect(DEFAULT_KEYBOARD_SETTINGS.splitMode).toBe("auto");
    expect(DEFAULT_KEYBOARD_SETTINGS.splitGapDp).toBe(88);
    expect(DEFAULT_KEYBOARD_SETTINGS.activeLanguagePacks).toEqual(["en", "es"]);
  });

  it("drops partial or malformed hex colors client-side while accepting 6 and 8 digit hex strings", () => {
    expect(HEX_COLOR_REGEX.test("#FF00AA")).toBe(true);
    expect(HEX_COLOR_REGEX.test("#80FF00AA")).toBe(true);
    expect(HEX_COLOR_REGEX.test("#12")).toBe(false);

    const partial = sanitizeKeyboardSettingsPatch({
      customBgColor: "#",
      customKeyColor: "#12ab",
      keyStrokeColor: "red",
      showNumberRow: true,
    });
    expect(partial).toEqual({ showNumberRow: true });

    const valid = sanitizeKeyboardSettingsPatch({
      customBgColor: " #112233 ",
      customAccentColor: "#800000FF",
      maxSuggestions: 5,
    });
    expect(valid).toEqual({
      customBgColor: "#112233",
      customAccentColor: "#800000FF",
      maxSuggestions: 5,
    });
  });

  it("flushes debounced slider patches on unmount and catches rejected bridge writes cleanly", async () => {
    const sentPatches: Array<Record<string, unknown>> = [];
    const loggedErrors: unknown[] = [];

    const sendPatch = jest.fn(async (patch: Record<string, unknown>) => {
      sentPatches.push(patch);
      return true;
    });

    const scheduler = createSettingsPatchScheduler({
      sendPatch,
      onError: (err) => loggedErrors.push(err),
      debounceMs: 120,
    });

    void scheduler.apply({ customBgColor: "#12" }, false);
    expect(sendPatch).not.toHaveBeenCalled();

    void scheduler.apply({ keyboardHeightFactor: 1.25 }, false);
    jest.advanceTimersByTime(60);
    expect(sendPatch).not.toHaveBeenCalled();

    await scheduler.dispose();
    expect(sendPatch).toHaveBeenCalledTimes(1);
    expect(sentPatches[0]).toEqual({ keyboardHeightFactor: 1.25 });

    const failingScheduler = createSettingsPatchScheduler({
      sendPatch: async () => {
        throw new Error("Bridge rejection");
      },
      onError: (err) => loggedErrors.push(err),
      debounceMs: 120,
    });

    await failingScheduler.apply({ showNumberRow: true }, true);
    expect(loggedErrors.length).toBe(1);
  });

  it("awaits immediate activeLanguagePacks updates before caller refresh and enforces fallback language", async () => {
    const events: string[] = [];
    let releaseBridge!: () => void;
    const bridgePromise = new Promise<void>((resolve) => {
      releaseBridge = resolve;
    });

    const scheduler = createSettingsPatchScheduler({
      sendPatch: async () => {
        events.push("bridge:start");
        await bridgePromise;
        events.push("bridge:done");
      },
    });

    const pendingUpdate = scheduler
      .apply({ activeLanguagePacks: ["en", "fr"] }, true)
      .then(() => {
        events.push("refresh:start");
      });

    expect(events).toEqual(["bridge:start"]);
    releaseBridge();
    await pendingUpdate;
    expect(events).toEqual(["bridge:start", "bridge:done", "refresh:start"]);

    expect(toggleActiveLanguagePack(["en", "fr"], "fr", false)).toEqual(["en"]);
    expect(toggleActiveLanguagePack(["en"], "en", false)).toEqual(["en"]);
    expect(toggleActiveLanguagePack(["en"], "fr", true)).toEqual(["en", "fr"]);
  });
});

type VNode = {
  type: unknown;
  props: Record<string, unknown>;
  children: unknown[];
};

const collectVNodes = (node: unknown, out: VNode[] = []): VNode[] => {
  if (Array.isArray(node)) {
    node.forEach((child) => collectVNodes(child, out));
    return out;
  }
  if (!node || typeof node !== "object") return out;
  const candidate = node as Partial<VNode>;
  if ("props" in candidate && "type" in candidate) {
    out.push(candidate as VNode);
    const propsChildren = (candidate.props as { children?: unknown })?.children;
    collectVNodes(propsChildren, out);
  }
  collectVNodes(candidate.children, out);
  return out;
};

const flushMicrotasks = async () => {
  for (let i = 0; i < 6; i += 1) {
    await Promise.resolve();
  }
};

const createHookHarness = () => {
  const states: unknown[] = [];
  const effectDeps: Array<readonly unknown[] | undefined> = [];
  let cursor = 0;
  let effectCursor = 0;
  let scheduledEffects: Array<() => void> = [];

  const reset = () => {
    cursor = 0;
    effectCursor = 0;
    scheduledEffects = [];
  };

  const hooks = {
    useState: <T>(
      initial: T | (() => T),
    ): [T, (next: T | ((prev: T) => T)) => void] => {
      const idx = cursor++;
      if (!(idx in states)) {
        states[idx] =
          typeof initial === "function" ? (initial as () => T)() : initial;
      }
      const setState = (next: T | ((prev: T) => T)) => {
        const prev = states[idx] as T;
        states[idx] =
          typeof next === "function" ? (next as (p: T) => T)(prev) : next;
      };
      return [states[idx] as T, setState];
    },
    useCallback: <T extends (...args: never[]) => unknown>(fn: T): T => fn,
    useEffect: (fn: () => void, deps?: readonly unknown[]) => {
      const idx = effectCursor++;
      const prevDeps = effectDeps[idx];
      const changed =
        prevDeps === undefined ||
        deps === undefined ||
        deps.length !== prevDeps.length ||
        deps.some((d, i) => !Object.is(d, prevDeps[i]));
      if (changed) {
        effectDeps[idx] = deps ? [...deps] : undefined;
        scheduledEffects.push(fn);
      }
    },
    createElement: (
      type: unknown,
      props: Record<string, unknown> | null,
      ...children: unknown[]
    ): VNode => ({
      type,
      props: {
        ...(props ?? {}),
        children: children.length === 1 ? children[0] : children,
      },
      children,
    }),
    Fragment: Symbol("Fragment"),
  };

  const jsxFactory = (
    type: unknown,
    props: Record<string, unknown>,
  ): VNode => ({
    type,
    props,
    children: props?.children !== undefined ? [props.children] : [],
  });

  const runEffects = () => {
    const queue = scheduledEffects;
    scheduledEffects = [];
    queue.forEach((fn) => fn());
  };

  return { hooks, jsxFactory, reset, runEffects };
};

const loadTranspiledTsxDefault = <T>(
  relativeAppPath: string,
  mocks: Record<string, unknown>,
): T => {
  const fullPath = path.resolve(__dirname, "../../../app", relativeAppPath);
  const source = fs.readFileSync(fullPath, "utf8");
  const { outputText } = ts.transpileModule(source, {
    compilerOptions: {
      module: ts.ModuleKind.CommonJS,
      jsx: ts.JsxEmit.ReactJSX,
      esModuleInterop: true,
      target: ts.ScriptTarget.ES2020,
    },
  });
  const mod: { exports: Record<string, unknown> } = { exports: {} };
  const customRequire = (specifier: string): unknown => {
    if (specifier in mocks) {
      return mocks[specifier];
    }
    throw new Error(`Unexpected require inside TSX test: ${specifier}`);
  };
  const fn = new Function("require", "module", "exports", outputText);
  fn(customRequire, mod, mod.exports);
  return mod.exports.default as T;
};

describe("KeyboardSettings companion components ([KB-011])", () => {
  afterEach(() => {
    jest.resetModules();
    jest.clearAllMocks();
  });

  it("LanguagePacksSection refreshes packs after install without pushing stale activeLanguagePacks prop", async () => {
    const harness = createHookHarness();
    const installLanguagePack = jest.fn(async (_opts: unknown) => ({
      success: true,
      code: "fr",
      error: null,
      pack: null,
    }));
    const listInstalledLanguagePacks = jest.fn(async () => [
      {
        code: "en",
        displayName: "English",
        version: 1,
        isBuiltIn: true,
        isInstalled: false,
        isActive: true,
        sizeBytes: 100,
        sha256: "",
        hasNeuralModel: false,
        hasInkModel: false,
        installedAtIso: null,
      },
      {
        code: "fr",
        displayName: "Français",
        version: 1,
        isBuiltIn: false,
        isInstalled: true,
        isActive: true,
        sizeBytes: 100,
        sha256: "",
        hasNeuralModel: false,
        hasInkModel: false,
        installedAtIso: "2026-01-01T00:00:00Z",
      },
    ]);
    const onActivePacksChanged = jest.fn(async () => {});
    const onPacksUpdated = jest.fn(async () => {});
    const onUpdateManifestUrl = jest.fn();

    const SectionComponent = loadTranspiledTsxDefault<
      (props: Record<string, unknown>) => unknown
    >("src/features/KeyboardSettings/components/LanguagePacksSection.tsx", {
      react: { __esModule: true, default: harness.hooks, ...harness.hooks },
      "react/jsx-runtime": {
        jsx: harness.jsxFactory,
        jsxs: harness.jsxFactory,
        Fragment: harness.hooks.Fragment,
      },
      "react-native": { View: "View" },
      "react-native-paper": {
        Chip: "Chip",
        Switch: "Switch",
        Text: "Text",
        TextInput: "TextInput",
      },
      "@components/Button/screens": { __esModule: true, default: "Button" },
      "@context/LanguageContext": {
        useLanguage: () => ({ t: (k: string) => k }),
      },
      "@modules": {
        keyboardModule: {
          installLanguagePack,
          listInstalledLanguagePacks,
          removeLanguagePack: jest.fn(async () => true),
        },
      },
      "expo-file-system": {
        File: { createDownloadTask: jest.fn() },
        Paths: { cache: "/tmp" },
      },
      "expo-document-picker": {
        getDocumentAsync: jest.fn(async () => ({
          canceled: false,
          assets: [{ uri: "file:///tmp/fr.zip", name: "fr-pack.zip" }],
        })),
      },
      "@utils": {
        Logger: class {
          error() {}
        },
        memoDeep: <T>(c: T): T => c,
      },
      "@types": {},
      "../utils/keyboardSettingsHelpers": { toggleActiveLanguagePack },
      "../styles/useStylesKeyboardSettingsScreen": {
        __esModule: true,
        default: () => ({ styles: new Proxy({}, { get: () => ({}) }) }),
      },
    });

    const renderSection = () => {
      harness.reset();
      const tree = SectionComponent({
        manifestUrl: "https://example.com/manifest.json",
        activeLanguagePacks: ["en"],
        onUpdateManifestUrl,
        onActivePacksChanged,
        onPacksUpdated,
      });
      harness.runEffects();
      return collectVNodes(tree);
    };

    renderSection();
    await flushMicrotasks();
    let nodes = renderSection();

    const importBtn = nodes.find(
      (n) =>
        n.type === "Button" &&
        n.props.label === "keyboardSettings.packs.importArchive",
    );
    expect(importBtn).toBeDefined();
    await (importBtn?.props.handlePress as () => Promise<void>)();
    await flushMicrotasks();
    nodes = renderSection();

    expect(installLanguagePack).toHaveBeenCalledWith({
      code: "fr",
      localArchivePath: "file:///tmp/fr.zip",
      activateOnInstall: true,
    });
    expect(onActivePacksChanged).not.toHaveBeenCalled();
    expect(onPacksUpdated).toHaveBeenCalledTimes(1);
    expect(listInstalledLanguagePacks).toHaveBeenCalled();
    expect(
      nodes.some(
        (n) =>
          n.type === "Text" &&
          String(n.props.children ?? n.children[0] ?? "") ===
            "keyboardSettings.packs.installSuccess",
      ),
    ).toBe(true);
  });

  it("BackupSyncSection surfaces localized errors on malformed bundles and rejected native/storage operations", async () => {
    const harness = createHookHarness();
    const capturedAlert: {
      cb: ((replace: boolean, success: boolean) => Promise<void> | void) | null;
    } = { cb: null };
    const importDictionaryAndNgrams = jest.fn(async () => {
      throw new Error("Native import failed");
    });
    const exportDictionaryAndNgrams = jest.fn(async () => {
      throw new Error("Native export failed");
    });
    const storageGet = jest.fn<() => unknown>(() => ({ invalid: true }));
    const fileTextMock = jest.fn(async () => '{"schemaVersion":1}');

    const BackupComponent = loadTranspiledTsxDefault<
      (props: Record<string, unknown>) => unknown
    >("src/features/KeyboardSettings/components/BackupSyncSection.tsx", {
      react: { __esModule: true, default: harness.hooks, ...harness.hooks },
      "react/jsx-runtime": {
        jsx: harness.jsxFactory,
        jsxs: harness.jsxFactory,
        Fragment: harness.hooks.Fragment,
      },
      "react-native": { View: "View" },
      "react-native-paper": { Text: "Text" },
      "@components/Button/screens": { __esModule: true, default: "Button" },
      "@context/LanguageContext": {
        useLanguage: () => ({ t: (k: string) => k }),
      },
      "@modules": {
        keyboardModule: {
          importDictionaryAndNgrams,
          exportDictionaryAndNgrams,
        },
      },
      "expo-sharing": {
        isAvailableAsync: jest.fn(async () => false),
        shareAsync: jest.fn(),
      },
      "expo-file-system": {
        File: class {
          uri = "file:///tmp/out.json";
          text = fileTextMock;
          write = jest.fn(async () => {});
        },
        Paths: { cache: "/tmp" },
      },
      "expo-document-picker": {
        getDocumentAsync: jest.fn(async () => ({
          canceled: false,
          assets: [{ uri: "file:///tmp/bad.json" }],
        })),
      },
      "@types": {},
      "@utils": {
        alerts: {
          showAlert: (
            _title: string,
            _msg: string,
            cb: (replace: boolean, success: boolean) => Promise<void> | void,
          ) => {
            capturedAlert.cb = cb;
          },
        },
        Logger: class {
          error() {}
        },
        memoDeep: <T>(c: T): T => c,
        storageManagement: {
          save: jest.fn(),
          get: storageGet,
        },
      },
      "../styles/useStylesKeyboardSettingsScreen": {
        __esModule: true,
        default: () => ({ styles: new Proxy({}, { get: () => ({}) }) }),
      },
    });

    const renderBackup = () => {
      harness.reset();
      return collectVNodes(
        BackupComponent({
          onBackupApplied: jest.fn(async () => {}),
          onResetSettings: jest.fn(async () => {}),
        }),
      );
    };

    const getFeedback = (nodes: VNode[]): string[] =>
      nodes
        .filter((n) => n.type === "Text")
        .map((n) => String(n.props.children ?? n.children[0] ?? ""));

    let nodes = renderBackup();

    // 1. Invalid local-storage backup bundle shows invalidBackup feedback instead of silent return. //! DELETE
    const restoreBtn = nodes.find(
      (n) =>
        n.type === "Button" &&
        n.props.label === "keyboardSettings.dictionary.restoreFromApp",
    );
    (restoreBtn?.props.handlePress as () => void)();
    nodes = renderBackup();
    expect(getFeedback(nodes)).toContain(
      "keyboardSettings.dictionary.invalidBackup",
    );

    // 2. Sync to local storage rejection shows actionFailed instead of unhandled rejection. //! DELETE
    const syncBtn = nodes.find(
      (n) =>
        n.type === "Button" &&
        n.props.label === "keyboardSettings.dictionary.syncLocalStorage",
    );
    await (syncBtn?.props.handlePress as () => Promise<void>)();
    await flushMicrotasks();
    nodes = renderBackup();
    expect(getFeedback(nodes)).toContain(
      "keyboardSettings.dictionary.actionFailed",
    );

    // 3. Invalid JSON file bundle shows invalidBackup feedback; valid bundle failure shows actionFailed. //! DELETE
    const importBtn = nodes.find(
      (n) =>
        n.type === "Button" &&
        n.props.label === "keyboardSettings.dictionary.importBackup",
    );
    await (importBtn?.props.handlePress as () => Promise<void>)();
    nodes = renderBackup();
    expect(getFeedback(nodes)).toContain(
      "keyboardSettings.dictionary.invalidBackup",
    );

    fileTextMock.mockResolvedValueOnce(
      JSON.stringify({
        schemaVersion: 1,
        personalWords: [],
        learnedBigrams: [],
        learnedTrigrams: [],
        emojiFrequencies: [],
      }),
    );
    await (importBtn?.props.handlePress as () => Promise<void>)();
    expect(capturedAlert.cb).not.toBeNull();
    await capturedAlert.cb?.(false, true);
    await flushMicrotasks();
    nodes = renderBackup();
    expect(getFeedback(nodes)).toContain(
      "keyboardSettings.dictionary.actionFailed",
    );
  });
});
