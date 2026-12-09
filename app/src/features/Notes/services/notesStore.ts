import {
  NotesServicesBundle,
  NotesPlatformAdapters,
} from "@screens/Notes/composition/createNotesServices";
import {
  NotesDraft,
  ALL_FOLDER_ID,
  SaveAttachmentInput,
  DEFAULT_NOTES_SETTINGS,
} from "@screens/Notes/domain/models";
import {
  NotesItem,
  NotesFolder,
  NotesSettings,
  NotesSyncSource,
  NotesAttachment,
  GetStatesZustand,
} from "@types";
import { create } from "zustand";
import { findNoteById } from "@screens/Notes/domain/noteDocument";
import { getValueState, Timers } from "@common";
import { sessionManager, storageManagement, tTyped } from "@utils";

export type NotesStoreOptions = {
  onError?: (message: string, error: unknown) => void;
  createServices: () => NotesServicesBundle;
};

type NotesDraftSetterState = GetStatesZustand<{
  query: string;
  draftNote: NotesDraft | null;
}>;

type OmitSetters<T> = {
  [K in keyof T as K extends `set${Capitalize<string>}` ? never : K]: T[K];
};

type NotesStoreData = NotesDraftSetterState & {
  notes: NotesItem[];
  folders: NotesFolder[];
  settings: NotesSettings;
  isLoading: boolean;
  isSaving: boolean;
  isSyncing: boolean;
  lastSavedAt: string | null;
  lastSyncedAt: string | null;
  hiddenNotes: NotesItem[];
  selectedMap: Record<string, boolean>;
  hasOwnPassword: boolean;
  selectedFolderId: string;
  isHiddenUnlocked: boolean;
};

type NotesStoreActions = {
  cleanup: () => void;
  refresh: () => Promise<void>;
  openNote: (note: NotesItem) => void;
  bulkMove: (folderId: string | null) => Promise<void>;
  syncNotes: (options?: { showFeedback?: boolean }) => Promise<void>;
  syncNotesOnEnter: () => Promise<void>;
  handleSessionLogin: () => Promise<void>;
  handleSessionLogout: () => Promise<void>;
  saveDraft: (options?: {
    closeDraft?: boolean;
    ignoreRemovedAttachmentIds?: ReadonlySet<string>;
  }) => Promise<void>;
  closeNote: () => void;
  loadNotes: () => Promise<void>;
  createNote: (untitledTitle: string) => Promise<void>;
  initialize: () => Promise<void>;
  bulkDelete: () => Promise<string[]>;
  pinNoteById: (noteId: string, isPinned: boolean) => Promise<void>;
  setNoteSyncSource: (
    noteId: string,
    syncSource: NotesSyncSource,
  ) => Promise<void>;
  bulkSetSyncSource: (syncSource: NotesSyncSource) => Promise<void>;
  loadFolders: () => Promise<void>;
  getAdapters: () => NotesPlatformAdapters;
  createFolder: (name: string) => Promise<boolean>;
  hideNoteById: (noteId: string) => Promise<void>;
  bulkSetPinned: (isPinned: boolean) => Promise<void>;
  bulkSetHidden: (isHidden: boolean) => Promise<void>;
  attachToDraft: (
    attachment: SaveAttachmentInput,
  ) => Promise<NotesAttachment | undefined>;
  updateSettings: (patch: Partial<NotesSettings>) => void;
  deleteNoteById: (noteId: string) => Promise<void>;
  resetSelection: () => void;
  toggleSelection: (noteId: string) => void;
  setNotesPassword: (password: string) => void;
  setSelectedFolderId: (folderId: string) => void;
  validateUnlockPassword: (password: string) => boolean;
};

export type NotesStoreState = NotesStoreData & NotesStoreActions;

export const getSelectedNoteIds = (
  selectedMap: Record<string, boolean>,
): string[] =>
  Object.entries(selectedMap)
    .filter(([, isSelected]) => isSelected)
    .map(([id]) => id);

const createInitialData = (): OmitSetters<NotesStoreData> => ({
  notes: [],
  query: "",
  folders: [],
  isSaving: false,
  settings: { ...DEFAULT_NOTES_SETTINGS },
  isLoading: true,
  draftNote: null,
  isSyncing: false,
  hiddenNotes: [],
  selectedMap: {},
  lastSavedAt: null,
  lastSyncedAt: null,
  hasOwnPassword: false,
  isHiddenUnlocked: false,
  selectedFolderId: ALL_FOLDER_ID,
});

const SYNC_DEBOUNCE_MS = 450;

export const createNotesStore = ({
  onError,
  createServices,
}: NotesStoreOptions) =>
  create<NotesStoreState>()((set, get) => {
    let bundle: NotesServicesBundle | null = null;
    let initPromise: Promise<void> | null = null;
    let dbReadyPromise: Promise<void> | null = null;
    let sessionEpoch = 0;
    let isInitialized = false;
    let loadNotesRequestId = 0;
    let loadFoldersRequestId = 0;
    let syncDebounceTimer: ReturnType<typeof Timers.setTimeout> | null = null;

    const getBundle = (): NotesServicesBundle => {
      if (!bundle) bundle = createServices();

      return bundle;
    };

    const ensureDbReady = async (): Promise<void> => {
      if (dbReadyPromise) return dbReadyPromise;
      dbReadyPromise = getBundle()
        .notesService.initialize()
        .catch((error) => {
          dbReadyPromise = null;
          throw error;
        });
      return dbReadyPromise;
    };

    const clearSyncTimer = () => {
      Timers.clearTimeout(syncDebounceTimer);
      syncDebounceTimer = null;
    };

    const loadNotes = async () => {
      const epoch = sessionEpoch;
      const requestId = ++loadNotesRequestId;
      const { query, selectedFolderId, isHiddenUnlocked } = get();

      try {
        const workspace = await getBundle().notesService.loadWorkspaceNotes({
          query,
          folderId: selectedFolderId,
          isHiddenUnlocked,
        });

        if (epoch !== sessionEpoch || requestId !== loadNotesRequestId) {
          return;
        }

        set((state) => ({
          notes: workspace.notes,
          hiddenNotes: state.isHiddenUnlocked ? workspace.hiddenNotes : [],
        }));
      } catch (error) {
        onError?.("Failed to load notes", error);
      }
    };

    const loadFolders = async () => {
      const epoch = sessionEpoch;
      const requestId = ++loadFoldersRequestId;

      try {
        const result = await getBundle().notesService.getFolders();
        if (epoch !== sessionEpoch || requestId !== loadFoldersRequestId) {
          return;
        }
        set({ folders: result });
      } catch (error) {
        onError?.("Failed to load folders", error);
      }
    };

    const refresh = async () => {
      await Promise.all([loadFolders(), loadNotes()]);
    };

    const runSyncCore = async (options?: { showFeedback?: boolean }) => {
      const epoch = sessionEpoch;
      const currentBundle = getBundle();
      set({ isSyncing: true });

      try {
        await storageManagement.waitUntilInitialized();
        await ensureDbReady();
        const result = await currentBundle.syncService.syncNow();
        if (epoch !== sessionEpoch) return;

        if (result.status === "synced") {
          set({ lastSyncedAt: result.syncedAt });
          if (isInitialized) {
            await refresh();
          }
          return;
        }

        if (options?.showFeedback) {
          if (result.status === "unauthenticated") {
            currentBundle.adapters.feedbackAdapter.showAlert(
              tTyped("notes.syncEnabled"),
              tTyped("notes.syncLoginRequired"),
            );
          } else if (result.status === "error") {
            currentBundle.adapters.feedbackAdapter.showAlert(
              tTyped("notes.syncFailed"),
              result.error,
            );
          }
        }
      } catch (error) {
        onError?.("Failed to sync notes", error);
      } finally {
        if (epoch === sessionEpoch) {
          set({ isSyncing: false });
        }
      }
    };

    const syncNotes = async (options?: { showFeedback?: boolean }) => {
      if (!isInitialized) return;
      await runSyncCore(options);
    };

    const scheduleBackgroundSync = () => {
      if (!get().settings.syncEnabled || !isInitialized) return;
      clearSyncTimer();
      syncDebounceTimer = Timers.setTimeout(() => {
        syncDebounceTimer = null;
        void syncNotes();
      }, SYNC_DEBOUNCE_MS);
    };

    const runBulkAction = async (
      action: (ids: string[]) => Promise<void>,
      options?: { clearDeletedDraft?: boolean },
    ): Promise<string[]> => {
      const epoch = sessionEpoch;
      const selectedIds = getSelectedNoteIds(get().selectedMap);
      if (selectedIds.length === 0) return [];

      await action(selectedIds);
      if (epoch !== sessionEpoch) return selectedIds;

      set((state) => ({
        selectedMap: {},
        draftNote:
          options?.clearDeletedDraft &&
          state.draftNote &&
          selectedIds.includes(state.draftNote.id)
            ? null
            : state.draftNote,
      }));
      await refresh();
      scheduleBackgroundSync();
      return selectedIds;
    };

    return {
      ...createInitialData(),

      setDraftNote: (value) =>
        set({ draftNote: getValueState(value, () => get().draftNote) }),

      getAdapters: () => getBundle().adapters,

      initialize: async () => {
        if (isInitialized) {
          await sessionManager.waitUntilInitialized();
          if (!sessionManager.getSessionData().isLoggedIn) {
            await get().handleSessionLogout();
            await refresh();
            return;
          }
          await refresh();
          if (get().settings.syncEnabled) {
            void runSyncCore();
          }
          return;
        }
        if (initPromise) {
          return initPromise;
        }

        const epoch = sessionEpoch;
        await storageManagement.waitUntilInitialized();
        const { securityService, syncService, notesService } = getBundle();
        const loadedSettings = securityService.getSettings();
        set({
          settings: loadedSettings,
          isLoading: true,
          hasOwnPassword: securityService.hasOwnPassword(),
          lastSyncedAt: syncService.getLastSyncedAt(),
        });

        initPromise = (async () => {
          try {
            await Promise.all([
              ensureDbReady(),
              sessionManager.waitUntilInitialized(),
            ]);
            if (epoch !== sessionEpoch) return;
            isInitialized = true;
            if (!sessionManager.getSessionData().isLoggedIn) {
              await notesService.removeServerSyncedNotes();
              syncService.clearLastSyncRecord();
              if (epoch === sessionEpoch) {
                set({ lastSyncedAt: null });
              }
            }
            await refresh();
            if (
              loadedSettings.syncEnabled &&
              sessionManager.getSessionData().isLoggedIn
            ) {
              await runSyncCore();
            }
          } catch (error) {
            onError?.("Failed to initialize notes", error);
          } finally {
            initPromise = null;
            if (epoch === sessionEpoch) {
              set({ isLoading: false });
            }
          }
        })();

        return initPromise;
      },

      syncNotesOnEnter: async () => {
        await sessionManager.waitUntilInitialized();
        if (initPromise) {
          await initPromise;
          return;
        }
        if (!sessionManager.getSessionData().isLoggedIn) {
          await get().handleSessionLogout();
          return;
        }
        await storageManagement.waitUntilInitialized();
        const { securityService } = getBundle();
        const currentSettings = isInitialized
          ? get().settings
          : securityService.getSettings();
        if (!currentSettings.syncEnabled) return;
        if (!isInitialized) return;
        await runSyncCore();
      },

      handleSessionLogin: async () => {
        await storageManagement.waitUntilInitialized();
        const { securityService, syncService } = getBundle();
        const currentSettings = securityService.getSettings();
        set({
          settings: currentSettings,
          lastSyncedAt: syncService.getLastSyncedAt(),
        });
        if (!currentSettings.syncEnabled) return;
        if (!sessionManager.getSessionData().isLoggedIn) return;
        await runSyncCore();
      },

      handleSessionLogout: async () => {
        clearSyncTimer();
        await storageManagement.waitUntilInitialized();
        await ensureDbReady();
        const { notesService, syncService } = getBundle();
        await notesService.removeServerSyncedNotes();
        syncService.clearLastSyncRecord();
        set((state) => ({
          lastSyncedAt: null,
          selectedMap: {},
          draftNote:
            state.draftNote?.syncSource === "server" ? null : state.draftNote,
        }));
        if (isInitialized) {
          await refresh();
        }
      },

      cleanup: () => {
        clearSyncTimer();
        initPromise = null;
        sessionEpoch += 1;
        isInitialized = false;
        loadNotesRequestId += 1;
        loadFoldersRequestId += 1;
        set(createInitialData());
      },

      refresh,
      syncNotes,
      loadNotes,
      loadFolders,

      setQuery: (query) => {
        set({ query: getValueState(query, () => get().query) });
        if (isInitialized) loadNotes().catch(() => {});
      },

      setSelectedFolderId: (folderId) => {
        set({ selectedFolderId: folderId || ALL_FOLDER_ID });
        if (isInitialized) {
          void loadNotes();
        }
      },

      createFolder: async (name) => {
        const epoch = sessionEpoch;
        const created = await getBundle().notesService.createFolder(name);
        if (!created || epoch !== sessionEpoch) return false;
        await loadFolders();
        scheduleBackgroundSync();
        return true;
      },

      toggleSelection: (noteId) =>
        set((state) => ({
          selectedMap: {
            ...state.selectedMap,
            [noteId]: !state.selectedMap[noteId],
          },
        })),

      resetSelection: () => set({ selectedMap: {} }),

      bulkDelete: () =>
        runBulkAction((ids) => getBundle().notesService.bulkDelete(ids), {
          clearDeletedDraft: true,
        }),

      bulkSetPinned: async (isPinned) => {
        await runBulkAction((ids) =>
          getBundle().notesService.bulkSetPinned(ids, isPinned),
        );
      },

      bulkSetHidden: async (isHidden) => {
        await runBulkAction((ids) =>
          getBundle().notesService.bulkSetHidden(ids, isHidden),
        );
      },

      bulkMove: async (folderId) => {
        await runBulkAction((ids) =>
          getBundle().notesService.bulkMove(ids, folderId),
        );
      },

      bulkSetSyncSource: async (syncSource) => {
        if (
          syncSource === "server" &&
          !sessionManager.getSessionData().isLoggedIn
        ) {
          getBundle().adapters.feedbackAdapter.showAlert(
            tTyped("notes.syncEnabled"),
            tTyped("notes.syncLoginRequired"),
          );
          return;
        }
        await runBulkAction((ids) =>
          getBundle().notesService.bulkSetSyncSource(ids, syncSource),
        );
      },

      createNote: async (untitledTitle) => {
        const epoch = sessionEpoch;
        const { selectedFolderId } = get();
        const draft = await getBundle().notesService.createDraftNote({
          selectedFolderId,
          untitledTitle,
        });
        if (epoch !== sessionEpoch) return;
        set({ draftNote: draft, lastSavedAt: new Date().toISOString() });
        await refresh();
        scheduleBackgroundSync();
      },

      openNote: (note) =>
        set({
          draftNote: {
            id: note.id,
            title: note.title,
            content: note.content,
            folderId: note.folderId,
            syncSource: note.syncSource,
            attachments: [...note.attachments],
          },
          lastSavedAt: note.updatedAt,
        }),

      closeNote: () => set({ draftNote: null, isSaving: false }),

      saveDraft: async (options) => {
        const epoch = sessionEpoch;
        const { draftNote, notes, hiddenNotes } = get();
        if (!draftNote) return;

        set({ isSaving: true });
        try {
          const draftSource = findNoteById(notes, hiddenNotes, draftNote.id);
          await getBundle().notesService.saveDraftNote({
            draft: draftNote,
            existingAttachments: draftSource?.attachments || [],
            ignoreRemovedAttachmentIds: options?.ignoreRemovedAttachmentIds,
          });

          if (epoch !== sessionEpoch) return;
          set({ lastSavedAt: new Date().toISOString() });
          if (options?.closeDraft) set({ draftNote: null });
          await refresh();
          scheduleBackgroundSync();
        } finally {
          if (epoch === sessionEpoch) {
            set({ isSaving: false });
          }
        }
      },

      attachToDraft: async (attachment) => {
        const epoch = sessionEpoch;
        const { draftNote } = get();
        if (!draftNote) return undefined;

        const savedAttachment =
          await getBundle().notesService.attachFileToDraft(
            draftNote.id,
            attachment,
          );
        if (epoch !== sessionEpoch) return undefined;

        set((state) => {
          if (!state.draftNote || state.draftNote.id !== draftNote.id) {
            return state;
          }
          return {
            draftNote: {
              ...state.draftNote,
              attachments: [...state.draftNote.attachments, savedAttachment],
            },
          };
        });

        await refresh();
        return savedAttachment;
      },

      setNoteSyncSource: async (noteId, syncSource) => {
        if (
          syncSource === "server" &&
          !sessionManager.getSessionData().isLoggedIn
        ) {
          getBundle().adapters.feedbackAdapter.showAlert(
            tTyped("notes.syncEnabled"),
            tTyped("notes.syncLoginRequired"),
          );
          return;
        }
        const epoch = sessionEpoch;
        await getBundle().notesService.setNoteSyncSource(noteId, syncSource);
        if (epoch !== sessionEpoch) return;
        set((state) => ({
          draftNote:
            state.draftNote?.id === noteId
              ? { ...state.draftNote, syncSource }
              : state.draftNote,
        }));
        await refresh();
        if (syncSource === "server") {
          scheduleBackgroundSync();
        }
      },

      hideNoteById: async (noteId) => {
        const epoch = sessionEpoch;
        await getBundle().notesService.hideNote(noteId);
        if (epoch !== sessionEpoch) return;
        set({ draftNote: null });
        await refresh();
        scheduleBackgroundSync();
      },

      deleteNoteById: async (noteId) => {
        const epoch = sessionEpoch;
        await getBundle().notesService.deleteNote(noteId);
        if (epoch !== sessionEpoch) return;
        set((state) => ({
          draftNote: state.draftNote?.id === noteId ? null : state.draftNote,
        }));
        await refresh();
        scheduleBackgroundSync();
      },

      pinNoteById: async (noteId, isPinned) => {
        const epoch = sessionEpoch;
        await getBundle().notesService.pinNote(noteId, isPinned);
        if (epoch !== sessionEpoch) return;
        await refresh();
        scheduleBackgroundSync();
      },

      updateSettings: (patch) => {
        const { securityService } = getBundle();
        const nextSettings = securityService.updateSettings(
          get().settings,
          patch,
        );
        set({ settings: nextSettings });
        if (patch.syncEnabled) {
          void syncNotes({ showFeedback: true });
        }
      },

      setNotesPassword: (password) => {
        const saved = getBundle().securityService.setNotesPassword(password);
        if (saved) set({ hasOwnPassword: true });
      },

      validateUnlockPassword: (password) => {
        const { securityService } = getBundle();
        const isValid = securityService.validateUnlockPassword(
          password,
          get().settings.useVaultPassword,
        );
        if (isValid) {
          set({ isHiddenUnlocked: true });
          if (isInitialized) {
            void loadNotes();
          }
        }
        return isValid;
      },
    };
  });
