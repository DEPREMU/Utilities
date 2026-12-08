import * as DocumentPicker from "expo-document-picker";
import { NotesFilePickerAdapter } from "@screens/Notes/domain/contracts";
import { resolveMimeTypeFromFile } from "@screens/Notes/domain/attachments";

const PICKER_MIME_FILTERS: Record<"image" | "audio" | "document", string[]> = {
  image: ["image/*"],
  audio: ["audio/*"],
  document: ["*/*"],
};

/**
 * Expo DocumentPicker adapter for importing images, audio files, and documents into Notes.
 */
export const createExpoDocumentFilePicker = (): NotesFilePickerAdapter => ({
  pickAttachment: async (category) => {
    const pick = await DocumentPicker.getDocumentAsync({
      copyToCacheDirectory: true,
      multiple: false,
      type: PICKER_MIME_FILTERS[category],
    });

    if (pick.canceled) return null;

    const file = pick.assets?.[0];
    if (!file?.uri || !file.name) return null;

    const mimeType = resolveMimeTypeFromFile({
      name: file.name,
      mimeType: file.mimeType,
    });

    return {
      mimeType,
      uri: file.uri,
      name: file.name,
      size: file.size || null,
    };
  },
});
