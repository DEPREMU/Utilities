import type { NotesItem } from "@types";
import { buildNotePreviewText } from "@screens/Notes/domain/noteDocument";
import type { NotesItemWithPreview } from "@screens/Notes/domain/models";

export const formatNotesWithPreview = (
  items: readonly NotesItem[],
  emptyFallback: string,
  formatDate: (date: Date) => string,
): NotesItemWithPreview[] =>
  items.map((item) => ({
    ...item,
    preview: buildNotePreviewText(
      item.content,
      emptyFallback,
      item.attachments,
    ),
    formattedUpdatedAt: formatDate(new Date(item.updatedAt)),
  }));
