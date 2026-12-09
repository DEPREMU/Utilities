import {
  TrashIcon,
  ExpandIcon,
} from "@screens/Notes/components/editor/EditorIcons";
import {
  formatFileSize,
  getFileExtensionLabel,
} from "@screens/Notes/domain/attachments";
import { useNotesEditorNodeContext } from "@screens/Notes/components/editor/NotesEditorNodeContext";
import React, { useCallback, useEffect } from "react";
import { NodeViewWrapper, ReactNodeViewProps } from "@tiptap/react";

const getAttrString = (
  attrs: Record<string, unknown>,
  key: string,
  fallback: string = "",
): string => (typeof attrs[key] === "string" ? attrs[key] : fallback);

export const NoteAttachmentNodeView: React.FC<ReactNodeViewProps> = ({
  node,
  selected,
  updateAttributes,
  deleteNode,
}) => {
  const { attachmentsById, labels, onOpenAttachment } =
    useNotesEditorNodeContext();

  const attrs = node.attrs as Record<string, unknown>;
  const attachmentId = getAttrString(attrs, "attachmentId");
  const attachment = attachmentId ? attachmentsById[attachmentId] : undefined;

  const displayName =
    attachment?.name || getAttrString(attrs, "name", labels.document);
  const mimeType =
    attachment?.mimeType ??
    (typeof attrs.mimeType === "string" ? attrs.mimeType : null);
  const rawSize =
    attachment?.size ?? (typeof attrs.size === "number" ? attrs.size : null);
  const previewText =
    attachment?.previewText ??
    (typeof attrs.previewText === "string" ? attrs.previewText : null);
  const pageCount =
    attachment?.pageCount ??
    (typeof attrs.pageCount === "number" ? attrs.pageCount : null);
  const thumbnailUri = attachment?.thumbnailUri ?? null;
  const previewKind =
    attachment?.previewKind ||
    (attrs.kind === "pdf" ? "pdf" : attrs.kind === "text" ? "text" : "file");

  useEffect(() => {
    if (!attachment) return;
    const patch: Record<string, unknown> = {};
    if (
      attachment.previewText &&
      attachment.previewText !== attrs.previewText
    ) {
      patch.previewText = attachment.previewText;
    }
    if (
      typeof attachment.pageCount === "number" &&
      attachment.pageCount !== attrs.pageCount
    ) {
      patch.pageCount = attachment.pageCount;
    }
    if (Object.keys(patch).length > 0) {
      updateAttributes(patch);
    }
  }, [attachment, attrs.pageCount, attrs.previewText, updateAttributes]);

  const badgeLabel = getFileExtensionLabel(displayName, mimeType);
  const sizeLabel = formatFileSize(rawSize);
  const pageCountLabel =
    typeof pageCount === "number" && pageCount > 0
      ? labels.pagesLabel.replace("{{count}}", String(pageCount))
      : "";

  const metaParts = [badgeLabel, pageCountLabel, sizeLabel].filter(Boolean);
  const subtitle = metaParts.join(" · ");

  const handleOpen = useCallback(
    (event?: React.MouseEvent<HTMLElement>) => {
      event?.preventDefault();
      event?.stopPropagation();
      if (attachmentId) onOpenAttachment(attachmentId);
    },
    [attachmentId, onOpenAttachment],
  );

  const handleRemove = useCallback(
    (event: React.MouseEvent<HTMLButtonElement>) => {
      event.preventDefault();
      event.stopPropagation();
      deleteNode();
    },
    [deleteNode],
  );

  return (
    <NodeViewWrapper
      className="notes-node-card"
      data-selected={selected ? "true" : "false"}
    >
      <div className="notes-node-card-header" contentEditable={false}>
        <div className="notes-node-badge">{badgeLabel}</div>

        <div className="notes-node-card-meta">
          <span className="notes-node-card-title">{displayName}</span>
          <span className="notes-node-card-sub">
            {subtitle ||
              (attachment ? labels.openExternal : labels.attachmentMissing)}
          </span>
        </div>

        <div className="notes-node-card-actions">
          <button
            type="button"
            className="notes-icon-btn"
            onClick={handleOpen}
            title={labels.viewFullscreen}
            aria-label={labels.viewFullscreen}
          >
            <ExpandIcon />
          </button>
          <button
            type="button"
            className="notes-icon-btn"
            data-danger="true"
            onClick={handleRemove}
            title={labels.removeBlock}
            aria-label={labels.removeBlock}
          >
            <TrashIcon />
          </button>
        </div>
      </div>

      {previewKind === "pdf" && thumbnailUri && (
        <div
          className="notes-node-pdf-preview"
          contentEditable={false}
          onClick={handleOpen}
        >
          <img
            src={thumbnailUri}
            alt={displayName}
            className="notes-node-pdf-thumb"
            draggable={false}
          />
          <div className="notes-node-card-meta">
            <span className="notes-node-card-sub">{labels.openExternal}</span>
          </div>
        </div>
      )}

      {previewKind === "text" && previewText && (
        <pre
          className="notes-node-text-preview"
          contentEditable={false}
          onClick={handleOpen}
        >
          {previewText}
        </pre>
      )}
    </NodeViewWrapper>
  );
};
