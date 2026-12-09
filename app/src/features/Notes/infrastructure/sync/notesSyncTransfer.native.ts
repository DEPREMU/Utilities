import { Directory, File, Paths, UploadType } from "expo-file-system";
import type { NotesSyncTransferAdapter } from "@screens/Notes/domain/contracts";
import { sanitizeAttachmentFileName } from "@screens/Notes/domain/attachments";
import { ServerFetch } from "@common";

const TEMP_SYNC_DIR_NAME = "notes_sync_temp";

const parseUploadError = (status: number, body: string): string => {
  if (!body) return `HTTP ${status}`;
  try {
    const parsed = JSON.parse(body) as { error?: unknown };
    if (typeof parsed.error === "string" && parsed.error) {
      return parsed.error;
    }
  } catch {
    // Ignore errors
  }
  return body.slice(0, 200);
};

export const createNotesSyncTransfer = (): NotesSyncTransferAdapter => ({
  uploadAttachment: async ({ token, attachment }) => {
    if (!attachment.uri) {
      return { ok: false, error: "Missing attachment URI" };
    }

    const sourceFile = new File(attachment.uri);
    if (!sourceFile.exists) {
      return {
        ok: false,
        error: `Attachment file missing: ${attachment.name}`,
      };
    }

    const result = await sourceFile.upload(
      `${ServerFetch.API_URL}/notes/attachments/upload`,
      {
        httpMethod: "POST",
        uploadType: UploadType.MULTIPART,
        fieldName: "file",
        mimeType: attachment.mimeType || "application/octet-stream",
        headers: {
          Authorization: `Bearer ${token}`,
        },
        parameters: {
          metadata: JSON.stringify({
            noteId: attachment.noteId,
            attachmentId: attachment.id,
            type: attachment.type,
            name: attachment.name,
            mimeType: attachment.mimeType,
            size: attachment.size,
            durationMs: attachment.durationMs ?? null,
          }),
        },
      },
    );

    if (result.status < 200 || result.status >= 300) {
      return {
        ok: false,
        error: parseUploadError(result.status, result.body),
      };
    }

    return { ok: true };
  },

  downloadAttachment: async ({ token, deviceId, attachment }) => {
    const tempDir = new Directory(Paths.cache, TEMP_SYNC_DIR_NAME);
    if (!tempDir.exists) {
      tempDir.create({ idempotent: true, intermediates: true });
    }

    const safeName = sanitizeAttachmentFileName(attachment.name);
    const destination = new File(tempDir, `${attachment.id}-${safeName}`);
    const url = `${ServerFetch.API_URL}/notes/attachments/${encodeURIComponent(attachment.id)}?deviceId=${encodeURIComponent(deviceId)}`;

    try {
      const downloaded = await File.downloadFileAsync(url, destination, {
        headers: {
          Authorization: `Bearer ${token}`,
        },
        idempotent: true,
      });

      return {
        uri: downloaded.uri,
        cleanup: () => {
          try {
            if (downloaded.exists) downloaded.delete();
          } catch {
            // Ignore errors
          }
        },
      };
    } catch {
      return null;
    }
  },
});
