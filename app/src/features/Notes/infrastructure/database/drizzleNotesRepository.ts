import {
  NotesRepository,
  NotesAttachmentStorage,
} from "@screens/Notes/domain/contracts";
import {
  getNotesDb,
  initializeNotesDb,
} from "@screens/Notes/infrastructure/database/sqliteNotesDatabase";
import {
  convertNoteRow,
  convertFolderRow,
  mapAttachmentsByNoteId,
} from "@screens/Notes/infrastructure/database/noteMappers";
import {
  notes,
  folders,
  FolderRow,
  noteAttachments,
} from "@screens/Notes/services/schemas";
import {
  MoveNotesInput,
  UpdateNoteInput,
  CreateNoteInput,
  NotesQueryOptions,
  SaveAttachmentInput,
} from "@screens/Notes/domain/models";
import { getRandomUUID } from "@utils";
import { normalizeNoteTitle } from "@screens/Notes/domain/security";
import { prioritizeSearchMatches } from "@screens/Notes/domain/noteContent";
import { and, asc, desc, eq, inArray, sql, SQL } from "drizzle-orm";
import { NotesAttachment, NotesFolder, NotesItem } from "@types";

const getTimestamp = (): string => new Date().toISOString();

/**
 * Creates a Drizzle/SQLite NotesRepository parameterized by a platform attachment storage adapter.
 */
export const createDrizzleNotesRepository = (
  attachmentStorage: NotesAttachmentStorage,
): NotesRepository => {
  const queryNotes = async (
    includeHidden: boolean,
    folderId?: string | null,
  ): Promise<NotesItem[]> => {
    const db = await getNotesDb();
    const clauses: SQL[] = [];

    if (!includeHidden) clauses.push(eq(notes.isHidden, false));
    if (typeof folderId === "string")
      clauses.push(eq(notes.folderId, folderId));

    const noteRows = await db
      .select()
      .from(notes)
      .where(clauses.length ? and(...clauses) : undefined)
      .orderBy(desc(notes.isPinned), desc(notes.updatedAt));

    if (noteRows.length === 0) return [];

    const attachmentRows = await db
      .select()
      .from(noteAttachments)
      .where(
        inArray(
          noteAttachments.noteId,
          noteRows.map((item) => item.id),
        ),
      )
      .orderBy(asc(noteAttachments.createdAt));

    const resolvedRows = await Promise.all(
      attachmentRows.map(async (row) => ({
        ...row,
        uri: await attachmentStorage.resolveDisplayUri(row.uri),
      })),
    );

    const attachmentsByNoteId = mapAttachmentsByNoteId(resolvedRows);
    return noteRows.map((row) => convertNoteRow(row, attachmentsByNoteId));
  };

  const batchUpdateNotes = async (
    noteIds: string[],
    values: Partial<typeof notes.$inferInsert>,
  ): Promise<void> => {
    if (noteIds.length === 0) return;
    const db = await getNotesDb();
    await db
      .update(notes)
      .set({ ...values, updatedAt: getTimestamp() })
      .where(inArray(notes.id, noteIds));
  };

  return {
    initialize: () => initializeNotesDb(() => attachmentStorage.initialize()),

    getFolders: async (): Promise<NotesFolder[]> => {
      const db = await getNotesDb();
      const rows: FolderRow[] = await db
        .select()
        .from(folders)
        .orderBy(sql`${folders.name} COLLATE NOCASE ASC`);

      return rows.map(convertFolderRow);
    },

    createFolder: async (name: string): Promise<NotesFolder> => {
      const db = await getNotesDb();
      const now = getTimestamp();
      const folder: NotesFolder = {
        id: getRandomUUID(),
        name: name.trim(),
        createdAt: now,
        updatedAt: now,
      };

      await db.insert(folders).values(folder);
      return folder;
    },

    getNotes: async (options?: NotesQueryOptions): Promise<NotesItem[]> =>
      queryNotes(!!options?.includeHidden, options?.folderId),

    createNote: async (input?: CreateNoteInput): Promise<NotesItem> => {
      const db = await getNotesDb();
      const now = getTimestamp();
      const note: NotesItem = {
        id: getRandomUUID(),
        title: normalizeNoteTitle(input?.title),
        content: input?.content || "",
        folderId: input?.folderId || null,
        isPinned: !!input?.isPinned,
        isHidden: !!input?.isHidden,
        createdAt: now,
        updatedAt: now,
        richTextRuns: input?.richTextRuns || [],
        attachments: [],
      };

      await db.insert(notes).values({
        id: note.id,
        title: note.title,
        content: note.content,
        folderId: note.folderId,
        isPinned: note.isPinned,
        isHidden: note.isHidden,
        createdAt: note.createdAt,
        updatedAt: note.updatedAt,
        richTextRuns: note.richTextRuns,
      });

      return note;
    },

    updateNote: async (input: UpdateNoteInput): Promise<void> => {
      const db = await getNotesDb();
      const updates: Partial<typeof notes.$inferInsert> = {
        updatedAt: getTimestamp(),
      };

      if (typeof input.title === "string") {
        updates.title = normalizeNoteTitle(input.title);
      }
      if (typeof input.content === "string") {
        updates.content = input.content;
      }
      if (typeof input.folderId !== "undefined") {
        updates.folderId = input.folderId;
      }
      if (typeof input.isPinned === "boolean") {
        updates.isPinned = input.isPinned;
      }
      if (typeof input.isHidden === "boolean") {
        updates.isHidden = input.isHidden;
      }
      if (Array.isArray(input.richTextRuns)) {
        updates.richTextRuns = input.richTextRuns;
      }

      await db.update(notes).set(updates).where(eq(notes.id, input.id));
    },

    deleteNotes: async (noteIds: string[]): Promise<void> => {
      if (noteIds.length === 0) return;
      const db = await getNotesDb();

      const attachmentsToDelete = await db
        .select({
          id: noteAttachments.id,
          uri: noteAttachments.uri,
        })
        .from(noteAttachments)
        .where(inArray(noteAttachments.noteId, noteIds));

      await attachmentStorage.removeMany(attachmentsToDelete);
      await db.delete(notes).where(inArray(notes.id, noteIds));
    },

    moveNotes: ({ noteIds, folderId }: MoveNotesInput): Promise<void> =>
      batchUpdateNotes(noteIds, { folderId }),

    setPinned: (noteIds: string[], isPinned: boolean): Promise<void> =>
      batchUpdateNotes(noteIds, { isPinned }),

    setHidden: (noteIds: string[], isHidden: boolean): Promise<void> =>
      batchUpdateNotes(noteIds, { isHidden }),

    saveAttachment: async (
      noteId: string,
      params: SaveAttachmentInput,
    ): Promise<NotesAttachment> => {
      const db = await getNotesDb();
      const id = getRandomUUID();
      const now = getTimestamp();

      const { storedUri, displayUri } = await attachmentStorage.save(
        noteId,
        id,
        params.name,
        params.uri,
      );

      const attachment: NotesAttachment = {
        id,
        noteId,
        uri: displayUri,
        type: params.type,
        name: params.name,
        size: params.size,
        mimeType: params.mimeType,
        createdAt: now,
        ...(typeof params.durationMs === "number"
          ? { durationMs: params.durationMs }
          : {}),
      };

      try {
        await db.insert(noteAttachments).values({
          id: attachment.id,
          uri: storedUri,
          type: attachment.type,
          name: attachment.name,
          size: attachment.size,
          noteId: attachment.noteId,
          mimeType: attachment.mimeType,
          createdAt: attachment.createdAt,
          durationMs: attachment.durationMs ?? null,
        });
      } catch (error) {
        await attachmentStorage
          .removeMany([{ id, uri: storedUri }])
          .catch(() => undefined);
        throw error;
      }

      return attachment;
    },

    removeAttachment: async (attachmentId: string): Promise<void> => {
      const db = await getNotesDb();
      const [row] = await db
        .select()
        .from(noteAttachments)
        .where(eq(noteAttachments.id, attachmentId))
        .limit(1);

      if (!row) return;

      await attachmentStorage.removeMany([{ id: row.id, uri: row.uri }]);
      await db
        .delete(noteAttachments)
        .where(eq(noteAttachments.id, attachmentId));
    },

    searchNotes: async (
      query: string,
      folderId?: string | null,
    ): Promise<NotesItem[]> => {
      const visibleNotes = await queryNotes(false, folderId);
      return prioritizeSearchMatches(visibleNotes, query);
    },
  };
};
