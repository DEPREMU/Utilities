import * as Sharing from "expo-sharing";
import * as Clipboard from "expo-clipboard";
import { NotesShareAdapter } from "@screens/Notes/domain/contracts";

/**
 * Web/Electron sharing adapter using `navigator.share` with clipboard and `<a download>` fallbacks.
 */
export const createWebNotesShare = (): NotesShareAdapter => ({
  shareNoteText: async (title, text) => {
    if (
      typeof navigator !== "undefined" &&
      typeof navigator.share === "function"
    ) {
      try {
        await navigator.share({
          title,
          text,
        });
        return "shared";
      } catch {
        // Ignore errors
      }
    }

    await Clipboard.setStringAsync(text);
    return "copied";
  },

  shareAttachment: async (attachment) => {
    const canShare = await Sharing.isAvailableAsync();
    if (canShare) {
      await Sharing.shareAsync(attachment.uri);
      return true;
    }

    if (typeof document !== "undefined") {
      const anchor = document.createElement("a");
      anchor.href = attachment.uri;
      anchor.download = attachment.name;
      document.body.appendChild(anchor);
      anchor.click();
      document.body.removeChild(anchor);
      return true;
    }

    return false;
  },
});
