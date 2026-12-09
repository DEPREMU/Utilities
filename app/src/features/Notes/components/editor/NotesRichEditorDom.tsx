"use dom";

import "./NotesRichEditorDom.css";

import {
  DOMProps,
  DOMImperativeFactory,
  useDOMImperativeHandle,
} from "expo/dom";
import {
  NotesAttachment,
  NotesRichDocument,
  NotesDocumentAppearance,
  NotesResolvedAttachment,
} from "@types";
import {
  countDocumentStats,
  createAttachmentNode,
  parseNoteDocumentEnvelope,
  serializeNoteDocumentEnvelope,
} from "@screens/Notes/domain/noteDocument";
import React, {
  useRef,
  useMemo,
  useState,
  useEffect,
  useCallback,
} from "react";
import {
  NotesEditorLabels,
  NotesEditorAudioState,
  NotesEditorThemePalette,
  NotesRichEditorDomHandle,
  NotesEditorNodeContextValue,
} from "@screens/Notes/components/editor/editorTypes";
import { NOTE_IMAGE_NODE_TYPE } from "@screens/Notes/domain/noteDocument";
import { NotesEditorNodeContext } from "@screens/Notes/components/editor/NotesEditorNodeContext";
import { resolveMimeTypeFromFile } from "@screens/Notes/domain/attachments";
import { NotesRichEditorToolbarDom } from "@screens/Notes/components/editor/NotesRichEditorToolbarDom";
import { createNotesEditorExtensions } from "@screens/Notes/components/editor/notesRichEditorExtensions";
import { EditorContent, useEditor, JSONContent } from "@tiptap/react";

interface NotesRichEditorDomProps {
  dom?: DOMProps;
  noteId: string;
  title: string;
  serializedContent: string;
  updatedAtLabel: string;
  saveStatus: "saved" | "saving" | "unsaved";
  attachmentsJson: string;
  audioStateJson: string;
  themePalette: NotesEditorThemePalette;
  labels: NotesEditorLabels;
  onTitleChange: (nextTitle: string) => void;
  onDocumentChange: (
    nextSerializedContent: string,
    canUndo: boolean,
    canRedo: boolean,
  ) => void;
  onHistoryStateChange: (canUndo: boolean, canRedo: boolean) => void;
  onRequestPickImage: () => void;
  onRequestPickDocument: () => void;
  onRequestAudioOptions: () => void;
  onRequestCustomColor: (currentColor: string) => void;
  onRequestReplaceImage: (targetAttachmentId: string) => void;
  onOpenAttachment: (attachmentId: string) => void;
  onToggleAudio: (attachmentId: string) => void;
  onOpenExternalLink: (url: string) => void;
  onInsertExternalFile: (
    uri: string,
    name: string,
    mimeType: string | null,
    size: number | null,
  ) => void;
}

const APPEARANCE_PALETTES: Record<
  NotesDocumentAppearance["themePreset"],
  {
    bg: string;
    surface: string;
    elevated: string;
    border: string;
    text: string;
    muted: string;
  } | null
> = {
  default: null,
  midnight: {
    bg: "#000000",
    surface: "#0d1117",
    elevated: "#161b22",
    border: "#232a36",
    text: "#f8fafc",
    muted: "#8b949e",
  },
  sepia: {
    bg: "#f8f1e4",
    surface: "#efe5d3",
    elevated: "#e4d7bf",
    border: "#d3c2a4",
    text: "#2c2217",
    muted: "#6e5c49",
  },
  slate: {
    bg: "#0f172a",
    surface: "#162033",
    elevated: "#1e293b",
    border: "#293548",
    text: "#f1f5f9",
    muted: "#94a3b8",
  },
  paper: {
    bg: "#fffdf8",
    surface: "#f5f1e8",
    elevated: "#eae4d8",
    border: "#dfd7c8",
    text: "#1e293b",
    muted: "#64748b",
  },
};

const safeParseAttachments = (json: string): NotesResolvedAttachment[] => {
  try {
    const parsed: unknown = JSON.parse(json);
    return Array.isArray(parsed) ? (parsed as NotesResolvedAttachment[]) : [];
  } catch {
    return [];
  }
};

const safeParseAudioState = (json: string): NotesEditorAudioState => {
  try {
    const parsed = JSON.parse(json) as Partial<NotesEditorAudioState>;
    return {
      activeId: parsed.activeId ?? null,
      playing: Boolean(parsed.playing),
      currentTime: Number(parsed.currentTime) || 0,
      duration: Number(parsed.duration) || 0,
    };
  } catch {
    return { activeId: null, playing: false, currentTime: 0, duration: 0 };
  }
};

const META_SEPARATOR = "·";

const NotesRichEditorDom = React.forwardRef<
  NotesRichEditorDomHandle,
  NotesRichEditorDomProps
>(
  (
    {
      title,
      noteId,
      labels,
      saveStatus,
      themePalette,
      updatedAtLabel,
      audioStateJson,
      attachmentsJson,
      serializedContent,
      onTitleChange,
      onToggleAudio,
      onDocumentChange,
      onOpenAttachment,
      onRequestPickImage,
      onOpenExternalLink,
      onHistoryStateChange,
      onRequestCustomColor,
      onInsertExternalFile,
      onRequestPickDocument,
      onRequestAudioOptions,
      onRequestReplaceImage,
    },
    ref,
  ) => {
    const shellRef = useRef<HTMLDivElement | null>(null);
    const titleRef = useRef<HTMLTextAreaElement | null>(null);
    const loadedNoteIdRef = useRef<string>("");
    const latestAppearanceRef = useRef<NotesDocumentAppearance>({
      themePreset: "default",
      fontScale: "md",
    });
    const onDocumentChangeRef = useRef(onDocumentChange);
    onDocumentChangeRef.current = onDocumentChange;
    const onHistoryStateChangeRef = useRef(onHistoryStateChange);
    onHistoryStateChangeRef.current = onHistoryStateChange;
    const onInsertExternalFileRef = useRef(onInsertExternalFile);
    onInsertExternalFileRef.current = onInsertExternalFile;

    const [localTitle, setLocalTitle] = useState(title);
    const [linkPanelOpen, setLinkPanelOpen] = useState(false);
    const [linkUrlDraft, setLinkUrlDraft] = useState("");
    const [linkTextDraft, setLinkTextDraft] = useState("");

    const initialEnvelope = useMemo(
      () => parseNoteDocumentEnvelope(serializedContent),
      [serializedContent],
    );

    const appearance: NotesDocumentAppearance = initialEnvelope.appearance || {
      themePreset: "default",
      fontScale: "md",
    };
    latestAppearanceRef.current = appearance;

    const attachmentsList = useMemo(
      () => safeParseAttachments(attachmentsJson),
      [attachmentsJson],
    );

    const attachmentsById = useMemo(
      () =>
        attachmentsList.reduce<Record<string, NotesResolvedAttachment>>(
          (acc, item) => {
            acc[item.id] = item;
            return acc;
          },
          {},
        ),
      [attachmentsList],
    );

    const audioState = useMemo(
      () => safeParseAudioState(audioStateJson),
      [audioStateJson],
    );

    const stats = useMemo(
      () => countDocumentStats(serializedContent),
      [serializedContent],
    );

    const extensions = useMemo(
      () => createNotesEditorExtensions(labels.draftPlaceholder),
      [labels.draftPlaceholder],
    );

    const dispatchFilesToNative = useCallback((files: FileList | File[]) => {
      const list = Array.from(files);
      if (list.length === 0) return false;
      list.forEach((file) => {
        const objectUrl = URL.createObjectURL(file);
        const mime =
          file.type ||
          resolveMimeTypeFromFile({ name: file.name, mimeType: null });
        onInsertExternalFileRef.current(
          objectUrl,
          file.name,
          mime,
          file.size || null,
        );
      });
      return true;
    }, []);

    const editor = useEditor(
      {
        extensions,
        content: initialEnvelope.doc as JSONContent,
        editorProps: {
          handleClick: (_view, _pos, event) => {
            const target = event.target as HTMLElement | null;
            const anchor = target?.closest("a");
            if (!anchor) return false;
            event.preventDefault();
            const href = anchor.getAttribute("href") || "";
            setLinkUrlDraft(href);
            setLinkTextDraft(anchor.textContent || "");
            setLinkPanelOpen(true);
            return false;
          },
          handlePaste: (_view, event) => {
            const files = event.clipboardData?.files;
            if (!files || files.length === 0) return false;
            event.preventDefault();
            return dispatchFilesToNative(files);
          },
          handleDrop: (_view, event) => {
            const files = event.dataTransfer?.files;
            if (!files || files.length === 0) return false;
            event.preventDefault();
            return dispatchFilesToNative(files);
          },
        },
        onUpdate: ({ editor: current }) => {
          const nextDoc = current.getJSON() as NotesRichDocument;
          const nextSerialized = serializeNoteDocumentEnvelope({
            version: 1,
            appearance: latestAppearanceRef.current,
            doc: nextDoc,
          });
          onDocumentChangeRef.current(
            nextSerialized,
            current.can().undo(),
            current.can().redo(),
          );
        },
        onTransaction: ({ editor: current }) => {
          onHistoryStateChangeRef.current(
            current.can().undo(),
            current.can().redo(),
          );
        },
      },
      [],
    );

    useEffect(() => {
      setLocalTitle(title);
    }, [noteId, title]);

    useEffect(() => {
      if (!editor) return;
      if (loadedNoteIdRef.current === noteId) return;

      loadedNoteIdRef.current = noteId;
      const parsed = parseNoteDocumentEnvelope(serializedContent);
      editor.commands.setContent(parsed.doc as JSONContent, {
        emitUpdate: false,
      });
      onHistoryStateChange(editor.can().undo(), editor.can().redo());
    }, [editor, noteId, onHistoryStateChange, serializedContent]);

    useEffect(() => {
      const textarea = titleRef.current;
      if (!textarea) return;
      textarea.style.height = "auto";
      textarea.style.height = `${textarea.scrollHeight}px`;
    }, [localTitle]);

    useEffect(() => {
      const el = shellRef.current;
      if (!el) return;

      const preset = APPEARANCE_PALETTES[appearance.themePreset];
      const bg = preset?.bg ?? themePalette.background;
      const surface = preset?.surface ?? themePalette.secondary;
      const elevated = preset?.elevated ?? themePalette.accent;
      const border = preset?.border ?? themePalette.border;
      const text = preset?.text ?? themePalette.text;
      const muted =
        preset?.muted ?? (themePalette.isLight ? "#64748b" : "#94a3b8");

      el.style.setProperty("--notes-bg", bg);
      el.style.setProperty("--notes-surface", surface);
      el.style.setProperty("--notes-surface-elevated", elevated);
      el.style.setProperty("--notes-border", border);
      el.style.setProperty("--notes-text", text);
      el.style.setProperty("--notes-muted", muted);
      el.style.setProperty("--notes-primary", themePalette.primary);
      el.style.setProperty("--notes-danger", themePalette.error);
    }, [appearance.themePreset, themePalette]);

    useDOMImperativeHandle(
      ref as React.Ref<DOMImperativeFactory>,
      () => ({
        undo: () => {
          editor?.chain().focus().undo().run();
        },
        redo: () => {
          editor?.chain().focus().redo().run();
        },
        focusEditor: () => {
          editor?.commands.focus("end");
        },
        applyCustomTextColor: (...args) => {
          if (!editor) return;
          const hex = typeof args[0] === "string" ? args[0] : "";
          if (!hex) editor.chain().focus().unsetColor().run();
          else editor.chain().focus().setColor(hex).run();
        },
        insertUploadedAttachment: (...args) => {
          if (!editor) return;
          const attachmentJson = typeof args[0] === "string" ? args[0] : "";
          const previewText = typeof args[1] === "string" ? args[1] : null;
          const pageCount = typeof args[2] === "number" ? args[2] : null;
          if (!attachmentJson) return;
          try {
            const attachment = JSON.parse(attachmentJson) as NotesAttachment;
            const node = createAttachmentNode(attachment, {
              previewText,
              pageCount,
            });
            editor
              .chain()
              .focus()
              .insertContent([node as JSONContent, { type: "paragraph" }])
              .run();
          } catch {
            // Ignore errors
          }
        },
        replaceImageAttachment: (...args) => {
          if (!editor) return;
          const targetAttachmentId = typeof args[0] === "string" ? args[0] : "";
          const nextAttachmentJson = typeof args[1] === "string" ? args[1] : "";
          if (!targetAttachmentId || !nextAttachmentJson) return;
          try {
            const nextAttachment = JSON.parse(
              nextAttachmentJson,
            ) as NotesAttachment;
            const { state, view } = editor;
            let replaced = false;

            state.doc.descendants((node, pos) => {
              if (replaced) return false;
              if (
                node.type.name === NOTE_IMAGE_NODE_TYPE &&
                node.attrs.attachmentId === targetAttachmentId
              ) {
                const tr = state.tr.setNodeMarkup(pos, undefined, {
                  ...node.attrs,
                  attachmentId: nextAttachment.id,
                  name: nextAttachment.name,
                  mimeType: nextAttachment.mimeType,
                  size: nextAttachment.size,
                });
                view.dispatch(tr);
                replaced = true;
                return false;
              }
              return true;
            });
          } catch {
            // Ignore errors
          }
        },
      }),
      [editor],
    );

    const handleLocalTitleChange = useCallback(
      (event: React.ChangeEvent<HTMLTextAreaElement>) => {
        const nextValue = event.target.value.replace(/\n/g, " ");
        setLocalTitle(nextValue);
        onTitleChange(nextValue);
      },
      [onTitleChange],
    );

    const handleRequestPickImage = useCallback(() => {
      onRequestPickImage();
    }, [onRequestPickImage]);

    const handleRequestPickDocument = useCallback(() => {
      onRequestPickDocument();
    }, [onRequestPickDocument]);

    const handleRequestAudioOptions = useCallback(() => {
      onRequestAudioOptions();
    }, [onRequestAudioOptions]);

    const nodeContextValue = useMemo<NotesEditorNodeContextValue>(
      () => ({
        attachmentsById,
        labels,
        audioState,
        onOpenAttachment,
        onToggleAudio,
        onRequestReplaceImage,
      }),
      [
        attachmentsById,
        audioState,
        labels,
        onOpenAttachment,
        onRequestReplaceImage,
        onToggleAudio,
      ],
    );

    const statusLabel =
      saveStatus === "saving"
        ? labels.saving
        : saveStatus === "unsaved"
          ? labels.unsaved
          : labels.saved;

    const statsLabel = `${stats.words} ${labels.words} · ${stats.characters} ${labels.chars}`;

    return (
      <div
        ref={shellRef}
        className="notes-dom-shell"
        data-font-scale={appearance.fontScale}
      >
        <NotesEditorNodeContext.Provider value={nodeContextValue}>
          <div className="notes-dom-scroll">
            <div className="notes-dom-canvas">
              <textarea
                ref={titleRef}
                rows={1}
                value={localTitle}
                onChange={handleLocalTitleChange}
                placeholder={labels.titlePlaceholder}
                aria-label={labels.titlePlaceholder}
                className="notes-dom-title-input"
              />

              <div className="notes-dom-meta-row">
                <span>{updatedAtLabel || labels.now}</span>
                <span className="notes-dom-meta-dot">{META_SEPARATOR}</span>
                <span>{statsLabel}</span>
                <span className="notes-dom-status-pill" data-state={saveStatus}>
                  {statusLabel}
                </span>
              </div>

              <EditorContent editor={editor} className="notes-tiptap-editor" />
            </div>
          </div>

          <NotesRichEditorToolbarDom
            editor={editor}
            labels={labels}
            linkPanelOpen={linkPanelOpen}
            linkUrlDraft={linkUrlDraft}
            linkTextDraft={linkTextDraft}
            onChangeLinkPanelOpen={setLinkPanelOpen}
            onChangeLinkUrlDraft={setLinkUrlDraft}
            onChangeLinkTextDraft={setLinkTextDraft}
            onRequestPickImage={handleRequestPickImage}
            onRequestPickDocument={handleRequestPickDocument}
            onRequestAudioOptions={handleRequestAudioOptions}
            onRequestCustomColor={onRequestCustomColor}
            onOpenExternalLink={onOpenExternalLink}
          />
        </NotesEditorNodeContext.Provider>
      </div>
    );
  },
);

NotesRichEditorDom.displayName = "NotesRichEditorDom";

export default NotesRichEditorDom;
