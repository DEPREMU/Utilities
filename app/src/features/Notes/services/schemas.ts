import { sqliteTable, integer, text, index } from "drizzle-orm/sqlite-core";
import { desc } from "drizzle-orm";
import { RichTextRun, NotesAttachment, NotesSyncSource } from "@types";

export const folders = sqliteTable("folders", {
  id: text("id").primaryKey().notNull(),
  name: text("name").notNull(),
  createdAt: text("createdAt").notNull(),
  updatedAt: text("updatedAt").notNull(),
  deletedAt: text("deletedAt"),
  syncSource: text("syncSource")
    .$type<NotesSyncSource>()
    .notNull()
    .default("local"),
  syncPending: integer("syncPending", { mode: "boolean" })
    .notNull()
    .default(true),
});

export const notes = sqliteTable(
  "notes",
  {
    id: text("id").primaryKey().notNull(),
    title: text("title").notNull(),
    content: text("content").notNull(),
    folderId: text("folderId").references(() => folders.id, {
      onDelete: "set null",
    }),
    isPinned: integer("isPinned", { mode: "boolean" }).notNull().default(false),
    isHidden: integer("isHidden", { mode: "boolean" }).notNull().default(false),
    createdAt: text("createdAt").notNull(),
    updatedAt: text("updatedAt").notNull(),
    deletedAt: text("deletedAt"),
    syncSource: text("syncSource")
      .$type<NotesSyncSource>()
      .notNull()
      .default("local"),
    syncPending: integer("syncPending", { mode: "boolean" })
      .notNull()
      .default(true),
    richTextRuns: text("richTextRuns", { mode: "json" })
      .$type<RichTextRun[]>()
      .notNull()
      .default([]),
  },
  (table) => [
    index("idx_notes_updatedAt").on(desc(table.updatedAt)),
    index("idx_notes_folderId").on(table.folderId),
    index("idx_notes_hidden").on(table.isHidden),
  ],
);

export const noteAttachments = sqliteTable(
  "note_attachments",
  {
    id: text("id").primaryKey().notNull(),
    noteId: text("noteId")
      .notNull()
      .references(() => notes.id, { onDelete: "cascade" }),
    type: text("type").$type<NotesAttachment["type"]>().notNull(),
    name: text("name").notNull(),
    uri: text("uri").notNull(),
    mimeType: text("mimeType"),
    size: integer("size"),
    durationMs: integer("durationMs"),
    createdAt: text("createdAt").notNull(),
    deletedAt: text("deletedAt"),
  },
  (table) => [index("idx_note_attachments_noteId").on(table.noteId)],
);

export type FolderRow = typeof folders.$inferSelect;
export type NoteRow = typeof notes.$inferSelect;
export type AttachmentRow = typeof noteAttachments.$inferSelect;
