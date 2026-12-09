import { ServerFetch } from "@common";
import type { NotesSyncTransferAdapter } from "@screens/Notes/domain/contracts";

const readResponseError = async (response: Response): Promise<string> => {
  try {
    const text = await response.text();
    if (!text) return `HTTP ${response.status}`;
    try {
      const parsed = JSON.parse(text) as { error?: unknown };
      if (typeof parsed.error === "string" && parsed.error) {
        return parsed.error;
      }
    } catch {
      // Ignore errors
    }
    return text.slice(0, 200);
  } catch {
    return `HTTP ${response.status}`;
  }
};

export const createNotesSyncTransfer = (): NotesSyncTransferAdapter => ({
  uploadAttachment: async ({ token, attachment }) => {
    if (!attachment.uri) {
      return { ok: false, error: "Missing attachment URI" };
    }

    const fileResponse = await fetch(attachment.uri);
    if (!fileResponse.ok) {
      return {
        ok: false,
        error: `Failed to read attachment data (${fileResponse.status})`,
      };
    }
    const blob = await fileResponse.blob();

    const formData = new FormData();
    formData.append(
      "metadata",
      JSON.stringify({
        noteId: attachment.noteId,
        attachmentId: attachment.id,
        type: attachment.type,
        name: attachment.name,
        mimeType: attachment.mimeType,
        size: attachment.size,
        durationMs: attachment.durationMs ?? null,
      }),
    );
    formData.append("file", blob, attachment.name);

    const uploadResponse = await fetch(
      `${ServerFetch.API_URL}/notes/attachments/upload`,
      {
        method: "POST",
        headers: {
          Authorization: `Bearer ${token}`,
        },
        body: formData,
      },
    );

    if (!uploadResponse.ok) {
      return {
        ok: false,
        error: await readResponseError(uploadResponse),
      };
    }

    return { ok: true };
  },

  downloadAttachment: async ({ token, deviceId, attachment }) => {
    const url = `${ServerFetch.API_URL}/notes/attachments/${encodeURIComponent(attachment.id)}?deviceId=${encodeURIComponent(deviceId)}`;
    const response = await fetch(url, {
      headers: {
        Authorization: `Bearer ${token}`,
      },
    });
    if (!response.ok) return null;

    const blob = await response.blob();
    const objectUrl = URL.createObjectURL(blob);
    return {
      uri: objectUrl,
      cleanup: () => {
        URL.revokeObjectURL(objectUrl);
      },
    };
  },
});
