import { Logger } from "@utils";
import { createNotesStore } from "@screens/Notes/services/notesStore";
import { createNotesServices } from "@screens/Notes/composition/createNotesServices";

const logger = new Logger("NotesZustand");

/**
 * Shared Zustand store instance for the Notes feature.
 */
export const useNotesStore = createNotesStore({
  createServices: createNotesServices,
  onError: (message, error) => {
    logger.error(message, error);
  },
});
