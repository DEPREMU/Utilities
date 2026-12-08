import { getMimeTypeFromExtension } from "@common";
import type { NotesAttachment, NotesAttachmentType } from "@types";
import type { AttachmentPreviewKind } from "@screens/Notes/domain/models";

/**
 * Maps a MIME type into a normalized Notes attachment category.
 */
export const mapAttachmentType = (
  mimeType: string | null | undefined,
): NotesAttachmentType => {
  if (!mimeType) return "other";
  if (mimeType.startsWith("image/")) return "image";
  if (mimeType.startsWith("video/")) return "video";
  if (mimeType.startsWith("audio/")) return "audio";
  if (mimeType.includes("application")) return "document";
  return "other";
};

/**
 * Resolves a MIME type from explicit metadata or filename extension using shared MIME mappings.
 */
export const resolveMimeTypeFromFile = (file: {
  name?: string;
  mimeType?: string | null;
}): string | null => {
  if (file.mimeType) return file.mimeType;

  const fileName = (file.name || "").trim();
  const dotIndex = fileName.lastIndexOf(".");
  if (dotIndex === -1 || dotIndex === fileName.length - 1) return null;

  return getMimeTypeFromExtension(fileName.slice(dotIndex + 1));
};

/**
 * Classifies how an attachment should be previewed in inline and modal viewers.
 */
export const getAttachmentPreviewKind = (
  attachment: Pick<NotesAttachment, "mimeType">,
): AttachmentPreviewKind => {
  if (attachment.mimeType?.startsWith("image/")) return "image";
  if (attachment.mimeType === "application/pdf") return "pdf";
  if (attachment.mimeType?.startsWith("audio/")) return "audio";
  return "file";
};

/**
 * Formats an integer or fractional duration in seconds as `MM:SS`.
 */
export const formatAudioTime = (seconds: number): string => {
  const safeSeconds = Math.max(0, seconds);
  const mins = Math.floor(safeSeconds / 60)
    .toString()
    .padStart(2, "0");
  const secs = Math.floor(safeSeconds % 60)
    .toString()
    .padStart(2, "0");
  return `${mins}:${secs}`;
};

/**
 * Maps a recorded audio MIME type to its preferred file extension.
 */
export const resolveAudioExtensionFromMime = (mimeType: string): string => {
  const normalized = mimeType.toLowerCase();
  if (normalized.includes("ogg")) return "ogg";
  if (normalized.includes("mp4") || normalized.includes("m4a")) return "m4a";
  if (normalized.includes("wav")) return "wav";
  if (normalized.includes("mpeg") || normalized.includes("mp3")) return "mp3";
  return "webm";
};

/**
 * Replaces unsafe filename characters for filesystem-backed attachment paths.
 */
export const sanitizeAttachmentFileName = (name: string): string =>
  name.replace(/[^a-zA-Z0-9._-]/g, "_");
