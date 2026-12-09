import { getMimeTypeFromExtension } from "@common";
import type {
  NotesAttachment,
  NotesAttachmentType,
  NotesAttachmentPreviewKind,
} from "@types";

const TEXT_EXTENSIONS = new Set([
  "txt",
  "md",
  "markdown",
  "json",
  "csv",
  "tsv",
  "log",
  "xml",
  "yaml",
  "yml",
  "ts",
  "tsx",
  "js",
  "jsx",
  "mjs",
  "cjs",
  "html",
  "htm",
  "css",
  "scss",
  "sql",
  "ini",
  "conf",
  "env",
  "py",
  "java",
  "kt",
  "swift",
  "sh",
  "bat",
  "ps1",
]);

const TEXT_MIME_TYPES = new Set([
  "application/json",
  "application/ld+json",
  "application/xml",
  "application/javascript",
  "application/x-javascript",
  "application/typescript",
  "application/x-yaml",
  "application/yaml",
  "application/csv",
  "application/sql",
]);

/**
 * Extracts the normalized lowercase extension from a filename.
 */
const getFileExtension = (name: string | null | undefined): string => {
  const fileName = (name || "").trim();
  const dotIndex = fileName.lastIndexOf(".");
  if (dotIndex === -1 || dotIndex === fileName.length - 1) return "";
  return fileName.slice(dotIndex + 1).toLowerCase();
};

/**
 * Returns a short uppercase extension/type badge label for an attachment.
 */
export const getFileExtensionLabel = (
  name: string,
  mimeType?: string | null,
): string => {
  const ext = getFileExtension(name);
  if (ext) return ext.toUpperCase().slice(0, 6);
  if (mimeType === "application/pdf") return "PDF";
  if (mimeType?.startsWith("image/")) return "IMG";
  if (mimeType?.startsWith("audio/")) return "AUDIO";
  if (mimeType?.startsWith("text/")) return "TXT";
  return "FILE";
};

/**
 * Formats byte count into a concise human-readable file size string.
 */
export const formatFileSize = (bytes: number | null | undefined): string => {
  if (typeof bytes !== "number" || !Number.isFinite(bytes) || bytes < 0) {
    return "";
  }
  if (bytes < 1024) return `${bytes} B`;
  const kb = bytes / 1024;
  if (kb < 1024) return `${kb < 10 ? kb.toFixed(1) : Math.round(kb)} KB`;
  const mb = kb / 1024;
  if (mb < 1024) return `${mb < 10 ? mb.toFixed(1) : Math.round(mb)} MB`;
  const gb = mb / 1024;
  return `${gb.toFixed(1)} GB`;
};

/**
 * Maps a MIME type into a normalized Notes attachment category.
 */
export const mapAttachmentType = (
  mimeType: string | null | undefined,
  fileName?: string,
): NotesAttachmentType => {
  const ext = getFileExtension(fileName);
  if (mimeType?.startsWith("image/")) return "image";
  if (mimeType?.startsWith("video/")) return "video";
  if (mimeType?.startsWith("audio/")) return "audio";
  if (
    mimeType === "application/pdf" ||
    mimeType?.includes("application") ||
    mimeType?.startsWith("text/") ||
    TEXT_EXTENSIONS.has(ext)
  ) {
    return "document";
  }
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

  const ext = getFileExtension(file.name);
  if (!ext) return null;

  return (
    getMimeTypeFromExtension(ext) ||
    (TEXT_EXTENSIONS.has(ext) ? "text/plain" : null)
  );
};

/**
 * Classifies how an attachment should be previewed in inline and modal viewers.
 */
export const getAttachmentPreviewKind = (
  attachment: Pick<NotesAttachment, "mimeType" | "name">,
): NotesAttachmentPreviewKind => {
  const mime = (attachment.mimeType || "").toLowerCase();
  const ext = getFileExtension(attachment.name);

  if (mime.startsWith("image/")) return "image";
  if (mime === "application/pdf" || ext === "pdf") return "pdf";
  if (mime.startsWith("audio/")) return "audio";
  if (
    mime.startsWith("text/") ||
    TEXT_MIME_TYPES.has(mime) ||
    TEXT_EXTENSIONS.has(ext)
  ) {
    return "text";
  }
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
