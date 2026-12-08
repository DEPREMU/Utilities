import Button from "@components/Button/screens";
import { modalRef } from "@refs";
import { NotesFeedbackAdapter } from "@screens/Notes/domain/contracts";

/**
 * Web/Electron `modalRef` snackbar and confirmation modal adapter.
 */
export const createWebNotesFeedback = (): NotesFeedbackAdapter => ({
  showAlert: (title, message) => {
    modalRef.openSnackBar?.(message || title);
  },

  confirmDelete: ({ title, message, cancelLabel, confirmLabel, onConfirm }) => {
    modalRef.openModal?.(
      title,
      message,
      <>
        <Button
          label={cancelLabel}
          handlePress={() => modalRef.closeModal?.()}
        />
        <Button
          label={confirmLabel}
          handlePress={() => {
            modalRef.closeModal?.();
            void onConfirm();
          }}
        />
      </>,
    );
  },
});
