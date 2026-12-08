import Button from "@components/Button/screens";
import { tTyped } from "@utils";
import { modalRef } from "@refs";
import { ScrollView } from "react-native";
import { useLanguage } from "@context/LanguageContext";
import { Text, TextInput } from "react-native-paper";
import useStylesNotesScreen from "@screens/Notes/styles/useStylesNotesScreen";
import { NotesFeedbackAdapter } from "@screens/Notes/domain/contracts";
import { useCallback, useState } from "react";
import { NotesFolder, NotesSettings } from "@types";

type UseNotesListModalsParams = {
  folders: NotesFolder[];
  settings: NotesSettings;
  hasOwnPassword: boolean;
  feedbackAdapter: NotesFeedbackAdapter;
  bulkMove: (folderId: string | null) => Promise<void>;
  bulkDelete: () => Promise<string[]>;
  createFolder: (name: string) => Promise<boolean>;
  resetSelection: () => void;
  setNotesPassword: (password: string) => void;
  validateUnlockPassword: (password: string) => boolean;
};

/**
 * Coordinates modal dialogs and confirmation prompts for the Notes list screen.
 */
export const useNotesListModals = ({
  folders,
  settings,
  hasOwnPassword,
  feedbackAdapter,
  bulkMove,
  bulkDelete,
  createFolder,
  resetSelection,
  setNotesPassword,
  validateUnlockPassword,
}: UseNotesListModalsParams) => {
  const { styles } = useStylesNotesScreen();
  const { t } = useLanguage();
  const [isTextPromptOpen, setIsTextPromptOpen] = useState<boolean>(false);

  const openCreateFolderModal = useCallback(() => {
    let folderName = "";

    const handleClose = () => {
      setIsTextPromptOpen(false);
      modalRef.closeModal?.();
    };

    setIsTextPromptOpen(true);
    modalRef.openModal?.(
      t("notes.createFolderTitle"),
      <TextInput
        mode="outlined"
        placeholder={t("notes.folderNamePlaceholder")}
        onChangeText={(value) => {
          folderName = value;
        }}
      />,
      <>
        <Button label={tTyped("labels.cancel")} handlePress={handleClose} />
        <Button
          label={tTyped("notes.create")}
          handlePress={async () => {
            const success = await createFolder(folderName);
            if (!success) return;
            handleClose();
          }}
        />
      </>,
      () => {
        setIsTextPromptOpen(false);
      },
    );
  }, [createFolder, t]);

  const openUnlockModal = useCallback(
    (onUnlocked: () => void) => {
      let password = "";

      const handleClose = () => {
        setIsTextPromptOpen(false);
        modalRef.closeModal?.();
      };

      setIsTextPromptOpen(true);
      modalRef.openModal?.(
        t("notes.unlockTitle"),
        <>
          <Text style={styles.modalSubtitle}>
            {!hasOwnPassword
              ? t("notes.createPasswordDescription")
              : t("notes.typePasswordDescription")}
          </Text>
          <TextInput
            mode="outlined"
            secureTextEntry
            placeholder={t("notes.passwordPlaceholder")}
            onChangeText={(value) => {
              password = value;
            }}
          />
        </>,
        <>
          <Button label={tTyped("labels.cancel")} handlePress={handleClose} />
          <Button
            label={tTyped("notes.continue")}
            handlePress={() => {
              const trimmedPassword = password.trim();
              if (!trimmedPassword) return;

              if (!hasOwnPassword && !settings.useVaultPassword) {
                setNotesPassword(trimmedPassword);
                resetSelection();
                onUnlocked();
                handleClose();
                return;
              }

              const success = validateUnlockPassword(trimmedPassword);
              if (!success) {
                feedbackAdapter.showAlert(
                  tTyped("notes.invalidPasswordTitle"),
                  tTyped("notes.invalidPasswordMessage"),
                );
                return;
              }

              resetSelection();
              onUnlocked();
              handleClose();
            }}
          />
        </>,
        () => {
          setIsTextPromptOpen(false);
        },
      );
    },
    [
      t,
      hasOwnPassword,
      feedbackAdapter,
      resetSelection,
      setNotesPassword,
      styles.modalSubtitle,
      validateUnlockPassword,
      settings.useVaultPassword,
    ],
  );

  const openMoveNotesModal = useCallback(() => {
    const handleClose = () => {
      modalRef.closeModal?.();
    };

    const handleSelectFolder = (folderId: string | null) => {
      void bulkMove(folderId);
      handleClose();
    };

    modalRef.openModal?.(
      tTyped("notes.moveNotesTitle"),
      <ScrollView
        style={styles.moveFoldersScroll}
        contentContainerStyle={styles.hiddenListContent}
      >
        <Button
          label={tTyped("notes.allShort")}
          handlePress={() => handleSelectFolder(null)}
        />

        {folders.map((folder) => (
          <Button
            key={folder.id}
            label={folder.name}
            handlePress={() => handleSelectFolder(folder.id)}
          />
        ))}
      </ScrollView>,
      <Button label={tTyped("labels.cancel")} handlePress={handleClose} />,
    );
  }, [bulkMove, folders, styles.hiddenListContent, styles.moveFoldersScroll]);

  const confirmDeleteSelected = useCallback(
    (selectedCount: number) => {
      feedbackAdapter.confirmDelete({
        title: tTyped("notes.deleteNotesTitle"),
        message: tTyped("notes.deleteSelectedMessage", {
          count: selectedCount.toString(),
        }),
        cancelLabel: tTyped("labels.cancel"),
        confirmLabel: tTyped("common.delete"),
        onConfirm: async () => {
          await bulkDelete();
        },
      });
    },
    [bulkDelete, feedbackAdapter],
  );

  return {
    openUnlockModal,
    isTextPromptOpen,
    openMoveNotesModal,
    openCreateFolderModal,
    confirmDeleteSelected,
  };
};
