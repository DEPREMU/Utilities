import {
  formatFileSize,
  formatAudioTime,
} from "@screens/Notes/domain/attachments";
import {
  PlayIcon,
  PauseIcon,
  TrashIcon,
  ExpandIcon,
} from "@screens/Notes/components/editor/EditorIcons";
import { useNotesEditorNodeContext } from "@screens/Notes/components/editor/NotesEditorNodeContext";
import { NodeViewWrapper, ReactNodeViewProps } from "@tiptap/react";
import React, { useCallback, useEffect, useRef } from "react";

const getAttrString = (
  attrs: Record<string, unknown>,
  key: string,
  fallback: string = "",
): string => (typeof attrs[key] === "string" ? attrs[key] : fallback);

export const NoteAudioNodeView: React.FC<ReactNodeViewProps> = ({
  node,
  selected,
  deleteNode,
}) => {
  const {
    labels,
    audioState,
    attachmentsById,
    onToggleAudio,
    onOpenAttachment,
  } = useNotesEditorNodeContext();
  const progressTrackRef = useRef<HTMLDivElement | null>(null);

  const attrs = node.attrs as Record<string, unknown>;
  const attachmentId = getAttrString(attrs, "attachmentId");
  const attachment = attachmentId ? attachmentsById[attachmentId] : undefined;

  const displayName =
    attachment?.name || getAttrString(attrs, "name", labels.audio);
  const rawSize =
    attachment?.size ?? (typeof attrs.size === "number" ? attrs.size : null);
  const sizeLabel = formatFileSize(rawSize);
  const fallbackDurationSec =
    typeof attrs.durationMs === "number" ? attrs.durationMs / 1000 : 0;

  const isActive = audioState.activeId === attachmentId;
  const isPlaying = isActive && audioState.playing;
  const currentTime = isActive ? audioState.currentTime : 0;
  const totalDuration =
    isActive && audioState.duration > 0
      ? audioState.duration
      : fallbackDurationSec;
  const progressPercent =
    totalDuration > 0
      ? Math.min(100, Math.max(0, (currentTime / totalDuration) * 100))
      : 0;

  useEffect(() => {
    progressTrackRef.current?.style.setProperty(
      "--audio-progress",
      `${progressPercent.toFixed(1)}%`,
    );
  }, [progressPercent]);

  const timeSummary = `${formatAudioTime(currentTime)} / ${formatAudioTime(totalDuration)}`;
  const subtitle = sizeLabel ? `${timeSummary} · ${sizeLabel}` : timeSummary;

  const handleTogglePlay = useCallback(
    (event: React.MouseEvent<HTMLButtonElement>) => {
      event.preventDefault();
      event.stopPropagation();
      if (attachmentId) onToggleAudio(attachmentId);
    },
    [attachmentId, onToggleAudio],
  );

  const handleOpen = useCallback(
    (event: React.MouseEvent<HTMLButtonElement>) => {
      event.preventDefault();
      event.stopPropagation();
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
        <button
          type="button"
          className="notes-audio-play-btn"
          onClick={handleTogglePlay}
          aria-label={displayName}
        >
          {isPlaying ? <PauseIcon /> : <PlayIcon />}
        </button>

        <div className="notes-node-card-meta">
          <span className="notes-node-card-title">{displayName}</span>
          <span className="notes-node-card-sub">{subtitle}</span>
          <div ref={progressTrackRef} className="notes-audio-progress-track">
            <div className="notes-audio-progress-fill" />
          </div>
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
    </NodeViewWrapper>
  );
};
