import {
  ImageIcon,
  TrashIcon,
  ExpandIcon,
  AlignLeftIcon,
  AlignRightIcon,
  AlignCenterIcon,
} from "@screens/Notes/components/editor/EditorIcons";
import { useNotesEditorNodeContext } from "@screens/Notes/components/editor/NotesEditorNodeContext";
import React, { useCallback, useState } from "react";
import { NodeViewWrapper, ReactNodeViewProps } from "@tiptap/react";
import { NotesImageAlign, NotesImageWidthPreset } from "@types";

const WIDTH_PRESETS: readonly NotesImageWidthPreset[] = [50, 75, 100];

const getAttrString = (
  attrs: Record<string, unknown>,
  key: string,
  fallback: string = "",
): string => (typeof attrs[key] === "string" ? attrs[key] : fallback);

export const NoteImageNodeView: React.FC<ReactNodeViewProps> = ({
  node,
  selected,
  deleteNode,
  updateAttributes,
}) => {
  const { attachmentsById, labels, onOpenAttachment, onRequestReplaceImage } =
    useNotesEditorNodeContext();

  const [hasLoadError, setHasLoadError] = useState(false);

  const attrs = node.attrs as Record<string, unknown>;
  const attachmentId = getAttrString(attrs, "attachmentId");
  const fallbackSrc = getAttrString(attrs, "src");
  const name = getAttrString(attrs, "name");
  const caption = getAttrString(attrs, "caption");

  const widthPercent: NotesImageWidthPreset =
    attrs.widthPercent === 50 || attrs.widthPercent === 75
      ? attrs.widthPercent
      : 100;

  const align: NotesImageAlign =
    attrs.align === "left" || attrs.align === "right" ? attrs.align : "center";

  const attachment = attachmentId ? attachmentsById[attachmentId] : undefined;
  const imageSrc = attachment?.displayUri || fallbackSrc;

  const handleSelectWidth = useCallback(
    (nextWidth: NotesImageWidthPreset) => {
      updateAttributes({ widthPercent: nextWidth });
    },
    [updateAttributes],
  );

  const handleSelectAlign = useCallback(
    (nextAlign: NotesImageAlign) => {
      updateAttributes({ align: nextAlign });
    },
    [updateAttributes],
  );

  const handleCaptionChange = useCallback(
    (event: React.ChangeEvent<HTMLInputElement>) => {
      updateAttributes({ caption: event.target.value });
    },
    [updateAttributes],
  );

  const handleOpenPreview = useCallback(() => {
    if (attachmentId) {
      onOpenAttachment(attachmentId);
    }
  }, [attachmentId, onOpenAttachment]);

  const handleReplace = useCallback(() => {
    if (attachmentId) {
      onRequestReplaceImage(attachmentId);
    }
  }, [attachmentId, onRequestReplaceImage]);

  const stopProseMirrorMouseDown = useCallback(
    (event: React.MouseEvent<HTMLButtonElement>) => {
      event.preventDefault();
      event.stopPropagation();
    },
    [],
  );

  const widthLabelMap: Record<NotesImageWidthPreset, string> = {
    50: labels.imageWidthSmall,
    75: labels.imageWidthMedium,
    100: labels.imageWidthFull,
  };

  return (
    <NodeViewWrapper
      className="notes-node-image-wrapper"
      data-align={align}
      data-width={String(widthPercent)}
      data-selected={selected ? "true" : "false"}
    >
      <div className="notes-node-image-frame" contentEditable={false}>
        {imageSrc && !hasLoadError ? (
          <img
            src={imageSrc}
            alt={caption || name || labels.image}
            className="notes-node-image-img"
            onClick={handleOpenPreview}
            onError={() => setHasLoadError(true)}
            draggable={false}
          />
        ) : (
          <div className="notes-node-image-placeholder">
            <ImageIcon />
            <span>
              {attachment ? labels.attachmentLoading : labels.attachmentMissing}
            </span>
          </div>
        )}
      </div>

      {selected && (
        <div className="notes-node-image-controls" contentEditable={false}>
          {WIDTH_PRESETS.map((preset) => (
            <button
              key={preset}
              type="button"
              className="notes-icon-btn"
              data-active={widthPercent === preset ? "true" : "false"}
              onMouseDown={stopProseMirrorMouseDown}
              onClick={() => handleSelectWidth(preset)}
            >
              {widthLabelMap[preset]}
            </button>
          ))}

          <span className="notes-toolbar-sep" />

          <button
            type="button"
            className="notes-icon-btn"
            data-active={align === "left" ? "true" : "false"}
            aria-label={labels.alignLeft}
            onMouseDown={stopProseMirrorMouseDown}
            onClick={() => handleSelectAlign("left")}
          >
            <AlignLeftIcon />
          </button>
          <button
            type="button"
            className="notes-icon-btn"
            data-active={align === "center" ? "true" : "false"}
            aria-label={labels.alignCenter}
            onMouseDown={stopProseMirrorMouseDown}
            onClick={() => handleSelectAlign("center")}
          >
            <AlignCenterIcon />
          </button>
          <button
            type="button"
            className="notes-icon-btn"
            data-active={align === "right" ? "true" : "false"}
            aria-label={labels.alignRight}
            onMouseDown={stopProseMirrorMouseDown}
            onClick={() => handleSelectAlign("right")}
          >
            <AlignRightIcon />
          </button>

          <span className="notes-toolbar-sep" />

          {attachmentId && (
            <>
              <button
                type="button"
                className="notes-icon-btn"
                onMouseDown={stopProseMirrorMouseDown}
                onClick={handleOpenPreview}
                title={labels.viewFullscreen}
              >
                <ExpandIcon />
              </button>
              <button
                type="button"
                className="notes-icon-btn"
                onMouseDown={stopProseMirrorMouseDown}
                onClick={handleReplace}
              >
                {labels.replaceImage}
              </button>
            </>
          )}

          <button
            type="button"
            className="notes-icon-btn"
            data-danger="true"
            aria-label={labels.removeBlock}
            onMouseDown={stopProseMirrorMouseDown}
            onClick={() => deleteNode()}
          >
            <TrashIcon />
          </button>
        </div>
      )}

      {(selected || caption.length > 0) && (
        <input
          type="text"
          value={caption}
          onChange={handleCaptionChange}
          placeholder={labels.imageCaptionPlaceholder}
          className="notes-node-caption-input"
          aria-label={labels.imageCaptionPlaceholder}
        />
      )}
    </NodeViewWrapper>
  );
};
