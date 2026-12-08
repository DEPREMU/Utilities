import { Alert } from "react-native";
import { NotesFeedbackAdapter } from "@screens/Notes/domain/contracts";

/**
 * Native `Alert.alert` feedback and confirmation adapter.
 */
export const createNativeNotesFeedback = (): NotesFeedbackAdapter => ({
  showAlert: (title, message) => {
    Alert.alert(title, message);
  },

  confirmDelete: ({ title, message, cancelLabel, confirmLabel, onConfirm }) => {
    Alert.alert(title, message, [
      { text: cancelLabel, style: "cancel" },
      {
        text: confirmLabel,
        style: "destructive",
        onPress: () => {
          void onConfirm();
        },
      },
    ]);
  },
});
