import fs from "node:fs";
import path from "node:path";
import * as ts from "typescript";
import { afterEach, describe, expect, it, jest } from "@jest/globals";
import { createNotesSecurityService } from "@screens/Notes/application/notesSecurityService";
import { createNotesService } from "@screens/Notes/application/notesService";
import { formatNotesWithPreview } from "@screens/Notes/application/notesPresentation";
import type {
  NotesAttachmentStorage,
  NotesRepository,
  NotesSettingsStore,
} from "@screens/Notes/domain/contracts";
import { ALL_FOLDER_ID } from "@screens/Notes/domain/models";
import { createWebAttachmentStorage } from "@screens/Notes/infrastructure/storage/webAttachmentStorage";
import type {
  NotesAttachment,
  NotesFolder,
  NotesItem,
  NotesSettings,
} from "@types";

const makeNote = (overrides: Partial<NotesItem> = {}): NotesItem => ({
  id: "n1",
  title: "Note 1",
  content: "Hello",
  folderId: null,
  isPinned: false,
  isHidden: false,
  createdAt: "2026-01-01T00:00:00.000Z",
  updatedAt: "2026-01-01T00:00:00.000Z",
  attachments: [],
  richTextRuns: [],
  ...overrides,
});

const makeAttachment = (
  overrides: Partial<NotesAttachment> = {},
): NotesAttachment => ({
  id: "att-1",
  noteId: "n1",
  type: "image",
  name: "pic.png",
  uri: "blob:pic",
  mimeType: "image/png",
  size: 10,
  createdAt: "2026-01-01T00:00:00.000Z",
  ...overrides,
});

const createMockRepository = (): jest.Mocked<NotesRepository> => ({
  initialize: jest.fn(async () => {}),
  getFolders: jest.fn(async (): Promise<NotesFolder[]> => []),
  createFolder: jest.fn(async (name: string): Promise<NotesFolder> => ({
    id: "folder-1",
    name,
    createdAt: "2026-01-01T00:00:00.000Z",
    updatedAt: "2026-01-01T00:00:00.000Z",
  })),
  getNotes: jest.fn(async () => []),
  createNote: jest.fn(async (input) =>
    makeNote({
      id: "created-1",
      title: input?.title ?? "Untitled",
      folderId: input?.folderId ?? null,
    }),
  ),
  updateNote: jest.fn(async () => {}),
  deleteNotes: jest.fn(async () => {}),
  moveNotes: jest.fn(async () => {}),
  setPinned: jest.fn(async () => {}),
  setHidden: jest.fn(async () => {}),
  saveAttachment: jest.fn(async (noteId, params) =>
    makeAttachment({ noteId, name: params.name, uri: params.uri }),
  ),
  removeAttachment: jest.fn(async () => {}),
  searchNotes: jest.fn(async () => []),
});

describe("Notes application: notesService & notesSecurityService", () => {
  it("validates folder names and creates drafts scoped to selected folder", async () => {
    const repo = createMockRepository();
    const service = createNotesService(repo);

    expect(await service.createFolder("   ")).toBeNull();
    expect(repo.createFolder).not.toHaveBeenCalled();

    const createdFolder = await service.createFolder("  Ideas  ");
    expect(createdFolder?.name).toBe("Ideas");
    expect(repo.createFolder).toHaveBeenCalledWith("Ideas");

    const allFolderDraft = await service.createDraftNote({
      selectedFolderId: ALL_FOLDER_ID,
      untitledTitle: "Untitled",
    });
    expect(allFolderDraft.folderId).toBeNull();

    const folderDraft = await service.createDraftNote({
      selectedFolderId: "folder-1",
      untitledTitle: "Untitled",
    });
    expect(folderDraft.folderId).toBe("folder-1");
  });

  it("loads workspace notes with search, folder filter, and hidden-notes gating", async () => {
    const repo = createMockRepository();
    const visible = makeNote({ id: "v1", isHidden: false });
    const hidden = makeNote({ id: "h1", isHidden: true });
    repo.getNotes.mockImplementation(async (options) =>
      options?.includeHidden ? [visible, hidden] : [visible],
    );
    repo.searchNotes.mockResolvedValue([visible]);

    const service = createNotesService(repo);

    const lockedResult = await service.loadWorkspaceNotes({
      query: "",
      folderId: ALL_FOLDER_ID,
      isHiddenUnlocked: false,
    });
    expect(lockedResult.notes).toEqual([visible]);
    expect(lockedResult.hiddenNotes).toEqual([]);

    const unlockedSearch = await service.loadWorkspaceNotes({
      query: "hello",
      folderId: "f1",
      isHiddenUnlocked: true,
    });
    expect(repo.searchNotes).toHaveBeenCalledWith("hello", "f1");
    expect(unlockedSearch.hiddenNotes).toEqual([hidden]);
  });

  it("garbage-collects unreferenced attachments before updating draft and skips empty bulk calls", async () => {
    const repo = createMockRepository();
    const service = createNotesService(repo);

    await service.saveDraftNote({
      draft: {
        id: "n1",
        title: "Updated",
        content: "Keep {{ATTACH:att-1}}",
        folderId: null,
      },
      existingAttachments: [
        makeAttachment({ id: "att-1" }),
        makeAttachment({ id: "att-2" }),
      ],
    });

    expect(repo.removeAttachment).toHaveBeenCalledTimes(1);
    expect(repo.removeAttachment).toHaveBeenCalledWith("att-2");
    expect(repo.updateNote).toHaveBeenCalledWith({
      id: "n1",
      title: "Updated",
      content: "Keep {{ATTACH:att-1}}",
      folderId: null,
    });

    await service.bulkDelete([]);
    await service.bulkSetPinned([], true);
    await service.bulkSetHidden([], true);
    await service.bulkMove([], null);
    expect(repo.deleteNotes).not.toHaveBeenCalled();
    expect(repo.setPinned).not.toHaveBeenCalled();
    expect(repo.setHidden).not.toHaveBeenCalled();
    expect(repo.moveNotes).not.toHaveBeenCalled();
  });

  it("manages security settings and hidden-notes unlock password rules", () => {
    let storedSettings: NotesSettings = {
      syncEnabled: false,
      useVaultPassword: false,
    };
    let storedOwnPassword: string | null = null;
    const store: NotesSettingsStore = {
      getSettings: () => storedSettings,
      saveSettings: (next) => {
        storedSettings = next;
      },
      getOwnPassword: () => storedOwnPassword,
      saveOwnPassword: (pw) => {
        storedOwnPassword = pw;
      },
      getVaultPasswords: () => ({ secret: "vault-123" }),
    };

    const security = createNotesSecurityService(store);
    expect(security.hasOwnPassword()).toBe(false);
    expect(security.setNotesPassword("   ")).toBe(false);
    expect(security.setNotesPassword("  notes-pw ")).toBe(true);
    expect(security.hasOwnPassword()).toBe(true);
    expect(security.validateUnlockPassword("notes-pw", false)).toBe(true);
    expect(security.validateUnlockPassword("vault-123", false)).toBe(false);

    const updated = security.updateSettings(storedSettings, {
      useVaultPassword: true,
    });
    expect(updated.useVaultPassword).toBe(true);
    expect(security.validateUnlockPassword("vault-123", true)).toBe(true);
  });

  it("projects notes into card previews uniformly", () => {
    const projected = formatNotesWithPreview(
      [makeNote({ content: "{{ATTACH:a1}}  First line\nSecond line" })],
      "Empty note",
      (date) => date.toISOString(),
    );

    expect(projected[0].preview).toBe("First line Second line");
    expect(projected[0].formattedUpdatedAt).toBe("2026-01-01T00:00:00.000Z");
  });
});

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

describe("Notes infrastructure: webAttachmentStorage, drizzleNotesRepository & migration compatibility", () => {
  afterEach(() => {
    jest.resetModules();
    jest.clearAllMocks();
  });

  it("persists, caches, resolves, and revokes Web attachment blob URLs via IndexedDB", async () => {
    const records = new Map<
      string,
      { id: string; noteId: string; blob: Blob }
    >();
    let urlCounter = 0;
    const revokedUrls: string[] = [];

    const createRequest = <T>(executor: () => T): IDBRequest<T> => {
      const req: {
        result: T;
        error: null;
        onsuccess: ((ev: Event) => void) | null;
        onerror: ((ev: Event) => void) | null;
      } = {
        result: undefined as unknown as T,
        error: null,
        onsuccess: null,
        onerror: null,
      };
      queueMicrotask(() => {
        req.result = executor();
        req.onsuccess?.(new Event("success"));
      });
      return req as unknown as IDBRequest<T>;
    };

    const mockDb = {
      objectStoreNames: { contains: () => true },
      createObjectStore: jest.fn(),
      onclose: null as (() => void) | null,
      transaction: () => {
        const tx = {
          error: null,
          oncomplete: null as ((ev: Event) => void) | null,
          onerror: null as ((ev: Event) => void) | null,
          objectStore: () => ({
            put: (record: { id: string; noteId: string; blob: Blob }) => {
              records.set(record.id, record);
              queueMicrotask(() => tx.oncomplete?.(new Event("complete")));
            },
            get: (id: string) => createRequest(() => records.get(id)),
            delete: (id: string) => {
              records.delete(id);
              queueMicrotask(() => tx.oncomplete?.(new Event("complete")));
            },
          }),
        };
        return tx as unknown as IDBTransaction;
      },
    } as unknown as IDBDatabase;

    const storage = createWebAttachmentStorage({
      getIndexedDb: () =>
        ({
          open: () => {
            const req = {
              result: mockDb,
              error: null,
              onupgradeneeded: null as
                ((ev: IDBVersionChangeEvent) => void) | null,
              onsuccess: null as ((ev: Event) => void) | null,
              onerror: null as ((ev: Event) => void) | null,
            };
            queueMicrotask(() => req.onsuccess?.(new Event("success")));
            return req as unknown as IDBOpenDBRequest;
          },
        }) as unknown as IDBFactory,
      fetchBlob: async () => new Blob(["hello"], { type: "text/plain" }),
      createObjectUrl: () => `blob:mock-${++urlCounter}`,
      revokeObjectUrl: (url) => {
        revokedUrls.push(url);
      },
    });

    const saved = await storage.save("note-1", "att-1", "test.txt", "blob:src");
    expect(saved.storedUri).toBe("idb-attachment://att-1");
    expect(saved.displayUri).toBe("blob:mock-1");

    expect(await storage.resolveDisplayUri("idb-attachment://att-1")).toBe(
      "blob:mock-1",
    );

    await storage.removeMany([{ id: "att-1", uri: "idb-attachment://att-1" }]);
    expect(revokedUrls).toEqual(["blob:mock-1"]);
    expect(records.has("att-1")).toBe(false);
  });

  it("cleans up stored attachment artifact if SQLite insert fails in drizzleNotesRepository", async () => {
    const removeMany = jest.fn<NotesAttachmentStorage["removeMany"]>(
      async () => {},
    );
    const mockStorage: NotesAttachmentStorage = {
      initialize: jest.fn<NotesAttachmentStorage["initialize"]>(),
      save: jest.fn<NotesAttachmentStorage["save"]>(
        async (_noteId, attachmentId) => ({
          storedUri: `idb-attachment://${attachmentId}`,
          displayUri: `blob:${attachmentId}`,
        }),
      ),
      resolveDisplayUri: jest.fn<NotesAttachmentStorage["resolveDisplayUri"]>(
        async (uri) => uri,
      ),
      removeMany,
    };

    const mod = loadTranspiledModule<{
      createDrizzleNotesRepository: (
        storage: NotesAttachmentStorage,
      ) => NotesRepository;
    }>("src/features/Notes/infrastructure/database/drizzleNotesRepository.ts", {
      "@utils": {
        getRandomUUID: () => "uuid-1",
      },
      "@screens/Notes/infrastructure/database/sqliteNotesDatabase": {
        getNotesDb: async () => ({
          insert: () => ({
            values: async () => {
              throw new Error("SQLite constraint error");
            },
          }),
        }),
        initializeNotesDb: async () => {},
      },
    });
    const repo = mod.createDrizzleNotesRepository(mockStorage);

    await expect(
      repo.saveAttachment("n1", {
        uri: "file:///tmp/a.png",
        name: "a.png",
        type: "image",
        mimeType: "image/png",
        size: 100,
      }),
    ).rejects.toThrow("SQLite constraint error");

    expect(removeMany).toHaveBeenCalledWith([
      { id: "uuid-1", uri: "idb-attachment://uuid-1" },
    ]);
  });

  it("recovers sqlite initialization promise on transient failure and preserves Drizzle SQL migration contract", async () => {
    const execAsync = jest.fn<(sql: string) => Promise<void>>(async () => {});
    const migrateMock = jest
      .fn<() => Promise<void>>()
      .mockRejectedValueOnce(new Error("Transient DB lock"))
      .mockResolvedValueOnce(undefined);

    const mod = loadTranspiledModule<{
      initializeNotesDb: (
        onPrepare?: () => Promise<void> | void,
      ) => Promise<void>;
    }>("src/features/Notes/infrastructure/database/sqliteNotesDatabase.ts", {
      "expo-sqlite": {
        openDatabaseAsync: jest.fn(async () => ({ execAsync })),
      },
      "drizzle-orm/expo-sqlite": {
        drizzle: (client: unknown) => ({ $client: client }),
      },
      "drizzle-orm/expo-sqlite/migrator": {
        migrate: migrateMock,
      },
      "@screens/Notes/services/drizzle/migrations": {
        __esModule: true,
        default: { journal: {}, migrations: {} },
      },
    });

    await expect(mod.initializeNotesDb()).rejects.toThrow("Transient DB lock");
    await expect(mod.initializeNotesDb()).resolves.toBeUndefined();
    expect(execAsync).toHaveBeenCalledWith("PRAGMA foreign_keys = ON;");
    expect(migrateMock).toHaveBeenCalledTimes(2);

    const migrationSql = fs.readFileSync(
      path.resolve(
        __dirname,
        "../src/features/Notes/services/drizzle/0000_white_medusa.sql",
      ),
      "utf8",
    );
    expect(migrationSql).toContain("CREATE TABLE IF NOT EXISTS `folders`");
    expect(migrationSql).toContain(
      "CREATE TABLE IF NOT EXISTS `note_attachments`",
    );
    expect(migrationSql).toContain("CREATE TABLE IF NOT EXISTS `notes`");
    expect(migrationSql).toContain("ON DELETE cascade");
  });

  it("persists and cleans up native attachments under Paths.document/notes/<noteId>/", async () => {
    const createdDirs: string[] = [];
    const copiedDestinations: string[] = [];
    const deletedFiles: string[] = [];

    class MockDirectory {
      uri: string;
      exists = false;
      constructor(...parts: Array<string | { uri: string }>) {
        this.uri = parts
          .map((p) => (typeof p === "string" ? p : p.uri))
          .join("/");
      }
      create() {
        this.exists = true;
        createdDirs.push(this.uri);
      }
    }

    class MockFile {
      uri: string;
      exists = true;
      constructor(base: string | { uri: string }, name?: string) {
        const baseUri = typeof base === "string" ? base : base.uri;
        this.uri = name ? `${baseUri}/${name}` : baseUri;
      }
      copy(dest: MockFile) {
        copiedDestinations.push(dest.uri);
      }
      delete() {
        deletedFiles.push(this.uri);
      }
    }

    const mod = loadTranspiledModule<{
      createNativeAttachmentStorage: () => NotesAttachmentStorage;
    }>("src/features/Notes/infrastructure/storage/nativeAttachmentStorage.ts", {
      "expo-file-system": {
        Directory: MockDirectory,
        File: MockFile,
        Paths: { document: { uri: "file:///docs" } },
      },
    });

    const nativeStorage = mod.createNativeAttachmentStorage();
    await nativeStorage.initialize();
    const saved = await nativeStorage.save(
      "note-99",
      "att-7",
      "my file (1).pdf",
      "file:///cache/picked.pdf",
    );

    expect(createdDirs).toContain("file:///docs/notes");
    expect(createdDirs).toContain("file:///docs/notes/note-99");
    expect(saved.storedUri).toBe(
      "file:///docs/notes/note-99/att-7-my_file__1_.pdf",
    );
    expect(copiedDestinations).toEqual([saved.storedUri]);
    expect(await nativeStorage.resolveDisplayUri(saved.storedUri)).toBe(
      saved.storedUri,
    );

    await nativeStorage.removeMany([{ id: "att-7", uri: saved.storedUri }]);
    expect(deletedFiles).toEqual([saved.storedUri]);
  });

  it("selects platform adapters via REPLACERS in createNotesServices", () => {
    const pickFactory = (isWeb: boolean): string => {
      const mod = loadTranspiledModule<{
        createNotesServices: () => {
          adapters: {
            createAudioRecorder: () => { kind: string };
            shareAdapter: { kind: string };
            feedbackAdapter: { kind: string };
          };
        };
      }>("src/features/Notes/composition/createNotesServices.ts", {
        "@utils": {
          REPLACERS: { isWeb, isNative: !isWeb },
          getRandomUUID: () => "id-1",
          storageManagement: {
            get: jest.fn(),
            save: jest.fn(),
          },
        },
        "@screens/Notes/infrastructure/storage/webAttachmentStorage": {
          createWebAttachmentStorage: () => ({ kind: "web-storage" }),
        },
        "@screens/Notes/infrastructure/storage/nativeAttachmentStorage": {
          createNativeAttachmentStorage: () => ({ kind: "native-storage" }),
        },
        "@screens/Notes/infrastructure/audio/webAudioRecorder": {
          createWebAudioRecorder: () => ({ kind: "web-recorder" }),
        },
        "@screens/Notes/infrastructure/audio/nativeAudioRecorder": {
          createNativeAudioRecorder: () => ({ kind: "native-recorder" }),
        },
        "@screens/Notes/infrastructure/audio/expoAudioPlayerFactory": {
          createExpoAudioPlayerFactory: () => jest.fn(),
        },
        "@screens/Notes/infrastructure/platform/expoDocumentFilePicker": {
          createExpoDocumentFilePicker: () => ({ pickAttachment: jest.fn() }),
        },
        "@screens/Notes/infrastructure/platform/webNotesShare": {
          createWebNotesShare: () => ({ kind: "web-share" }),
        },
        "@screens/Notes/infrastructure/platform/nativeNotesShare": {
          createNativeNotesShare: () => ({ kind: "native-share" }),
        },
        "@screens/Notes/infrastructure/platform/webNotesFeedback": {
          createWebNotesFeedback: () => ({ kind: "web-feedback" }),
        },
        "@screens/Notes/infrastructure/platform/nativeNotesFeedback": {
          createNativeNotesFeedback: () => ({ kind: "native-feedback" }),
        },
        "@screens/Notes/infrastructure/database/drizzleNotesRepository": {
          createDrizzleNotesRepository: (storage: { kind: string }) => ({
            storageKind: storage.kind,
          }),
        },
        "@screens/Notes/infrastructure/storage/appStorageNotesSettingsStore": {
          createAppStorageNotesSettingsStore: () => ({
            getSettings: jest.fn(),
            saveSettings: jest.fn(),
            getOwnPassword: jest.fn(),
            saveOwnPassword: jest.fn(),
            getVaultPasswords: jest.fn(),
          }),
        },
      });
      const services = mod.createNotesServices();
      return [
        services.adapters.createAudioRecorder().kind,
        services.adapters.shareAdapter.kind,
        services.adapters.feedbackAdapter.kind,
      ].join("|");
    };

    expect(pickFactory(true)).toBe("web-recorder|web-share|web-feedback");
    expect(pickFactory(false)).toBe(
      "native-recorder|native-share|native-feedback",
    );
  });
});
