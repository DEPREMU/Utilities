import type {
  NotesItem,
  RichTextRun,
  NotesSettings,
  NotesAttachmentType,
} from "@types";

export const ALL_FOLDER_ID = "ALL";
export const DEFAULT_NOTE_TITLE = "Untitled";

export const DEFAULT_NOTES_SETTINGS: NotesSettings = {
  syncEnabled: false,
  useVaultPassword: false,
};

export type NotesDraft = {
  id: string;
  title: string;
  content: string;
  folderId: string | null;
};

export type NotesItemWithPreview = NotesItem & {
  preview: string;
  formattedUpdatedAt: string;
};

export type NotesLineStyle = {
  bold: boolean;
  italic: boolean;
  sizeLevel: 0 | 1 | 2;
  colorLevel: 0 | 1 | 2;
  customColor?: string;
};

export const BASE_LINE_STYLE: NotesLineStyle = {
  bold: false,
  italic: false,
  sizeLevel: 0,
  colorLevel: 0,
};

export type SelectionRange = {
  start: number;
  end: number;
};

export type NotesPreviewBlock =
  | { type: "text"; value: string; key: string }
  | { type: "attachment"; id: string; key: string };

export type AttachmentPreviewKind = "image" | "pdf" | "audio" | "file";

export type CreateNoteInput = {
  title?: string;
  content?: string;
  folderId?: string | null;
  isPinned?: boolean;
  isHidden?: boolean;
  richTextRuns?: RichTextRun[];
};

export type UpdateNoteInput = Partial<CreateNoteInput> & {
  id: string;
};

export type MoveNotesInput = {
  noteIds: string[];
  folderId: string | null;
};

export type SaveAttachmentInput = {
  uri: string;
  name: string;
  type: NotesAttachmentType;
  mimeType: string | null;
  size: number | null;
  durationMs?: number;
};

export type NotesQueryOptions = {
  includeHidden?: boolean;
  folderId?: string | null;
};

export type NotesAudioMetadata = {
  mimeType: string;
  size: number | null;
};

export type NotesAudioRecordingResult = {
  uri: string;
  metadata?: NotesAudioMetadata;
};

export type NotesAudioPlaybackState = {
  playing: boolean;
  currentTime: number;
  duration: number;
};

export type NotesPickedFile = {
  uri: string;
  name: string;
  mimeType: string | null;
  size: number | null;
};
