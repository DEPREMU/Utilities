import { Directory, File, Paths } from "expo-file-system";
import { NotesAttachmentStorage } from "@screens/Notes/domain/contracts";
import { sanitizeAttachmentFileName } from "@screens/Notes/domain/attachments";

const NOTES_DIRECTORY_NAME = "notes";

const ensureDirectory = (directory: Directory): void => {
  if (!directory.exists) {
    directory.create({
      idempotent: true,
      intermediates: true,
    });
  }
};

const deleteNativeFileIfExists = (uri: string): void => {
  if (!uri) return;

  try {
    const file = new File(uri);
    if (file.exists) file.delete();
  } catch {
    // Ignore errors
  }
};

/**
 * Native filesystem adapter storing note attachments under `Paths.document/notes/<noteId>/`.
 */
export const createNativeAttachmentStorage = (): NotesAttachmentStorage => ({
  initialize: () => {
    ensureDirectory(new Directory(Paths.document, NOTES_DIRECTORY_NAME));
  },

  save: async (noteId, attachmentId, name, sourceUri) => {
    ensureDirectory(new Directory(Paths.document, NOTES_DIRECTORY_NAME));

    const noteDirectory = new Directory(
      Paths.document,
      NOTES_DIRECTORY_NAME,
      noteId,
    );
    ensureDirectory(noteDirectory);

    const safeName = sanitizeAttachmentFileName(name);
    const destination = new File(noteDirectory, `${attachmentId}-${safeName}`);
    const source = new File(sourceUri);
    source.copy(destination);

    return {
      storedUri: destination.uri,
      displayUri: destination.uri,
    };
  },

  resolveDisplayUri: async (storedUri) => storedUri,

  removeMany: async (attachments) => {
    attachments.forEach((item) => deleteNativeFileIfExists(item.uri));
  },
});
