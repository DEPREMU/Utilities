import type { NotesItem } from "@types";
import { buildNotePreviewText } from "@screens/Notes/domain/noteContent";
import type { NotesItemWithPreview } from "@screens/Notes/domain/models";

/**
 * Projects raw NotesItem records into UI-ready card items with preview snippets and formatted timestamps.
 */
export const formatNotesWithPreview = (
  items: readonly NotesItem[],
  emptyFallback: string,
  formatDate: (date: Date) => string,
): NotesItemWithPreview[] =>
  items.map((item) => ({
    ...item,
    preview: buildNotePreviewText(item.content, emptyFallback),
    formattedUpdatedAt: formatDate(new Date(item.updatedAt)),
  }));
