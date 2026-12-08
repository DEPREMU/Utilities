import {
  createNotesStore,
  getSelectedNoteIds,
} from "@screens/Notes/services/notesStore";
import {
  NotesAudioPlayerHandle,
  NotesAudioPlayerFactory,
  NotesAudioRecorderAdapter,
} from "@screens/Notes/domain/contracts";
import {
  it,
  jest,
  expect,
  describe,
  afterEach,
  beforeEach,
} from "@jest/globals";
import fs from "node:fs";
import ts from "typescript";
import path from "node:path";
import { NotesService } from "@screens/Notes/application/notesService";
import { ALL_FOLDER_ID } from "@screens/Notes/domain/models";
import { NotesServicesBundle } from "@screens/Notes/composition/createNotesServices";
import { NotesSecurityService } from "@screens/Notes/application/notesSecurityService";
import { NotesItem, NotesFolder, NotesSettings, NotesAttachment } from "@types";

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

const createReactTestHarness = () => {
  const states: unknown[] = [];
  const refs: Array<{ current: unknown }> = [];
  const callbacks: Array<{ fn: unknown; deps?: readonly unknown[] }> = [];
  const cleanups: Array<(() => void) | undefined> = [];
  const effectDeps: Array<readonly unknown[] | undefined> = [];
  let stateCursor = 0;
  let refCursor = 0;
  let callbackCursor = 0;
  let effectCursor = 0;
  let pendingEffects: Array<{ idx: number; fn: () => void | (() => void) }> =
    [];

  const depsChanged = (
    prevDeps: readonly unknown[] | undefined,
    nextDeps: readonly unknown[] | undefined,
  ): boolean =>
    prevDeps === undefined ||
    nextDeps === undefined ||
    nextDeps.length !== prevDeps.length ||
    nextDeps.some((d, i) => !Object.is(d, prevDeps[i]));

  const resetCursors = () => {
    stateCursor = 0;
    refCursor = 0;
    callbackCursor = 0;
    effectCursor = 0;
    pendingEffects = [];
  };

  const hooks = {
    useState: <T>(
      initial: T | (() => T),
    ): [T, (next: T | ((prev: T) => T)) => void] => {
      const idx = stateCursor++;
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
    useRef: <T>(initial: T): { current: T } => {
      const idx = refCursor++;
      if (!(idx in refs)) {
        refs[idx] = { current: initial };
      }
      return refs[idx] as { current: T };
    },
    useCallback: <T extends (...args: never[]) => unknown>(
      fn: T,
      deps?: readonly unknown[],
    ): T => {
      const idx = callbackCursor++;
      const prev = callbacks[idx];
      if (!prev || depsChanged(prev.deps, deps)) {
        callbacks[idx] = { fn, deps: deps ? [...deps] : undefined };
      }
      return callbacks[idx].fn as T;
    },
    useMemo: <T>(fn: () => T): T => fn(),
    useEffect: (fn: () => void | (() => void), deps?: readonly unknown[]) => {
      const idx = effectCursor++;
      if (depsChanged(effectDeps[idx], deps)) {
        effectDeps[idx] = deps ? [...deps] : undefined;
        pendingEffects.push({ idx, fn });
      }
    },
    Fragment: Symbol("Fragment"),
  };

  const jsxFactory = (
    type: unknown,
    props: Record<string, unknown>,
  ): VNode => ({
    type,
    props,
    children: [],
  });

  const runEffects = () => {
    const queue = pendingEffects;
    pendingEffects = [];
    queue.forEach(({ idx, fn }) => {
      cleanups[idx]?.();
      const cleanup = fn();
      cleanups[idx] = typeof cleanup === "function" ? cleanup : undefined;
    });
  };

  const unmount = () => {
    cleanups.forEach((cleanup) => cleanup?.());
  };

  return { hooks, jsxFactory, resetCursors, runEffects, unmount };
};

const loadTranspiledModule = <T>(
  relativeAppPath: string,
  mocks: Record<string, unknown>,
): T => {
  const fullPath = path.resolve(__dirname, "..", relativeAppPath);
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
    if (specifier in mocks) return mocks[specifier];
    // eslint-disable-next-line @typescript-eslint/no-require-imports
    return require(specifier);
  };
  const fn = new Function("require", "module", "exports", outputText);
  fn(customRequire, mod, mod.exports);
  return mod.exports as T;
};

describe("Notes presentation hooks & components", () => {
  beforeEach(() => {
    jest.useFakeTimers();
  });

  afterEach(() => {
    jest.useRealTimers();
    jest.clearAllMocks();
  });

  it("useNotesAudioPlayer manages track switching, seek-on-end, polling, and unmount cleanup", async () => {
    const harness = createReactTestHarness();
    const createdPlayers: Array<{
      uri: string;
      handle: NotesAudioPlayerHandle;
      play: jest.Mock;
      pause: jest.Mock;
      seekTo: jest.Mock<() => Promise<void>>;
      remove: jest.Mock;
    }> = [];

    const factory = (uri: string): NotesAudioPlayerHandle => {
      let playing = false;
      let currentTime = 0;
      const duration = 10;

      const play = jest.fn(() => {
        playing = true;
      });
      const pause = jest.fn(() => {
        playing = false;
      });
      const seekTo = jest.fn(async () => {
        currentTime = 0;
      });
      const remove = jest.fn(() => {
        playing = false;
      });

      const handle: NotesAudioPlayerHandle = {
        get playing() {
          return playing;
        },
        get currentTime() {
          return currentTime;
        },
        get duration() {
          return duration;
        },
        play,
        pause,
        seekTo,
        remove,
      };
      createdPlayers.push({ uri, handle, play, pause, seekTo, remove });
      return handle;
    };

    const mod = loadTranspiledModule<{
      useNotesAudioPlayer: (
        factory: (uri: string) => NotesAudioPlayerHandle,
      ) => {
        playbackState: {
          activeId: string | null;
          playing: boolean;
          currentTime: number;
          duration: number;
        };
        toggleTrack: (id: string, uri: string) => Promise<void>;
      };
    }>("src/features/Notes/hooks/useNotesAudioPlayer.ts", {
      react: harness.hooks,
    });

    const renderHook = () => {
      harness.resetCursors();
      const result = mod.useNotesAudioPlayer(factory);
      harness.runEffects();
      return result;
    };

    let hook = renderHook();
    await hook.toggleTrack("a1", "blob:audio-1");
    expect(createdPlayers).toHaveLength(1);
    expect(createdPlayers[0].play).toHaveBeenCalledTimes(1);

    hook = renderHook();
    await hook.toggleTrack("a1", "blob:audio-1");
    expect(createdPlayers[0].pause).toHaveBeenCalledTimes(1);

    hook = renderHook();
    await hook.toggleTrack("a2", "blob:audio-2");
    expect(createdPlayers[0].remove).toHaveBeenCalledTimes(1);
    expect(createdPlayers).toHaveLength(2);
    expect(createdPlayers[1].play).toHaveBeenCalledTimes(1);

    jest.advanceTimersByTime(250);
    hook = renderHook();
    expect(hook.playbackState.activeId).toBe("a2");
    expect(hook.playbackState.duration).toBe(10);

    harness.unmount();
    expect(createdPlayers[1].remove).toHaveBeenCalledTimes(1);
  });

  it("NotesSettings renders toggles from useNotesSettings and propagates setting updates", () => {
    const harness = createReactTestHarness();
    const updateSettings = jest.fn();

    const mod = loadTranspiledModule<{
      default: () => unknown;
    }>("src/features/Notes/screens/NotesSettings.tsx", {
      react: { __esModule: true, default: harness.hooks, ...harness.hooks },
      "react/jsx-runtime": {
        jsx: harness.jsxFactory,
        jsxs: harness.jsxFactory,
        Fragment: harness.hooks.Fragment,
      },
      "react-native": { Pressable: "Pressable", View: "View" },
      "react-native-paper": { Switch: "Switch", Text: "Text" },
      "react-native-reanimated": {
        __esModule: true,
        default: { View: "Animated.View" },
        FadeInDown: { duration: () => ({ delay: () => ({}) }) },
        FadeOutDown: { duration: () => ({}) },
      },
      "@utils": {
        memoDeep: <T>(c: T): T => c,
      },
      "@context/LanguageContext": {
        useLanguage: () => ({ t: (k: string) => k }),
      },
      "@screens/Notes/services/zustand": {
        useNotesStore: <T>(
          selector: (state: {
            settings: { useVaultPassword: boolean; syncEnabled: boolean };
            updateSettings: typeof updateSettings;
          }) => T,
        ) =>
          selector({
            settings: { useVaultPassword: false, syncEnabled: true },
            updateSettings,
          }),
      },
      "@screens/Notes/styles/useStylesNotesScreen": {
        __esModule: true,
        default: () => ({ styles: new Proxy({}, { get: () => ({}) }) }),
      },
    });

    harness.resetCursors();
    const nodes = collectVNodes(mod.default());
    const switches = nodes.filter((n) => n.type === "Switch");
    expect(switches).toHaveLength(2);

    (switches[0].props.onValueChange as (val: boolean) => void)(true);
    expect(updateSettings).toHaveBeenCalledWith({ useVaultPassword: true });

    (switches[1].props.onValueChange as (val: boolean) => void)(false);
    expect(updateSettings).toHaveBeenCalledWith({ syncEnabled: false });

    const pressable = nodes.find((n) => n.type === "Pressable");
    (pressable?.props.onPress as () => void)();
    expect(updateSettings).toHaveBeenCalledWith({ syncEnabled: false });
  });

  it("NotesSelectionActions invokes bulk action callbacks", () => {
    const harness = createReactTestHarness();
    const onHide = jest.fn();
    const onPin = jest.fn();
    const onMove = jest.fn();
    const onDelete = jest.fn();
    const onCancel = jest.fn();

    const mod = loadTranspiledModule<{
      default: (props: Record<string, unknown>) => unknown;
    }>("src/features/Notes/components/list/NotesSelectionActions.tsx", {
      react: { __esModule: true, default: harness.hooks, ...harness.hooks },
      "react/jsx-runtime": {
        jsx: harness.jsxFactory,
        jsxs: harness.jsxFactory,
        Fragment: harness.hooks.Fragment,
      },
      "react-native": { Pressable: "Pressable" },
      "react-native-paper": { Icon: "Icon" },
      "react-native-reanimated": {
        __esModule: true,
        default: { View: "Animated.View" },
        FadeInDown: { duration: () => ({}) },
        FadeOutDown: { duration: () => ({}) },
      },
      "@utils": {
        memoDeep: <T>(c: T): T => c,
      },
      "@screens/Notes/styles/useStylesNotesScreen": {
        __esModule: true,
        default: () => ({
          styles: new Proxy({}, { get: () => ({}) }),
          colors: { text: "#000", error: "#f00" },
        }),
      },
    });

    const nodes = collectVNodes(
      mod.default({ onHide, onPin, onMove, onDelete, onCancel }),
    );
    const buttons = nodes.filter((n) => n.type === "Pressable");
    expect(buttons).toHaveLength(5);
    buttons.forEach((btn) => (btn.props.onPress as () => void)());

    expect(onHide).toHaveBeenCalledTimes(1);
    expect(onPin).toHaveBeenCalledTimes(1);
    expect(onMove).toHaveBeenCalledTimes(1);
    expect(onDelete).toHaveBeenCalledTimes(1);
    expect(onCancel).toHaveBeenCalledTimes(1);
  });

  it("PDF.web renders without requiring LayoutProvider context inside Portals", () => {
    const harness = createReactTestHarness();
    const mod = loadTranspiledModule<{
      default: (props: { source: { uri: string } }) => unknown;
    }>("src/utils/cross/PDF.web.tsx", {
      react: { __esModule: true, default: harness.hooks, ...harness.hooks },
      "react/jsx-runtime": {
        jsx: harness.jsxFactory,
        jsxs: harness.jsxFactory,
        Fragment: harness.hooks.Fragment,
      },
      "react-native": {
        useWindowDimensions: () => ({ width: 1280, height: 800 }),
      },
      "../TOP_LEVEL": {
        Logger: class {
          error() {}
        },
      },
      "@modules": {
        windowModule: {},
      },
    });

    harness.resetCursors();
    const vnode = mod.default({
      source: { uri: "blob:http://localhost/pdf-1" },
    }) as VNode;
    expect(vnode.type).toBe("div");
  });

  it("NotesNavigator initializes and cleans up useNotesStore without a Context Provider", () => {
    const harness = createReactTestHarness();
    const initialize = jest.fn(async () => {});
    const cleanup = jest.fn();

    const mod = loadTranspiledModule<{
      default: (props: Record<string, unknown>) => unknown;
    }>("src/features/Notes/screens/index.tsx", {
      react: { __esModule: true, default: harness.hooks, ...harness.hooks },
      "react/jsx-runtime": {
        jsx: harness.jsxFactory,
        jsxs: harness.jsxFactory,
        Fragment: harness.hooks.Fragment,
      },
      "react-native": { StyleSheet: { create: <T>(s: T): T => s } },
      "react-native-paper": { BottomNavigation: "BottomNavigation" },
      "react-native-reanimated": {
        __esModule: true,
        default: { View: "Animated.View" },
        FadeInDown: { duration: () => ({}) },
        FadeOutDown: { duration: () => ({}) },
      },
      "@utils": {
        memoDeep: <T>(c: T): T => c,
      },
      "@context/LanguageContext": {
        useLanguage: () => ({ t: (k: string) => k }),
      },
      "@screens/Notes/services/zustand": {
        useNotesStore: <T>(
          selector: (state: {
            initialize: typeof initialize;
            cleanup: typeof cleanup;
          }) => T,
        ) => selector({ initialize, cleanup }),
      },
      "@screens/Notes/screens/Notes": {
        __esModule: true,
        default: "Notes",
      },
      "@screens/Notes/screens/NotesViewer": {
        __esModule: true,
        default: "NotesViewer",
      },
      "@screens/Notes/screens/NotesSettings": {
        __esModule: true,
        default: "NotesSettings",
      },
      "@/common/components/BottomNavigator/styles/useStylesBottomNavigator": {
        useStylesBottomNavigator: () => ({
          colors: { primary: "#111", background: "#fff", text: "#000" },
        }),
      },
    });

    harness.resetCursors();
    const rootNode = mod.default({}) as VNode;
    expect(rootNode.type).toBe("BottomNavigation");

    harness.runEffects();
    expect(initialize).toHaveBeenCalledTimes(1);
    expect(cleanup).not.toHaveBeenCalled();

    harness.unmount();
    expect(cleanup).toHaveBeenCalledTimes(1);
  });
});

describe("Notes Zustand store (createNotesStore)", () => {
  const makeNote = (overrides: Partial<NotesItem> = {}): NotesItem => ({
    id: "n1",
    title: "Note 1",
    content: "Body",
    folderId: null,
    isPinned: false,
    isHidden: false,
    createdAt: "2026-01-01T00:00:00.000Z",
    updatedAt: "2026-01-01T00:00:00.000Z",
    attachments: [],
    richTextRuns: [],
    ...overrides,
  });

  const makeFolder = (overrides: Partial<NotesFolder> = {}): NotesFolder => ({
    id: "f1",
    name: "Work",
    createdAt: "2026-01-01T00:00:00.000Z",
    updatedAt: "2026-01-01T00:00:00.000Z",
    ...overrides,
  });

  const makeAttachment = (
    overrides: Partial<NotesAttachment> = {},
  ): NotesAttachment => ({
    id: "att-1",
    noteId: "n1",
    type: "image",
    name: "photo.png",
    uri: "blob:photo-1",
    mimeType: "image/png",
    size: 42,
    createdAt: "2026-01-01T00:00:00.000Z",
    ...overrides,
  });

  const createMockBundle = () => {
    const notesService: jest.Mocked<NotesService> = {
      initialize: jest.fn(async () => {}),
      getFolders: jest.fn(async () => [makeFolder()]),
      createFolder: jest.fn(async (name: string) =>
        name.trim() ? makeFolder({ id: "f2", name: name.trim() }) : null,
      ),
      loadWorkspaceNotes: jest.fn(async ({ isHiddenUnlocked }) => ({
        notes: [makeNote()],
        hiddenNotes: isHiddenUnlocked
          ? [makeNote({ id: "h1", title: "Secret", isHidden: true })]
          : [],
      })),
      createDraftNote: jest.fn(async ({ selectedFolderId, untitledTitle }) => ({
        id: "draft-1",
        title: untitledTitle,
        content: "",
        folderId: selectedFolderId === ALL_FOLDER_ID ? null : selectedFolderId,
      })),
      saveDraftNote: jest.fn(async () => {}),
      attachFileToDraft: jest.fn(async (noteId, attachment) =>
        makeAttachment({
          id: "att-saved",
          noteId,
          name: attachment.name,
          uri: attachment.uri,
          mimeType: attachment.mimeType,
          size: attachment.size,
        }),
      ),
      pinNote: jest.fn(async () => {}),
      hideNote: jest.fn(async () => {}),
      bulkDelete: jest.fn(async () => {}),
      bulkSetPinned: jest.fn(async () => {}),
      bulkSetHidden: jest.fn(async () => {}),
      bulkMove: jest.fn(async () => {}),
    };

    const securityService: jest.Mocked<NotesSecurityService> = {
      getSettings: jest.fn((): NotesSettings => ({
        useVaultPassword: true,
        syncEnabled: false,
      })),
      updateSettings: jest.fn((current, patch) => ({ ...current, ...patch })),
      hasOwnPassword: jest.fn(() => true),
      setNotesPassword: jest.fn((password) => password.trim().length > 0),
      validateUnlockPassword: jest.fn(
        (candidate) => candidate === "valid-pass",
      ),
    };

    const createMockRecorder = (): NotesAudioRecorderAdapter => ({
      isSupported: jest.fn(() => true),
      requestPermission: jest.fn(async () => true),
      start: jest.fn(async () => ({ ok: true as const })),
      pause: jest.fn(async () => ({
        ok: true as const,
        result: { uri: "file:///rec.m4a" },
      })),
      cancel: jest.fn(async () => {}),
      dispose: jest.fn(),
      cleanupTemporaryUri: jest.fn(),
      readRecordingMetadata: jest.fn(async () => ({
        mimeType: "audio/mp4",
        size: 128,
      })),
    });

    const createMockPlayerFactory = (): NotesAudioPlayerFactory =>
      jest.fn((): NotesAudioPlayerHandle => ({
        playing: false,
        currentTime: 0,
        duration: 0,
        play: jest.fn(),
        pause: jest.fn(),
        seekTo: jest.fn(async () => {}),
        remove: jest.fn(),
      }));

    const bundle: NotesServicesBundle = {
      notesService,
      securityService,
      adapters: {
        createAudioRecorder: jest.fn(createMockRecorder),
        audioPlayerFactory: createMockPlayerFactory(),
        filePicker: { pickAttachment: jest.fn(async () => null) },
        shareAdapter: {
          shareNoteText: jest.fn(async () => "shared" as const),
          shareAttachment: jest.fn(async () => true),
        },
        feedbackAdapter: {
          showAlert: jest.fn(),
          confirmDelete: jest.fn(),
        },
      },
    };

    const createServices = jest.fn(() => bundle);
    return { createServices, bundle, notesService, securityService };
  };

  afterEach(() => {
    jest.clearAllMocks();
  });

  it("lazily composes services, deduplicates concurrent initialize(), and hydrates initial state", async () => {
    const { createServices, notesService, securityService } =
      createMockBundle();
    let resolveInit!: () => void;
    notesService.initialize.mockImplementationOnce(
      () =>
        new Promise<void>((resolve) => {
          resolveInit = resolve;
        }),
    );

    const store = createNotesStore({ createServices });
    expect(createServices).not.toHaveBeenCalled();

    const firstInit = store.getState().initialize();
    const secondInit = store.getState().initialize();

    expect(createServices).toHaveBeenCalledTimes(1);
    expect(notesService.initialize).toHaveBeenCalledTimes(1);
    expect(securityService.getSettings).toHaveBeenCalledTimes(1);
    expect(store.getState().settings).toEqual({
      useVaultPassword: true,
      syncEnabled: false,
    });
    expect(store.getState().hasOwnPassword).toBe(true);

    resolveInit();
    await Promise.all([firstInit, secondInit]);

    expect(store.getState().isLoading).toBe(false);
    expect(store.getState().folders).toHaveLength(1);
    expect(store.getState().notes).toHaveLength(1);
    expect(store.getState().hiddenNotes).toEqual([]);
  });

  it("discards stale out-of-order search results when query or folder changes rapidly", async () => {
    const { createServices, notesService } = createMockBundle();
    const store = createNotesStore({ createServices });
    await store.getState().initialize();

    let resolveFirst!: (val: {
      notes: NotesItem[];
      hiddenNotes: NotesItem[];
    }) => void;
    let resolveSecond!: (val: {
      notes: NotesItem[];
      hiddenNotes: NotesItem[];
    }) => void;

    notesService.loadWorkspaceNotes
      .mockImplementationOnce(
        () =>
          new Promise((resolve) => {
            resolveFirst = resolve;
          }),
      )
      .mockImplementationOnce(
        () =>
          new Promise((resolve) => {
            resolveSecond = resolve;
          }),
      );

    store.getState().setQuery("old");
    store.getState().setSelectedFolderId("");

    expect(store.getState().query).toBe("old");
    expect(store.getState().selectedFolderId).toBe(ALL_FOLDER_ID);

    resolveSecond({
      notes: [makeNote({ id: "latest", title: "Latest Note" })],
      hiddenNotes: [],
    });
    await Promise.resolve();
    await Promise.resolve();

    resolveFirst({
      notes: [makeNote({ id: "stale", title: "Stale Note" })],
      hiddenNotes: [],
    });
    await Promise.resolve();
    await Promise.resolve();

    expect(store.getState().notes.map((item) => item.id)).toEqual(["latest"]);
  });

  it("handles selection, bulkDelete draft clearing, draft updates, security unlock, and cleanup", async () => {
    const { createServices, notesService } = createMockBundle();
    const attachment = makeAttachment({ id: "att-existing" });
    notesService.loadWorkspaceNotes.mockImplementation(
      async ({ isHiddenUnlocked }) => ({
        notes: [makeNote({ id: "n1", attachments: [attachment] })],
        hiddenNotes: isHiddenUnlocked
          ? [makeNote({ id: "h1", isHidden: true })]
          : [],
      }),
    );

    const store = createNotesStore({ createServices });
    await store.getState().initialize();

    await store.getState().createNote("Untitled Draft");
    expect(notesService.createDraftNote).toHaveBeenCalledWith({
      selectedFolderId: ALL_FOLDER_ID,
      untitledTitle: "Untitled Draft",
    });

    store.getState().openNote(store.getState().notes[0]);
    expect(store.getState().draftNote?.id).toBe("n1");

    store
      .getState()
      .setDraftNote((prev) =>
        prev ? { ...prev, title: "Updated Title" } : prev,
      );
    expect(store.getState().draftNote?.title).toBe("Updated Title");

    await store.getState().saveDraft({ closeDraft: true });
    expect(notesService.saveDraftNote).toHaveBeenCalledWith({
      draft: {
        id: "n1",
        title: "Updated Title",
        content: "Body",
        folderId: null,
      },
      existingAttachments: [attachment],
    });
    expect(store.getState().draftNote).toBeNull();

    store.getState().openNote(store.getState().notes[0]);
    store.getState().toggleSelection("n1");
    expect(getSelectedNoteIds(store.getState().selectedMap)).toEqual(["n1"]);

    const deletedIds = await store.getState().bulkDelete();
    expect(deletedIds).toEqual(["n1"]);
    expect(store.getState().draftNote).toBeNull();
    expect(getSelectedNoteIds(store.getState().selectedMap)).toEqual([]);

    expect(store.getState().validateUnlockPassword("wrong")).toBe(false);
    expect(store.getState().isHiddenUnlocked).toBe(false);

    expect(store.getState().validateUnlockPassword("valid-pass")).toBe(true);
    expect(store.getState().isHiddenUnlocked).toBe(true);
    await Promise.resolve();
    await Promise.resolve();
    expect(store.getState().hiddenNotes.map((n) => n.id)).toEqual(["h1"]);

    store.getState().updateSettings({ syncEnabled: true });
    expect(store.getState().settings.syncEnabled).toBe(true);

    store.getState().cleanup();
    expect(store.getState().isHiddenUnlocked).toBe(false);
    expect(store.getState().hiddenNotes).toEqual([]);
    expect(store.getState().notes).toEqual([]);
    expect(store.getState().draftNote).toBeNull();
    expect(store.getState().query).toBe("");
    expect(store.getState().selectedFolderId).toBe(ALL_FOLDER_ID);
  });

  it("createExpoAudioPlayerFactory preserves the underlying AudioPlayer this binding for native methods", async () => {
    const calls: string[] = [];
    const mockNativePlayer = {
      playing: false,
      currentTime: 1.5,
      duration: 8,
      play(this: unknown) {
        if (this !== mockNativePlayer) {
          throw new Error("Cannot convert '[object Object]' to a Kotlin type");
        }
        calls.push("play");
        mockNativePlayer.playing = true;
      },
      pause(this: unknown) {
        if (this !== mockNativePlayer) {
          throw new Error("Cannot convert '[object Object]' to a Kotlin type");
        }
        calls.push("pause");
        mockNativePlayer.playing = false;
      },
      async seekTo(this: unknown, seconds: number) {
        if (this !== mockNativePlayer) {
          throw new Error("Cannot convert '[object Object]' to a Kotlin type");
        }
        calls.push(`seekTo:${seconds}`);
        mockNativePlayer.currentTime = seconds;
      },
      remove(this: unknown) {
        if (this !== mockNativePlayer) {
          throw new Error("Cannot convert '[object Object]' to a Kotlin type");
        }
        calls.push("remove");
      },
    };

    const createAudioPlayer = jest.fn<
      (source: { uri: string }) => typeof mockNativePlayer
    >(() => mockNativePlayer);
    const mod = loadTranspiledModule<{
      createExpoAudioPlayerFactory: () => (
        uri: string,
      ) => NotesAudioPlayerHandle;
    }>("src/features/Notes/infrastructure/audio/expoAudioPlayerFactory.ts", {
      "expo-audio": { createAudioPlayer },
    });

    const factory = mod.createExpoAudioPlayerFactory();
    const handle = factory("file:///data/notes/my audio.wav");
    expect(createAudioPlayer).toHaveBeenCalledWith({
      uri: "file:///data/notes/my%20audio.wav",
    });

    handle.play();
    expect(handle.playing).toBe(true);
    await handle.seekTo(3);
    expect(handle.currentTime).toBe(3);
    expect(handle.duration).toBe(8);
    handle.pause();
    expect(handle.playing).toBe(false);
    handle.remove();

    expect(calls).toEqual(["play", "seekTo:3", "pause", "remove"]);
  });
});
