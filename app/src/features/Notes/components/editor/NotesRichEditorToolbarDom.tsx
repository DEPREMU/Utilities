import {
  NotesEditorLabels,
  EDITOR_TEXT_COLOR_PRESETS,
} from "@screens/Notes/components/editor/editorTypes";
import {
  MicIcon,
  BoldIcon,
  CodeIcon,
  LinkIcon,
  RedoIcon,
  UndoIcon,
  ImageIcon,
  QuoteIcon,
  IndentIcon,
  ItalicIcon,
  StrikeIcon,
  DividerIcon,
  OutdentIcon,
  DocumentIcon,
  TaskListIcon,
  AlignLeftIcon,
  UnderlineIcon,
  AlignRightIcon,
  BulletListIcon,
  ClearFormatIcon,
  AlignCenterIcon,
  OrderedListIcon,
  AlignJustifyIcon,
} from "@screens/Notes/components/editor/EditorIcons";
import { Editor, useEditorState } from "@tiptap/react";
import React, { useCallback, useState } from "react";

interface NotesRichEditorToolbarDomProps {
  editor: Editor | null;
  labels: NotesEditorLabels;
  linkPanelOpen: boolean;
  linkUrlDraft: string;
  linkTextDraft: string;
  onChangeLinkPanelOpen: (open: boolean) => void;
  onChangeLinkUrlDraft: (value: string) => void;
  onChangeLinkTextDraft: (value: string) => void;
  onRequestPickImage: () => void;
  onRequestPickDocument: () => void;
  onRequestAudioOptions: () => void;
  onRequestCustomColor: (currentColor: string) => void;
  onOpenExternalLink: (url: string) => void;
}

const TEXT_SUBPANEL_HEADINGS: readonly {
  level: 1 | 2 | 3;
  key: "heading1" | "heading2" | "heading3";
}[] = [
  { level: 1, key: "heading1" },
  { level: 2, key: "heading2" },
  { level: 3, key: "heading3" },
];

export const NotesRichEditorToolbarDom: React.FC<
  NotesRichEditorToolbarDomProps
> = ({
  editor,
  labels,
  linkUrlDraft,
  linkPanelOpen,
  linkTextDraft,
  onRequestPickImage,
  onOpenExternalLink,
  onChangeLinkUrlDraft,
  onRequestCustomColor,
  onChangeLinkPanelOpen,
  onChangeLinkTextDraft,
  onRequestPickDocument,
  onRequestAudioOptions,
}) => {
  const [textPanelOpen, setTextPanelOpen] = useState(false);

  const editorState = useEditorState({
    editor,
    selector: (ctx) => {
      const current = ctx.editor;
      if (!current) {
        return {
          isBold: false,
          isCode: false,
          isLink: false,
          canUndo: false,
          canRedo: false,
          isItalic: false,
          isStrike: false,
          linkHref: "",
          textAlign: "left",
          canIndent: false,
          isTaskList: false,
          canOutdent: false,
          isUnderline: false,
          activeColor: "",
          isBulletList: false,
          isBlockquote: false,
          headingLevel: 0,
          isOrderedList: false,
        };
      }

      let headingLevel = 0;
      if (current.isActive("heading", { level: 1 })) headingLevel = 1;
      else if (current.isActive("heading", { level: 2 })) headingLevel = 2;
      else if (current.isActive("heading", { level: 3 })) headingLevel = 3;

      let textAlign = "left";
      if (current.isActive({ textAlign: "center" })) textAlign = "center";
      else if (current.isActive({ textAlign: "right" })) textAlign = "right";
      else if (current.isActive({ textAlign: "justify" }))
        textAlign = "justify";

      const textStyleAttrs = current.getAttributes("textStyle") as {
        color?: string;
      };
      const linkAttrs = current.getAttributes("link") as { href?: string };

      return {
        isBold: current.isActive("bold"),
        isCode: current.isActive("code"),
        isLink: current.isActive("link"),
        canRedo: current.can().redo(),
        canUndo: current.can().undo(),
        isItalic: current.isActive("italic"),
        isStrike: current.isActive("strike"),
        linkHref: typeof linkAttrs.href === "string" ? linkAttrs.href : "",
        textAlign,
        canIndent:
          current.can().sinkListItem("taskItem") ||
          current.can().sinkListItem("listItem"),
        isTaskList: current.isActive("taskList"),
        canOutdent:
          current.can().liftListItem("taskItem") ||
          current.can().liftListItem("listItem"),
        isUnderline: current.isActive("underline"),
        activeColor:
          typeof textStyleAttrs.color === "string" ? textStyleAttrs.color : "",
        isBulletList: current.isActive("bulletList"),
        isBlockquote: current.isActive("blockquote"),
        headingLevel,
        isOrderedList: current.isActive("orderedList"),
      };
    },
  });

  const keepFocusMouseDown = useCallback(
    (event: React.MouseEvent<HTMLButtonElement>) => {
      event.preventDefault();
    },
    [],
  );

  const handleToggleLinkPanel = useCallback(() => {
    if (!editor) return;
    if (linkPanelOpen) {
      onChangeLinkPanelOpen(false);
      return;
    }

    const { from, to } = editor.state.selection;
    const selectedText = editor.state.doc.textBetween(from, to, " ");
    onChangeLinkUrlDraft(editorState?.linkHref || "");
    onChangeLinkTextDraft(selectedText);
    setTextPanelOpen(false);
    onChangeLinkPanelOpen(true);
  }, [
    editor,
    linkPanelOpen,
    onChangeLinkUrlDraft,
    editorState?.linkHref,
    onChangeLinkPanelOpen,
    onChangeLinkTextDraft,
  ]);

  const handleApplyLink = useCallback(() => {
    if (!editor) return;
    const rawUrl = linkUrlDraft.trim();
    if (!rawUrl) {
      editor.chain().focus().extendMarkRange("link").unsetLink().run();
      onChangeLinkPanelOpen(false);
      return;
    }

    const normalizedUrl = /^[a-zA-Z][a-zA-Z0-9+.-]*:/.test(rawUrl)
      ? rawUrl
      : `https://${rawUrl}`;
    const { from, to } = editor.state.selection;

    if (from === to && linkTextDraft.trim()) {
      editor
        .chain()
        .focus()
        .insertContent({
          type: "text",
          text: linkTextDraft.trim(),
          marks: [{ type: "link", attrs: { href: normalizedUrl } }],
        })
        .run();
    } else {
      editor
        .chain()
        .focus()
        .extendMarkRange("link")
        .setLink({ href: normalizedUrl })
        .run();
    }

    onChangeLinkPanelOpen(false);
  }, [editor, linkTextDraft, linkUrlDraft, onChangeLinkPanelOpen]);

  const handleRemoveLink = useCallback(() => {
    if (!editor) return;
    editor.chain().focus().extendMarkRange("link").unsetLink().run();
    onChangeLinkPanelOpen(false);
  }, [editor, onChangeLinkPanelOpen]);

  const handleIndent = useCallback(() => {
    if (!editor) return;
    if (editor.can().sinkListItem("taskItem")) {
      editor.chain().focus().sinkListItem("taskItem").run();
      return;
    }
    editor.chain().focus().sinkListItem("listItem").run();
  }, [editor]);

  const handleOutdent = useCallback(() => {
    if (!editor) return;
    if (editor.can().liftListItem("taskItem")) {
      editor.chain().focus().liftListItem("taskItem").run();
      return;
    }
    editor.chain().focus().liftListItem("listItem").run();
  }, [editor]);

  const activeHeadingBadge =
    editorState?.headingLevel === 1
      ? labels.heading1
      : editorState?.headingLevel === 2
        ? labels.heading2
        : editorState?.headingLevel === 3
          ? labels.heading3
          : labels.paragraph;

  const isInsideList = Boolean(
    editorState?.isBulletList ||
    editorState?.isOrderedList ||
    editorState?.isTaskList,
  );

  return (
    <div className="notes-toolbar-dock">
      {textPanelOpen && (
        <div className="notes-toolbar-subpanel">
          <button
            type="button"
            className="notes-icon-btn"
            data-active={editorState?.headingLevel === 0 ? "true" : "false"}
            onMouseDown={keepFocusMouseDown}
            onClick={() => editor?.chain().focus().setParagraph().run()}
          >
            {labels.paragraph}
          </button>

          {TEXT_SUBPANEL_HEADINGS.map((item) => (
            <button
              key={item.level}
              type="button"
              className="notes-icon-btn"
              data-active={
                editorState?.headingLevel === item.level ? "true" : "false"
              }
              onMouseDown={keepFocusMouseDown}
              onClick={() =>
                editor
                  ?.chain()
                  .focus()
                  .toggleHeading({ level: item.level })
                  .run()
              }
            >
              {labels[item.key]}
            </button>
          ))}

          <span className="notes-toolbar-sep" />

          <button
            type="button"
            className="notes-icon-btn"
            data-active={editorState?.textAlign === "left" ? "true" : "false"}
            title={labels.alignLeft}
            aria-label={labels.alignLeft}
            onMouseDown={keepFocusMouseDown}
            onClick={() => editor?.chain().focus().setTextAlign("left").run()}
          >
            <AlignLeftIcon />
          </button>
          <button
            type="button"
            className="notes-icon-btn"
            data-active={editorState?.textAlign === "center" ? "true" : "false"}
            title={labels.alignCenter}
            aria-label={labels.alignCenter}
            onMouseDown={keepFocusMouseDown}
            onClick={() => editor?.chain().focus().setTextAlign("center").run()}
          >
            <AlignCenterIcon />
          </button>
          <button
            type="button"
            className="notes-icon-btn"
            data-active={editorState?.textAlign === "right" ? "true" : "false"}
            title={labels.alignRight}
            aria-label={labels.alignRight}
            onMouseDown={keepFocusMouseDown}
            onClick={() => editor?.chain().focus().setTextAlign("right").run()}
          >
            <AlignRightIcon />
          </button>
          <button
            type="button"
            className="notes-icon-btn"
            data-active={
              editorState?.textAlign === "justify" ? "true" : "false"
            }
            title={labels.alignJustify}
            aria-label={labels.alignJustify}
            onMouseDown={keepFocusMouseDown}
            onClick={() =>
              editor?.chain().focus().setTextAlign("justify").run()
            }
          >
            <AlignJustifyIcon />
          </button>

          <span className="notes-toolbar-sep" />

          <button
            type="button"
            className="notes-icon-btn"
            data-active={editorState?.isCode ? "true" : "false"}
            title={labels.code}
            aria-label={labels.code}
            onMouseDown={keepFocusMouseDown}
            onClick={() => editor?.chain().focus().toggleCode().run()}
          >
            <CodeIcon />
          </button>

          <button
            type="button"
            className="notes-icon-btn"
            title={labels.clearFormatting}
            aria-label={labels.clearFormatting}
            onMouseDown={keepFocusMouseDown}
            onClick={() =>
              editor?.chain().focus().unsetAllMarks().clearNodes().run()
            }
          >
            <ClearFormatIcon />
          </button>

          <span className="notes-toolbar-sep" />

          {EDITOR_TEXT_COLOR_PRESETS.map((swatch) => (
            <button
              key={swatch.id}
              type="button"
              className="notes-color-swatch"
              data-color={swatch.id}
              data-active={
                (swatch.hex === "" && !editorState?.activeColor) ||
                (swatch.hex !== "" &&
                  editorState?.activeColor?.toLowerCase() ===
                    swatch.hex.toLowerCase())
                  ? "true"
                  : "false"
              }
              aria-label={labels.textColor}
              onMouseDown={keepFocusMouseDown}
              onClick={() => {
                if (!editor) return;
                if (!swatch.hex) {
                  editor.chain().focus().unsetColor().run();
                } else {
                  editor.chain().focus().setColor(swatch.hex).run();
                }
              }}
            />
          ))}

          <button
            type="button"
            className="notes-pill-btn"
            onMouseDown={keepFocusMouseDown}
            onClick={() => onRequestCustomColor(editorState?.activeColor || "")}
          >
            {labels.customColorLabel}
          </button>
        </div>
      )}

      {linkPanelOpen && (
        <div className="notes-link-panel">
          <input
            type="url"
            value={linkUrlDraft}
            onChange={(event) => onChangeLinkUrlDraft(event.target.value)}
            placeholder={labels.linkPlaceholder}
            aria-label={labels.linkUrlLabel}
            className="notes-link-input"
          />
          <input
            type="text"
            value={linkTextDraft}
            onChange={(event) => onChangeLinkTextDraft(event.target.value)}
            placeholder={labels.linkTextLabel}
            aria-label={labels.linkTextLabel}
            className="notes-link-input"
          />
          <button
            type="button"
            className="notes-pill-btn"
            data-variant="primary"
            onClick={handleApplyLink}
          >
            {labels.apply}
          </button>
          {editorState?.isLink && (
            <>
              <button
                type="button"
                className="notes-pill-btn"
                onClick={() => {
                  if (linkUrlDraft.trim()) {
                    onOpenExternalLink(linkUrlDraft.trim());
                  }
                }}
              >
                {labels.openExternal}
              </button>
              <button
                type="button"
                className="notes-pill-btn"
                data-variant="danger"
                onClick={handleRemoveLink}
              >
                {labels.removeLink}
              </button>
            </>
          )}
        </div>
      )}

      <div className="notes-toolbar-row">
        <button
          type="button"
          className="notes-icon-btn"
          disabled={!editorState?.canUndo}
          title={labels.undo}
          aria-label={labels.undo}
          onMouseDown={keepFocusMouseDown}
          onClick={() => editor?.chain().focus().undo().run()}
        >
          <UndoIcon />
        </button>
        <button
          type="button"
          className="notes-icon-btn"
          disabled={!editorState?.canRedo}
          title={labels.redo}
          aria-label={labels.redo}
          onMouseDown={keepFocusMouseDown}
          onClick={() => editor?.chain().focus().redo().run()}
        >
          <RedoIcon />
        </button>

        <span className="notes-toolbar-sep" />

        <button
          type="button"
          className="notes-icon-btn"
          data-active={textPanelOpen ? "true" : "false"}
          onMouseDown={keepFocusMouseDown}
          onClick={() => {
            onChangeLinkPanelOpen(false);
            setTextPanelOpen((prev) => !prev);
          }}
        >
          {activeHeadingBadge}
        </button>

        <button
          type="button"
          className="notes-icon-btn"
          data-active={editorState?.isBold ? "true" : "false"}
          title={labels.bold}
          aria-label={labels.bold}
          onMouseDown={keepFocusMouseDown}
          onClick={() => editor?.chain().focus().toggleBold().run()}
        >
          <BoldIcon />
        </button>
        <button
          type="button"
          className="notes-icon-btn"
          data-active={editorState?.isItalic ? "true" : "false"}
          title={labels.italic}
          aria-label={labels.italic}
          onMouseDown={keepFocusMouseDown}
          onClick={() => editor?.chain().focus().toggleItalic().run()}
        >
          <ItalicIcon />
        </button>
        <button
          type="button"
          className="notes-icon-btn"
          data-active={editorState?.isUnderline ? "true" : "false"}
          title={labels.underline}
          aria-label={labels.underline}
          onMouseDown={keepFocusMouseDown}
          onClick={() => editor?.chain().focus().toggleUnderline().run()}
        >
          <UnderlineIcon />
        </button>
        <button
          type="button"
          className="notes-icon-btn"
          data-active={editorState?.isStrike ? "true" : "false"}
          title={labels.strikethrough}
          aria-label={labels.strikethrough}
          onMouseDown={keepFocusMouseDown}
          onClick={() => editor?.chain().focus().toggleStrike().run()}
        >
          <StrikeIcon />
        </button>

        <span className="notes-toolbar-sep" />

        <button
          type="button"
          className="notes-icon-btn"
          data-active={editorState?.isTaskList ? "true" : "false"}
          title={labels.taskList}
          aria-label={labels.taskList}
          onMouseDown={keepFocusMouseDown}
          onClick={() => editor?.chain().focus().toggleTaskList().run()}
        >
          <TaskListIcon />
        </button>
        <button
          type="button"
          className="notes-icon-btn"
          data-active={editorState?.isBulletList ? "true" : "false"}
          title={labels.bulletList}
          aria-label={labels.bulletList}
          onMouseDown={keepFocusMouseDown}
          onClick={() => editor?.chain().focus().toggleBulletList().run()}
        >
          <BulletListIcon />
        </button>
        <button
          type="button"
          className="notes-icon-btn"
          data-active={editorState?.isOrderedList ? "true" : "false"}
          title={labels.numberedList}
          aria-label={labels.numberedList}
          onMouseDown={keepFocusMouseDown}
          onClick={() => editor?.chain().focus().toggleOrderedList().run()}
        >
          <OrderedListIcon />
        </button>

        {isInsideList && (
          <>
            <button
              type="button"
              className="notes-icon-btn"
              disabled={!editorState?.canOutdent}
              title={labels.outdent}
              aria-label={labels.outdent}
              onMouseDown={keepFocusMouseDown}
              onClick={handleOutdent}
            >
              <OutdentIcon />
            </button>
            <button
              type="button"
              className="notes-icon-btn"
              disabled={!editorState?.canIndent}
              title={labels.indent}
              aria-label={labels.indent}
              onMouseDown={keepFocusMouseDown}
              onClick={handleIndent}
            >
              <IndentIcon />
            </button>
          </>
        )}

        <button
          type="button"
          className="notes-icon-btn"
          data-active={editorState?.isBlockquote ? "true" : "false"}
          title={labels.blockquote}
          aria-label={labels.blockquote}
          onMouseDown={keepFocusMouseDown}
          onClick={() => editor?.chain().focus().toggleBlockquote().run()}
        >
          <QuoteIcon />
        </button>
        <button
          type="button"
          className="notes-icon-btn"
          title={labels.divider}
          aria-label={labels.divider}
          onMouseDown={keepFocusMouseDown}
          onClick={() => editor?.chain().focus().setHorizontalRule().run()}
        >
          <DividerIcon />
        </button>
        <button
          type="button"
          className="notes-icon-btn"
          data-active={editorState?.isLink || linkPanelOpen ? "true" : "false"}
          title={labels.link}
          aria-label={labels.link}
          onMouseDown={keepFocusMouseDown}
          onClick={handleToggleLinkPanel}
        >
          <LinkIcon />
        </button>

        <span className="notes-toolbar-sep" />

        <button
          type="button"
          className="notes-icon-btn"
          title={labels.image}
          aria-label={labels.image}
          onMouseDown={keepFocusMouseDown}
          onClick={() => onRequestPickImage()}
        >
          <ImageIcon />
        </button>
        <button
          type="button"
          className="notes-icon-btn"
          title={labels.document}
          aria-label={labels.document}
          onMouseDown={keepFocusMouseDown}
          onClick={() => onRequestPickDocument()}
        >
          <DocumentIcon />
        </button>
        <button
          type="button"
          className="notes-icon-btn"
          title={labels.audio}
          aria-label={labels.audio}
          onMouseDown={keepFocusMouseDown}
          onClick={() => onRequestAudioOptions()}
        >
          <MicIcon />
        </button>
      </div>
    </div>
  );
};
