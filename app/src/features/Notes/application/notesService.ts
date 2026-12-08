import {
  NotesDraft,
  ALL_FOLDER_ID,
  SaveAttachmentInput,
} from "@screens/Notes/domain/models";
import { NotesRepository } from "@screens/Notes/domain/contracts";
import { validateFolderName } from "@screens/Notes/domain/security";
import { findRemovedAttachmentIds } from "@screens/Notes/domain/noteContent";
import { NotesAttachment, NotesFolder, NotesItem } from "@types";

export interface NotesService {
  initialize(): Promise<void>;
  getFolders(): Promise<NotesFolder[]>;
  createFolder(name: string): Promise<NotesFolder | null>;
  loadWorkspaceNotes(params: {
    query: string;
    folderId: string;
    isHiddenUnlocked: boolean;
  }): Promise<{ notes: NotesItem[]; hiddenNotes: NotesItem[] }>;
  createDraftNote(params: {
    selectedFolderId: string;
    untitledTitle: string;
  }): Promise<NotesDraft>;
  saveDraftNote(params: {
    draft: NotesDraft;
    existingAttachments: readonly NotesAttachment[];
  }): Promise<void>;
  attachFileToDraft(
    noteId: string,
    attachment: SaveAttachmentInput,
  ): Promise<NotesAttachment>;
  pinNote(noteId: string, isPinned: boolean): Promise<void>;
  hideNote(noteId: string): Promise<void>;
  bulkDelete(noteIds: string[]): Promise<void>;
  bulkSetPinned(noteIds: string[], isPinned: boolean): Promise<void>;
  bulkSetHidden(noteIds: string[], isHidden: boolean): Promise<void>;
  bulkMove(noteIds: string[], folderId: string | null): Promise<void>;
}

const resolveQueryFolderId = (folderId: string): string | undefined =>
  folderId === ALL_FOLDER_ID ? undefined : folderId;

/**
 * Coordinates note and folder application workflows over an abstract NotesRepository.
 */
export const createNotesService = (
  repository: NotesRepository,
): NotesService => ({
  initialize: () => repository.initialize(),

  getFolders: () => repository.getFolders(),

  createFolder: async (name: string) => {
    const validName = validateFolderName(name);
    if (!validName) return null;
    return repository.createFolder(validName);
  },

  loadWorkspaceNotes: async ({ query, folderId, isHiddenUnlocked }) => {
    const queryFolderId = resolveQueryFolderId(folderId);
    const hasSearchQuery = query.trim().length > 0;

    const visiblePromise = hasSearchQuery
      ? repository.searchNotes(query, queryFolderId)
      : repository.getNotes({ folderId: queryFolderId });

    if (!isHiddenUnlocked) {
      return {
        notes: await visiblePromise,
        hiddenNotes: [],
      };
    }

    const [visibleNotes, allWithHidden] = await Promise.all([
      visiblePromise,
      repository.getNotes({ includeHidden: true }),
    ]);

    return {
      notes: visibleNotes,
      hiddenNotes: allWithHidden.filter((item) => item.isHidden),
    };
  },

  createDraftNote: async ({ selectedFolderId, untitledTitle }) => {
    const created = await repository.createNote({
      folderId: selectedFolderId === ALL_FOLDER_ID ? null : selectedFolderId,
      title: untitledTitle,
    });

    return {
      id: created.id,
      title: created.title,
      content: created.content,
      folderId: created.folderId,
    };
  },

  saveDraftNote: async ({ draft, existingAttachments }) => {
    const removedAttachmentIds = findRemovedAttachmentIds(
      draft.content,
      existingAttachments,
    );

    if (removedAttachmentIds.length > 0) {
      await Promise.all(
        removedAttachmentIds.map((attachmentId) =>
          repository.removeAttachment(attachmentId),
        ),
      );
    }

    await repository.updateNote({
      id: draft.id,
      title: draft.title,
      content: draft.content,
      folderId: draft.folderId,
    });
  },

  attachFileToDraft: (noteId, attachment) =>
    repository.saveAttachment(noteId, attachment),

  pinNote: (noteId, isPinned) =>
    repository.updateNote({
      id: noteId,
      isPinned,
    }),

  hideNote: (noteId) =>
    repository.updateNote({
      id: noteId,
      isHidden: true,
    }),

  bulkDelete: async (noteIds) => {
    if (noteIds.length === 0) return;
    await repository.deleteNotes(noteIds);
  },

  bulkSetPinned: async (noteIds, isPinned) => {
    if (noteIds.length === 0) return;
    await repository.setPinned(noteIds, isPinned);
  },

  bulkSetHidden: async (noteIds, isHidden) => {
    if (noteIds.length === 0) return;
    await repository.setHidden(noteIds, isHidden);
  },

  bulkMove: async (noteIds, folderId) => {
    if (noteIds.length === 0) return;
    await repository.moveNotes({ noteIds, folderId });
  },
});
