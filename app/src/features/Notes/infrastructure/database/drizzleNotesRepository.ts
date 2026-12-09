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
  NotesItem,
  NotesFolder,
  NotesAttachment,
  NotesSyncSource,
  NotesSyncAttachmentMeta,
} from "@types";
import {
  MoveNotesInput,
  UpdateNoteInput,
  CreateNoteInput,
  NotesQueryOptions,
  SaveAttachmentInput,
} from "@screens/Notes/domain/models";
import {
  eq,
  and,
  asc,
  SQL,
  lte,
  sql,
  desc,
  isNull,
  inArray,
} from "drizzle-orm";
import { getRandomUUID } from "@utils";
import { normalizeNoteTitle } from "@screens/Notes/domain/security";
import { prioritizeSearchMatches } from "@screens/Notes/domain/noteDocument";

const getTimestamp = (): string => new Date().toISOString();

const toIsoTimeMs = (value: string | null | undefined): number => {
  if (!value) return 0;
  const ms = Date.parse(value);
  return Number.isNaN(ms) ? 0 : ms;
};

const isExplicitLocalOnly = (row: {
  syncSource: NotesSyncSource;
  syncPending: boolean;
}): boolean => row.syncSource === "local" && !row.syncPending;

export const createDrizzleNotesRepository = (
  attachmentStorage: NotesAttachmentStorage,
): NotesRepository => {
  const queryNotes = async (
    includeHidden: boolean,
    folderId?: string | null,
  ): Promise<NotesItem[]> => {
    const db = await getNotesDb();
    const clauses: SQL[] = [isNull(notes.deletedAt)];

    if (!includeHidden) clauses.push(eq(notes.isHidden, false));
    if (typeof folderId === "string")
      clauses.push(eq(notes.folderId, folderId));

    const noteRows = await db
      .select()
      .from(notes)
      .where(and(...clauses))
      .orderBy(desc(notes.isPinned), desc(notes.updatedAt));

    if (noteRows.length === 0) return [];

    const attachmentRows = await db
      .select()
      .from(noteAttachments)
      .where(
        and(
          isNull(noteAttachments.deletedAt),
          inArray(
            noteAttachments.noteId,
            noteRows.map((item) => item.id),
          ),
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
      .set({
        ...values,
        updatedAt: getTimestamp(),
        syncPending: sql`case when ${notes.syncSource} = 'local' and ${notes.syncPending} = 0 then 0 else 1 end`,
      })
      .where(inArray(notes.id, noteIds));
  };

  return {
    initialize: () => initializeNotesDb(() => attachmentStorage.initialize()),

    getFolders: async (): Promise<NotesFolder[]> => {
      const db = await getNotesDb();
      const rows: FolderRow[] = await db
        .select()
        .from(folders)
        .where(isNull(folders.deletedAt))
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

      await db.insert(folders).values({
        ...folder,
        deletedAt: null,
        syncSource: "local",
        syncPending: true,
      });
      return folder;
    },

    getNotes: async (options?: NotesQueryOptions): Promise<NotesItem[]> =>
      queryNotes(!!options?.includeHidden, options?.folderId),

    createNote: async (input?: CreateNoteInput): Promise<NotesItem> => {
      const db = await getNotesDb();
      const now = getTimestamp();
      const syncSource: NotesSyncSource = input?.syncSource ?? "local";
      const syncPending = input?.syncPending ?? true;

      const note: NotesItem = {
        id: getRandomUUID(),
        title: normalizeNoteTitle(input?.title),
        content: input?.content || "",
        folderId: input?.folderId || null,
        isPinned: !!input?.isPinned,
        isHidden: !!input?.isHidden,
        syncSource,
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
        deletedAt: null,
        syncSource: note.syncSource,
        syncPending,
        richTextRuns: note.richTextRuns,
      });

      return note;
    },

    updateNote: async (input: UpdateNoteInput): Promise<void> => {
      const db = await getNotesDb();
      const [existing] = await db
        .select({
          syncSource: notes.syncSource,
          syncPending: notes.syncPending,
        })
        .from(notes)
        .where(eq(notes.id, input.id))
        .limit(1);

      const keepLocal = existing ? isExplicitLocalOnly(existing) : false;
      const nextSyncSource = input.syncSource ?? existing?.syncSource;
      const nextSyncPending =
        typeof input.syncSource === "string"
          ? input.syncSource === "server"
          : !keepLocal;

      const updates: Partial<typeof notes.$inferInsert> = {
        updatedAt: getTimestamp(),
        syncPending: nextSyncPending,
      };

      if (nextSyncSource) {
        updates.syncSource = nextSyncSource;
      }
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
      const now = getTimestamp();

      const attachmentsToDelete = await db
        .select({
          id: noteAttachments.id,
          uri: noteAttachments.uri,
        })
        .from(noteAttachments)
        .where(inArray(noteAttachments.noteId, noteIds));

      await attachmentStorage.removeMany(attachmentsToDelete);
      await db
        .update(noteAttachments)
        .set({ deletedAt: now })
        .where(inArray(noteAttachments.noteId, noteIds));

      await db
        .update(notes)
        .set({
          deletedAt: now,
          updatedAt: now,
          syncPending: sql`case when ${notes.syncSource} = 'server' then 1 else 0 end`,
        })
        .where(inArray(notes.id, noteIds));
    },

    moveNotes: ({ noteIds, folderId }: MoveNotesInput): Promise<void> =>
      batchUpdateNotes(noteIds, { folderId }),

    setPinned: (noteIds: string[], isPinned: boolean): Promise<void> =>
      batchUpdateNotes(noteIds, { isPinned }),

    setHidden: (noteIds: string[], isHidden: boolean): Promise<void> =>
      batchUpdateNotes(noteIds, { isHidden }),

    setSyncSource: async (
      noteIds: string[],
      syncSource: NotesSyncSource,
    ): Promise<void> => {
      if (noteIds.length === 0) return;
      const db = await getNotesDb();
      const now = getTimestamp();
      const isServer = syncSource === "server";

      await db
        .update(notes)
        .set({
          syncSource,
          syncPending: isServer,
          updatedAt: now,
        })
        .where(inArray(notes.id, noteIds));

      if (isServer) {
        const noteRows = await db
          .select({ folderId: notes.folderId })
          .from(notes)
          .where(inArray(notes.id, noteIds));
        const folderIds = Array.from(
          new Set(
            noteRows
              .map((row) => row.folderId)
              .filter((id): id is string => Boolean(id)),
          ),
        );
        if (folderIds.length > 0) {
          await db
            .update(folders)
            .set({ syncPending: true, updatedAt: now })
            .where(inArray(folders.id, folderIds));
        }
      }
    },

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
          deletedAt: null,
          durationMs: attachment.durationMs ?? null,
        });
        await db
          .update(notes)
          .set({
            updatedAt: now,
            syncPending: sql`case when ${notes.syncSource} = 'local' and ${notes.syncPending} = 0 then 0 else 1 end`,
          })
          .where(eq(notes.id, noteId));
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

      const now = getTimestamp();
      await attachmentStorage.removeMany([{ id: row.id, uri: row.uri }]);
      await db
        .update(noteAttachments)
        .set({ deletedAt: now })
        .where(eq(noteAttachments.id, attachmentId));
      await db
        .update(notes)
        .set({
          updatedAt: now,
          syncPending: sql`case when ${notes.syncSource} = 'local' and ${notes.syncPending} = 0 then 0 else 1 end`,
        })
        .where(eq(notes.id, row.noteId));
    },

    searchNotes: async (
      query: string,
      folderId?: string | null,
    ): Promise<NotesItem[]> => {
      const visibleNotes = await queryNotes(false, folderId);
      return prioritizeSearchMatches(visibleNotes, query);
    },

    getPendingSyncPayload: async () => {
      const db = await getNotesDb();

      const [pendingFolders, pendingNotes] = await Promise.all([
        db.select().from(folders).where(eq(folders.syncPending, true)),
        db.select().from(notes).where(eq(notes.syncPending, true)),
      ]);

      const noteIds = pendingNotes.map((item) => item.id);
      const attachmentRows =
        noteIds.length > 0
          ? await db
              .select()
              .from(noteAttachments)
              .where(inArray(noteAttachments.noteId, noteIds))
          : [];

      const attachmentsByNote = attachmentRows.reduce<
        Record<string, NotesSyncAttachmentMeta[]>
      >((acc, row) => {
        if (!acc[row.noteId]) acc[row.noteId] = [];
        acc[row.noteId].push({
          id: row.id,
          noteId: row.noteId,
          type: row.type,
          name: row.name,
          mimeType: row.mimeType,
          size: row.size,
          durationMs: row.durationMs,
          createdAt: row.createdAt,
          deletedAt: row.deletedAt,
        });
        return acc;
      }, {});

      return {
        folders: pendingFolders.map((folder) => ({
          id: folder.id,
          name: folder.name,
          createdAt: folder.createdAt,
          updatedAt: folder.updatedAt,
          deletedAt: folder.deletedAt,
        })),
        notes: pendingNotes.map((note) => ({
          id: note.id,
          title: note.title,
          content: note.content,
          folderId: note.folderId,
          isPinned: note.isPinned,
          isHidden: note.isHidden,
          createdAt: note.createdAt,
          updatedAt: note.updatedAt,
          deletedAt: note.deletedAt,
          attachments: attachmentsByNote[note.id] || [],
        })),
      };
    },

    markSyncCompleted: async (syncedFolders, syncedNotes) => {
      const db = await getNotesDb();
      for (const folder of syncedFolders) {
        await db
          .update(folders)
          .set({ syncPending: false, syncSource: "server" })
          .where(
            and(
              eq(folders.id, folder.id),
              lte(folders.updatedAt, folder.updatedAt),
            ),
          );
      }
      for (const note of syncedNotes) {
        await db
          .update(notes)
          .set({ syncPending: false, syncSource: "server" })
          .where(
            and(eq(notes.id, note.id), lte(notes.updatedAt, note.updatedAt)),
          );
      }
    },

    getAttachmentForSyncUpload: async (attachmentId: string) => {
      const db = await getNotesDb();
      const [row] = await db
        .select()
        .from(noteAttachments)
        .where(
          and(
            eq(noteAttachments.id, attachmentId),
            isNull(noteAttachments.deletedAt),
          ),
        )
        .limit(1);

      if (!row || !row.uri) return null;

      const displayUri = await attachmentStorage.resolveDisplayUri(row.uri);
      return {
        id: row.id,
        noteId: row.noteId,
        type: row.type,
        name: row.name,
        uri: displayUri,
        mimeType: row.mimeType,
        size: row.size,
        createdAt: row.createdAt,
        ...(typeof row.durationMs === "number"
          ? { durationMs: row.durationMs }
          : {}),
      };
    },

    removeServerSyncedNotes: async () => {
      const db = await getNotesDb();
      const serverNotes = await db
        .select({ id: notes.id })
        .from(notes)
        .where(eq(notes.syncSource, "server"));

      const serverNoteIds = serverNotes.map((row) => row.id);
      if (serverNoteIds.length > 0) {
        const attachmentRows = await db
          .select({ id: noteAttachments.id, uri: noteAttachments.uri })
          .from(noteAttachments)
          .where(inArray(noteAttachments.noteId, serverNoteIds));

        if (attachmentRows.length > 0) {
          await attachmentStorage.removeMany(attachmentRows);
        }

        await db.delete(notes).where(inArray(notes.id, serverNoteIds));
      }

      const remainingNotes = await db
        .select({ folderId: notes.folderId })
        .from(notes)
        .where(isNull(notes.deletedAt));

      const referencedFolderIds = new Set(
        remainingNotes
          .map((row) => row.folderId)
          .filter((id): id is string => Boolean(id)),
      );

      const serverFolders = await db
        .select({ id: folders.id })
        .from(folders)
        .where(eq(folders.syncSource, "server"));

      const foldersToDelete: string[] = [];
      const foldersToKeepLocal: string[] = [];

      serverFolders.forEach((folder) => {
        if (referencedFolderIds.has(folder.id)) {
          foldersToKeepLocal.push(folder.id);
        } else {
          foldersToDelete.push(folder.id);
        }
      });

      if (foldersToKeepLocal.length > 0) {
        await db
          .update(folders)
          .set({ syncSource: "local", syncPending: false })
          .where(inArray(folders.id, foldersToKeepLocal));
      }

      if (foldersToDelete.length > 0) {
        await db.delete(folders).where(inArray(folders.id, foldersToDelete));
      }
    },

    applyServerSyncData: async ({
      folders: serverFolders,
      notes: serverNotes,
      downloadAttachment,
    }) => {
      const db = await getNotesDb();

      for (const folder of serverFolders) {
        const [existing] = await db
          .select()
          .from(folders)
          .where(eq(folders.id, folder.id))
          .limit(1);

        if (!existing) {
          await db.insert(folders).values({
            id: folder.id,
            name: folder.name,
            createdAt: folder.createdAt,
            updatedAt: folder.updatedAt,
            deletedAt: folder.deletedAt ?? null,
            syncSource: "server",
            syncPending: false,
          });
        } else if (
          !isExplicitLocalOnly(existing) &&
          toIsoTimeMs(folder.updatedAt) >= toIsoTimeMs(existing.updatedAt)
        ) {
          await db
            .update(folders)
            .set({
              name: folder.name,
              updatedAt: folder.updatedAt,
              deletedAt: folder.deletedAt ?? null,
              syncSource: "server",
              syncPending: false,
            })
            .where(eq(folders.id, folder.id));
        }
      }

      for (const note of serverNotes) {
        const [existing] = await db
          .select()
          .from(notes)
          .where(eq(notes.id, note.id))
          .limit(1);

        if (existing && isExplicitLocalOnly(existing)) {
          continue;
        }

        const isIncomingNewer =
          !existing ||
          toIsoTimeMs(note.updatedAt) >= toIsoTimeMs(existing.updatedAt);

        if (!isIncomingNewer) continue;

        let validFolderId: string | null = note.folderId;
        if (validFolderId) {
          const [folderRow] = await db
            .select({ id: folders.id })
            .from(folders)
            .where(eq(folders.id, validFolderId))
            .limit(1);
          if (!folderRow) validFolderId = null;
        }

        if (!existing) {
          await db.insert(notes).values({
            id: note.id,
            title: note.title,
            content: note.content,
            folderId: validFolderId,
            isPinned: note.isPinned,
            isHidden: note.isHidden,
            createdAt: note.createdAt,
            updatedAt: note.updatedAt,
            deletedAt: note.deletedAt ?? null,
            syncSource: "server",
            syncPending: false,
            richTextRuns: [],
          });
        } else {
          await db
            .update(notes)
            .set({
              title: note.title,
              content: note.content,
              folderId: validFolderId,
              isPinned: note.isPinned,
              isHidden: note.isHidden,
              updatedAt: note.updatedAt,
              deletedAt: note.deletedAt ?? null,
              syncSource: "server",
              syncPending: false,
            })
            .where(eq(notes.id, note.id));
        }

        const existingAttachments = await db
          .select()
          .from(noteAttachments)
          .where(eq(noteAttachments.noteId, note.id));

        if (note.deletedAt) {
          if (existingAttachments.length > 0) {
            await attachmentStorage.removeMany(
              existingAttachments.map((item) => ({
                id: item.id,
                uri: item.uri,
              })),
            );
            await db
              .update(noteAttachments)
              .set({ deletedAt: note.deletedAt })
              .where(eq(noteAttachments.noteId, note.id));
          }
          continue;
        }

        const incomingActiveIds = new Set(
          note.attachments.filter((att) => !att.deletedAt).map((att) => att.id),
        );

        const removedLocal = existingAttachments.filter(
          (item) => !item.deletedAt && !incomingActiveIds.has(item.id),
        );
        if (removedLocal.length > 0) {
          await attachmentStorage.removeMany(
            removedLocal.map((item) => ({ id: item.id, uri: item.uri })),
          );
          await db
            .update(noteAttachments)
            .set({ deletedAt: getTimestamp() })
            .where(
              inArray(
                noteAttachments.id,
                removedLocal.map((item) => item.id),
              ),
            );
        }

        const existingById = new Map(
          existingAttachments.map((item) => [item.id, item]),
        );

        for (const att of note.attachments) {
          if (att.deletedAt) continue;

          const existingAtt = existingById.get(att.id);
          if (existingAtt && !existingAtt.deletedAt && existingAtt.uri) {
            continue;
          }

          const downloaded = await downloadAttachment(att);
          if (!downloaded) continue;

          try {
            const { storedUri } = await attachmentStorage.save(
              note.id,
              att.id,
              att.name,
              downloaded.uri,
            );

            if (!existingAtt) {
              await db.insert(noteAttachments).values({
                id: att.id,
                noteId: note.id,
                type: att.type,
                name: att.name,
                uri: storedUri,
                mimeType: att.mimeType,
                size: att.size,
                durationMs: att.durationMs ?? null,
                createdAt: att.createdAt,
                deletedAt: null,
              });
            } else {
              await db
                .update(noteAttachments)
                .set({
                  uri: storedUri,
                  type: att.type,
                  name: att.name,
                  mimeType: att.mimeType,
                  size: att.size,
                  durationMs: att.durationMs ?? null,
                  deletedAt: null,
                })
                .where(eq(noteAttachments.id, att.id));
            }
          } finally {
            downloaded.cleanup();
          }
        }
      }
    },
  };
};
