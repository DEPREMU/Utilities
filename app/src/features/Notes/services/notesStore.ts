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
  NotesAttachment,
  GetStatesZustand,
} from "@types";
import { create } from "zustand";
import { findNoteById } from "@screens/Notes/domain/noteContent";
import { getValueState } from "@common";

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
  closeNote: () => void;
  loadNotes: () => Promise<void>;
  saveDraft: (options?: { closeDraft?: boolean }) => Promise<void>;
  initialize: () => Promise<void>;
  bulkDelete: () => Promise<string[]>;
  createNote: (untitledTitle: string) => Promise<void>;
  loadFolders: () => Promise<void>;
  getAdapters: () => NotesPlatformAdapters;
  pinNoteById: (noteId: string, isPinned: boolean) => Promise<void>;
  hideNoteById: (noteId: string) => Promise<void>;
  createFolder: (name: string) => Promise<boolean>;
  bulkSetPinned: (isPinned: boolean) => Promise<void>;
  bulkSetHidden: (isHidden: boolean) => Promise<void>;
  resetSelection: () => void;
  updateSettings: (patch: Partial<NotesSettings>) => void;
  toggleSelection: (noteId: string) => void;
  setNotesPassword: (password: string) => void;
  setSelectedFolderId: (folderId: string) => void;
  validateUnlockPassword: (password: string) => boolean;
  attachToDraft: (
    attachment: SaveAttachmentInput,
  ) => Promise<NotesAttachment | undefined>;
};

export type NotesStoreState = NotesStoreData & NotesStoreActions;

/**
 * Extracts active selected note IDs from a note-ID selection map.
 */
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
  settings: { ...DEFAULT_NOTES_SETTINGS },
  isLoading: true,
  draftNote: null,
  hiddenNotes: [],
  selectedMap: {},
  hasOwnPassword: false,
  isHiddenUnlocked: false,
  selectedFolderId: ALL_FOLDER_ID,
});

/**
 * Creates a Zustand store for the Notes feature with injected service dependencies.
 */
export const createNotesStore = ({
  onError,
  createServices,
}: NotesStoreOptions) =>
  create<NotesStoreState>()((set, get) => {
    let bundle: NotesServicesBundle | null = null;
    let initPromise: Promise<void> | null = null;
    let sessionEpoch = 0;
    let isInitialized = false;
    let loadNotesRequestId = 0;
    let loadFoldersRequestId = 0;

    const getBundle = (): NotesServicesBundle => {
      if (!bundle) bundle = createServices();

      return bundle;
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
      return selectedIds;
    };

    return {
      ...createInitialData(),

      setDraftNote: (value) =>
        set({ draftNote: getValueState(value, () => get().draftNote) }),

      getAdapters: () => getBundle().adapters,

      initialize: async () => {
        if (isInitialized) {
          await refresh();
          return;
        }
        if (initPromise) {
          return initPromise;
        }

        const epoch = sessionEpoch;
        const { notesService, securityService } = getBundle();
        set({
          settings: securityService.getSettings(),
          isLoading: true,
          hasOwnPassword: securityService.hasOwnPassword(),
        });

        initPromise = (async () => {
          try {
            await notesService.initialize();
            if (epoch !== sessionEpoch) return;
            isInitialized = true;
            await refresh();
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

      cleanup: () => {
        initPromise = null;
        sessionEpoch += 1;
        isInitialized = false;
        loadNotesRequestId += 1;
        loadFoldersRequestId += 1;
        set(createInitialData());
      },

      refresh,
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

      createNote: async (untitledTitle) => {
        const epoch = sessionEpoch;
        const { selectedFolderId } = get();
        const draft = await getBundle().notesService.createDraftNote({
          selectedFolderId,
          untitledTitle,
        });
        if (epoch !== sessionEpoch) return;
        set({ draftNote: draft });
        await refresh();
      },

      openNote: (note) =>
        set({
          draftNote: {
            id: note.id,
            title: note.title,
            content: note.content,
            folderId: note.folderId,
          },
        }),

      closeNote: () => set({ draftNote: null }),

      saveDraft: async (options) => {
        const epoch = sessionEpoch;
        const { draftNote, notes, hiddenNotes } = get();
        if (!draftNote) return;

        const draftSource = findNoteById(notes, hiddenNotes, draftNote.id);
        await getBundle().notesService.saveDraftNote({
          draft: draftNote,
          existingAttachments: draftSource?.attachments || [],
        });

        if (epoch !== sessionEpoch) return;
        if (options?.closeDraft) set({ draftNote: null });
        await refresh();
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
        await refresh();
        return savedAttachment;
      },

      hideNoteById: async (noteId) => {
        const epoch = sessionEpoch;
        await getBundle().notesService.hideNote(noteId);
        if (epoch !== sessionEpoch) return;
        set({ draftNote: null });
        await refresh();
      },

      pinNoteById: async (noteId, isPinned) => {
        const epoch = sessionEpoch;
        await getBundle().notesService.pinNote(noteId, isPinned);
        if (epoch !== sessionEpoch) return;
        await refresh();
      },

      updateSettings: (patch) => {
        const { securityService } = getBundle();
        set((state) => ({
          settings: securityService.updateSettings(state.settings, patch),
        }));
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
