import {
  NotesItem,
  RichTextRun,
  NotesSettings,
  NotesSyncSource,
  NotesAttachment,
  NotesAttachmentType,
  NotesDocumentAppearance,
} from "@types";

export const ALL_FOLDER_ID = "ALL";
export const DEFAULT_NOTE_TITLE = "Untitled";

export const DEFAULT_NOTES_SETTINGS: NotesSettings = {
  syncEnabled: true,
  useVaultPassword: false,
};

export const DEFAULT_DOCUMENT_APPEARANCE: NotesDocumentAppearance = {
  themePreset: "default",
  fontScale: "md",
};

export type NotesDraft = {
  id: string;
  title: string;
  content: string;
  folderId: string | null;
  syncSource: NotesSyncSource;
  attachments: NotesAttachment[];
};

export type NotesItemWithPreview = NotesItem & {
  preview: string;
  formattedUpdatedAt: string;
};

export type ExtractedAttachmentPreview = {
  thumbnailUri?: string | null;
  previewText?: string | null;
  pageCount?: number | null;
};

export type CreateNoteInput = {
  title?: string;
  content?: string;
  folderId?: string | null;
  isPinned?: boolean;
  isHidden?: boolean;
  syncSource?: NotesSyncSource;
  syncPending?: boolean;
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
