import type { NotesAudioPlaybackState } from "@screens/Notes/domain/models";
import type { NotesResolvedAttachment } from "@types";

export type NotesEditorAudioState = NotesAudioPlaybackState & {
  activeId: string | null;
};

export type NotesEditorThemePalette = {
  text: string;
  error: string;
  accent: string;
  border: string;
  primary: string;
  isLight: boolean;
  secondary: string;
  background: string;
};

export type NotesEditorLabels = {
  titlePlaceholder: string;
  draftPlaceholder: string;
  chars: string;
  words: string;
  saved: string;
  saving: string;
  unsaved: string;
  now: string;
  undo: string;
  redo: string;
  bold: string;
  italic: string;
  underline: string;
  strikethrough: string;
  heading1: string;
  heading2: string;
  heading3: string;
  paragraph: string;
  bulletList: string;
  numberedList: string;
  taskList: string;
  blockquote: string;
  divider: string;
  link: string;
  linkUrlLabel: string;
  linkTextLabel: string;
  linkPlaceholder: string;
  removeLink: string;
  apply: string;
  alignLeft: string;
  alignCenter: string;
  alignRight: string;
  alignJustify: string;
  textColor: string;
  clearFormatting: string;
  image: string;
  document: string;
  audio: string;
  imageCaptionPlaceholder: string;
  imageWidthSmall: string;
  imageWidthMedium: string;
  imageWidthFull: string;
  replaceImage: string;
  removeBlock: string;
  viewFullscreen: string;
  attachmentLoading: string;
  attachmentMissing: string;
  openExternal: string;
  indent: string;
  outdent: string;
  code: string;
  pagesLabel: string;
  customColorLabel: string;
};

export type NotesRichEditorDomHandle = {
  undo: () => void;
  redo: () => void;
  insertUploadedAttachment: (
    attachmentJson: string,
    previewText: string | null,
    pageCount: number | null,
  ) => void;
  replaceImageAttachment: (
    targetAttachmentId: string,
    nextAttachmentJson: string,
  ) => void;
  applyCustomTextColor: (hex: string) => void;
  focusEditor: () => void;
};

export const EDITOR_TEXT_COLOR_PRESETS = [
  { id: "default", hex: "" },
  { id: "slate", hex: "#94a3b8" },
  { id: "red", hex: "#f87171" },
  { id: "orange", hex: "#fb923c" },
  { id: "amber", hex: "#fbbf24" },
  { id: "emerald", hex: "#34d399" },
  { id: "sky", hex: "#38bdf8" },
  { id: "violet", hex: "#a855f7" },
  { id: "pink", hex: "#f472b6" },
] as const;

export type NotesEditorNodeContextValue = {
  attachmentsById: Record<string, NotesResolvedAttachment>;
  labels: NotesEditorLabels;
  audioState: NotesEditorAudioState;
  onOpenAttachment: (attachmentId: string) => void;
  onToggleAudio: (attachmentId: string) => void;
  onRequestReplaceImage: (attachmentId: string) => void;
};
