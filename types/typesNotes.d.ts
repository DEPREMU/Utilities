import type { DownloadableMimeType } from "./typesStorage";

export type NotesSyncSource = "local" | "server";

export type NotesFolder = {
  id: string;
  name: string;
  createdAt: string;
  updatedAt: string;
};

export type RichTextStyle = {
  color?: string;
  fontSize?: number;
  fontFamily?: string;
  fontWeight?: "normal" | "bold";
  fontStyle?: "normal" | "italic";
  textDecorationLine?: "none" | "underline" | "line-through";
};

export type RichTextRun = {
  start: number;
  end: number;
  style: RichTextStyle;
};

export type NotesAttachmentType =
  "image" | "video" | "audio" | "document" | "other";

export type NotesAttachmentPreviewKind =
  "image" | "pdf" | "text" | "audio" | "file";

export type NotesTextAlignment = "left" | "center" | "right" | "justify";

export type NotesHeadingLevel = 1 | 2 | 3;

export type NotesImageAlign = "left" | "center" | "right";

export type NotesImageWidthPreset = 50 | 75 | 100;

export type NotesDocumentThemePreset =
  "default" | "midnight" | "sepia" | "slate" | "paper";

export type NotesDocumentFontScale = "sm" | "md" | "lg";

export type NotesDocumentAppearance = {
  themePreset: NotesDocumentThemePreset;
  fontScale: NotesDocumentFontScale;
};

export type NotesRichMark = {
  type: string;
  attrs?: Record<string, unknown>;
};

export type NotesRichNode = {
  type: string;
  attrs?: Record<string, unknown>;
  content?: NotesRichNode[];
  marks?: NotesRichMark[];
  text?: string;
};

export type NotesRichDocument = {
  type: "doc";
  content: NotesRichNode[];
};

export type NotesDocumentEnvelope = {
  version: 1;
  appearance?: NotesDocumentAppearance;
  doc: NotesRichDocument;
};

export type NotesAttachment = {
  id: string;
  noteId: string;
  type: NotesAttachmentType;
  name: string;
  uri: string;
  mimeType: DownloadableMimeType | string | null;
  size: number | null;
  durationMs?: number;
  createdAt: string;
};

export type NotesResolvedAttachment = NotesAttachment & {
  previewKind: NotesAttachmentPreviewKind;
  displayUri: string;
  thumbnailUri?: string | null;
  previewText?: string | null;
  pageCount?: number | null;
};

export type NotesItem = {
  id: string;
  userId?: string;
  title: string;
  content: string;
  folderId: string | null;
  isPinned: boolean;
  isHidden: boolean;
  syncSource: NotesSyncSource;
  createdAt: string;
  updatedAt: string;
  attachments: NotesAttachment[];
  richTextRuns: RichTextRun[];
};

export type NotesSecuritySettings = {
  useVaultPassword: boolean;
  hasOwnPassword: boolean;
};

export type NotesSettings = {
  syncEnabled: boolean;
  useVaultPassword: boolean;
};

export type NotesLastSyncRecord = {
  userId: string;
  timestamp: string;
};

export type NotesSyncFolderPayload = {
  id: string;
  name: string;
  createdAt: string;
  updatedAt: string;
  deletedAt?: string | null;
};

export type NotesSyncAttachmentMeta = {
  id: string;
  noteId: string;
  type: NotesAttachmentType;
  name: string;
  mimeType: string | null;
  size: number | null;
  durationMs?: number | null;
  createdAt: string;
  deletedAt?: string | null;
};

export type NotesSyncNotePayload = {
  id: string;
  title: string;
  content: string;
  folderId: string | null;
  isPinned: boolean;
  isHidden: boolean;
  createdAt: string;
  updatedAt: string;
  deletedAt?: string | null;
  attachments: NotesSyncAttachmentMeta[];
};

export type NotesSyncRequest = {
  deviceId: string;
  lastSyncedAt: string | null;
  folders: NotesSyncFolderPayload[];
  notes: NotesSyncNotePayload[];
};

export type NotesSyncResponse = {
  serverTime: string;
  folders: NotesSyncFolderPayload[];
  notes: NotesSyncNotePayload[];
  missingAttachmentIds: string[];
};

export type NotesUploadAttachmentResponse = {
  attachment: NotesSyncAttachmentMeta;
};
