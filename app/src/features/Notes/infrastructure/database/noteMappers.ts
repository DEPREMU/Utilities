import {
  NoteRow,
  FolderRow,
  AttachmentRow,
} from "@screens/Notes/services/schemas";
import { NotesAttachment, NotesFolder, NotesItem } from "@types";

/**
 * Maps a SQLite folder row into the domain NotesFolder shape.
 */
export const convertFolderRow = (row: FolderRow): NotesFolder => ({
  id: row.id,
  name: row.name,
  createdAt: row.createdAt,
  updatedAt: row.updatedAt,
});

/**
 * Maps a SQLite attachment row into the domain NotesAttachment shape.
 */
const convertAttachmentRow = (row: AttachmentRow): NotesAttachment => ({
  id: row.id,
  uri: row.uri,
  type: row.type,
  name: row.name,
  size: row.size,
  noteId: row.noteId,
  mimeType: row.mimeType,
  createdAt: row.createdAt,
  ...(typeof row.durationMs === "number" ? { durationMs: row.durationMs } : {}),
});

/**
 * Groups attachment domain objects by their owning note ID.
 */
export const mapAttachmentsByNoteId = (
  rows: readonly AttachmentRow[],
): Record<string, NotesAttachment[]> =>
  rows.reduce<Record<string, NotesAttachment[]>>((acc, row) => {
    if (!acc[row.noteId]) acc[row.noteId] = [];
    acc[row.noteId].push(convertAttachmentRow(row));
    return acc;
  }, {});

/**
 * Maps a SQLite note row and grouped attachments into a NotesItem entity.
 */
export const convertNoteRow = (
  row: NoteRow,
  attachmentsByNoteId: Readonly<Record<string, NotesAttachment[]>>,
): NotesItem => ({
  id: row.id,
  title: row.title,
  content: row.content,
  folderId: row.folderId,
  isPinned: row.isPinned,
  isHidden: row.isHidden,
  syncSource: row.syncSource || "local",
  createdAt: row.createdAt,
  updatedAt: row.updatedAt,
  attachments: attachmentsByNoteId[row.id] || [],
  richTextRuns: Array.isArray(row.richTextRuns) ? row.richTextRuns : [],
});
