import { Share } from "react-native";
import * as Sharing from "expo-sharing";
import { NotesShareAdapter } from "@screens/Notes/domain/contracts";

/**
 * Native React Native Share and `expo-sharing` adapter.
 */
export const createNativeNotesShare = (): NotesShareAdapter => ({
  shareNoteText: async (_title, text) => {
    await Share.share({
      message: text,
    });
    return "shared";
  },

  shareAttachment: async (attachment) => {
    const canShare = await Sharing.isAvailableAsync();
    if (!canShare) return false;
    await Sharing.shareAsync(attachment.uri);
    return true;
  },
});
