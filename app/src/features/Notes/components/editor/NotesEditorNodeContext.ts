import { createContext, useContext } from "react";
import type { NotesEditorNodeContextValue } from "@screens/Notes/components/editor/editorTypes";

export const NotesEditorNodeContext =
  createContext<NotesEditorNodeContextValue | null>(null);

export const useNotesEditorNodeContext = (): NotesEditorNodeContextValue => {
  const ctx = useContext(NotesEditorNodeContext);
  if (!ctx) {
    throw new Error(
      "useNotesEditorNodeContext must be used inside NotesEditorNodeContext.Provider",
    );
  }
  return ctx;
};
