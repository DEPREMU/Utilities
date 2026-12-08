import {
  CreateNoteInput,
  MoveNotesInput,
  NotesPickedFile,
  UpdateNoteInput,
  NotesQueryOptions,
  NotesAudioMetadata,
  SaveAttachmentInput,
  NotesAudioRecordingResult,
} from "@screens/Notes/domain/models";
import { NotesItem, NotesFolder, NotesSettings, NotesAttachment } from "@types";

export interface NotesAttachmentStorage {
  initialize(): Promise<void> | void;
  save(
    noteId: string,
    attachmentId: string,
    name: string,
    sourceUri: string,
  ): Promise<{ storedUri: string; displayUri: string }>;
  resolveDisplayUri(storedUri: string): Promise<string>;
  removeMany(
    attachments: ReadonlyArray<{ id: string; uri: string }>,
  ): Promise<void>;
}

export interface NotesRepository {
  initialize(): Promise<void>;
  getFolders(): Promise<NotesFolder[]>;
  createFolder(name: string): Promise<NotesFolder>;
  getNotes(options?: NotesQueryOptions): Promise<NotesItem[]>;
  createNote(input?: CreateNoteInput): Promise<NotesItem>;
  updateNote(input: UpdateNoteInput): Promise<void>;
  deleteNotes(noteIds: string[]): Promise<void>;
  moveNotes(input: MoveNotesInput): Promise<void>;
  setPinned(noteIds: string[], isPinned: boolean): Promise<void>;
  setHidden(noteIds: string[], isHidden: boolean): Promise<void>;
  saveAttachment(
    noteId: string,
    params: SaveAttachmentInput,
  ): Promise<NotesAttachment>;
  removeAttachment(attachmentId: string): Promise<void>;
  searchNotes(query: string, folderId?: string | null): Promise<NotesItem[]>;
}

export interface NotesSettingsStore {
  getSettings(): NotesSettings;
  saveSettings(settings: NotesSettings): void;
  getOwnPassword(): string | null;
  saveOwnPassword(password: string): void;
  getVaultPasswords(): Record<string, string>;
}

export interface NotesAudioRecorderAdapter {
  isSupported(): boolean;
  requestPermission(): Promise<boolean>;
  start(): Promise<{ ok: true } | { ok: false; error: string }>;
  pause(): Promise<
    | { ok: true; result: NotesAudioRecordingResult }
    | { ok: false; error: string }
  >;
  cancel(): Promise<void>;
  dispose(): void;
  cleanupTemporaryUri(uri: string): void;
  readRecordingMetadata(
    uri: string,
    fallbackMeta?: NotesAudioMetadata | null,
  ): Promise<NotesAudioMetadata>;
}

export interface NotesAudioPlayerHandle {
  readonly playing: boolean;
  readonly currentTime: number;
  readonly duration: number;
  play(): void;
  pause(): void;
  seekTo(seconds: number): Promise<void>;
  remove(): void;
}

export type NotesAudioPlayerFactory = (uri: string) => NotesAudioPlayerHandle;

export interface NotesFilePickerAdapter {
  pickAttachment(
    category: "image" | "audio" | "document",
  ): Promise<NotesPickedFile | null>;
}

export interface NotesShareAdapter {
  shareNoteText(
    title: string,
    text: string,
  ): Promise<"shared" | "copied" | "unavailable">;
  shareAttachment(attachment: NotesAttachment): Promise<boolean>;
}

export interface NotesFeedbackAdapter {
  showAlert(title: string, message?: string): void;
  confirmDelete(params: {
    title: string;
    message: string;
    cancelLabel: string;
    confirmLabel: string;
    onConfirm: () => void | Promise<void>;
  }): void;
}
