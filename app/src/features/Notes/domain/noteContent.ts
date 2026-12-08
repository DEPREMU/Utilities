import {
  SelectionRange,
  NotesPreviewBlock,
} from "@screens/Notes/domain/models";
import { NotesAttachment, NotesItem } from "@types";

const ATTACHMENT_ID_PATTERN = /\{\{ATTACH:([a-zA-Z0-9-]+)\}\}/g;
const COMPLETE_ATTACHMENT_PATTERN = /\{\{ATTACH[^}]*\}\}/g;
const INCOMPLETE_ATTACHMENT_PATTERN = /\{\{ATTACH:[^\n]*/g;
const DEFAULT_PREVIEW_MAX_LENGTH = 90;

/**
 * Removes completed inline attachment markers from note text.
 */
export const stripAttachmentMarkers = (value: string): string =>
  value.replace(COMPLETE_ATTACHMENT_PATTERN, "");

/**
 * Counts editable text characters excluding completed and in-progress attachment markers.
 */
export const countEditableCharacters = (value: string): number =>
  stripAttachmentMarkers(value).replace(INCOMPLETE_ATTACHMENT_PATTERN, "")
    .length;

/**
 * Builds a single-line preview snippet for note cards.
 */
export const buildNotePreviewText = (
  content: string,
  emptyFallback: string,
  maxLength: number = DEFAULT_PREVIEW_MAX_LENGTH,
): string => {
  const collapsed = stripAttachmentMarkers(content).replace(/\s+/g, " ").trim();
  if (!collapsed) return emptyFallback;
  if (collapsed.length <= maxLength) return collapsed;
  return `${collapsed.slice(0, maxLength)}...`;
};

/**
 * Extracts referenced attachment IDs from note content.
 */
const extractAttachmentIds = (content: string): Set<string> => {
  const matches = content.matchAll(ATTACHMENT_ID_PATTERN);
  return new Set(Array.from(matches, (match) => match[1]));
};

/**
 * Computes attachment IDs present on a persisted note that are no longer referenced in draft content.
 */
export const findRemovedAttachmentIds = (
  draftContent: string,
  existingAttachments: readonly NotesAttachment[],
): string[] => {
  if (existingAttachments.length === 0) return [];
  const referencedIds = extractAttachmentIds(draftContent);
  return existingAttachments
    .filter((attachment) => !referencedIds.has(attachment.id))
    .map((attachment) => attachment.id);
};

/**
 * Inserts an attachment marker at the current editor selection range.
 */
export const insertAttachmentMarker = (
  content: string,
  attachmentId: string,
  selection: SelectionRange,
): string => {
  const start = Math.max(0, Math.min(selection.start, content.length));
  const end = Math.max(start, Math.min(selection.end, content.length));
  const marker = `{{ATTACH:${attachmentId}}}`;
  return `${content.slice(0, start)}${marker}${content.slice(end)}`;
};

/**
 * Splits note content into ordered text and attachment preview blocks.
 */
export const parsePreviewBlocks = (content: string): NotesPreviewBlock[] => {
  const blocks: NotesPreviewBlock[] = [];
  const regex = new RegExp(ATTACHMENT_ID_PATTERN.source, "g");

  let lastIndex = 0;
  let blockIndex = 0;
  let match = regex.exec(content);

  while (match) {
    const matchStart = match.index;
    const matchEnd = regex.lastIndex;
    const textPart = content.slice(lastIndex, matchStart);
    if (textPart) {
      blocks.push({
        type: "text",
        value: textPart,
        key: `text-${blockIndex}`,
      });
    }

    blocks.push({
      type: "attachment",
      id: match[1],
      key: `attachment-${match[1]}-${blockIndex}`,
    });

    lastIndex = matchEnd;
    blockIndex += 1;
    match = regex.exec(content);
  }

  const tailText = content.slice(lastIndex);
  if (tailText) {
    blocks.push({
      type: "text",
      value: tailText,
      key: "text-tail",
    });
  }

  return blocks;
};

/**
 * Filters notes case-insensitively and prioritizes title matches over content-only matches.
 */
export const prioritizeSearchMatches = (
  notes: readonly NotesItem[],
  rawQuery: string,
): NotesItem[] => {
  const normalized = rawQuery.trim().toLowerCase();
  if (!normalized) return [...notes];

  const titleMatches: NotesItem[] = [];
  const contentMatches: NotesItem[] = [];

  for (const item of notes) {
    if (item.title.toLowerCase().includes(normalized)) {
      titleMatches.push(item);
    } else if (item.content.toLowerCase().includes(normalized)) {
      contentMatches.push(item);
    }
  }

  return [...titleMatches, ...contentMatches];
};

/**
 * Looks up a note by ID across normal and unlocked hidden note collections.
 */
export const findNoteById = (
  notes: readonly NotesItem[],
  hiddenNotes: readonly NotesItem[],
  noteId: string | undefined,
): NotesItem | undefined => {
  if (!noteId) return undefined;
  return (
    notes.find((item) => item.id === noteId) ??
    hiddenNotes.find((item) => item.id === noteId)
  );
};
