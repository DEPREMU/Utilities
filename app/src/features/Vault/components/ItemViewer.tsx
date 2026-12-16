import {
  useVaultStore,
  normalizeVaultUri,
} from "@screens/Vault/services/zustand";
import bytes from "bytes";
import { tTyped } from "@utils";
import { modalRef } from "@refs";
import { FolderFiles } from "@types";
import React, { useCallback, useMemo } from "react";
import { inspectVaultTextFile } from "../utils";
import { useStylesVaultScreen } from "../styles/useStylesVaultScreen";
import { Image, Pressable, View } from "react-native";
import { ModalData, OnLongPress } from "../screens/VaultViewer";
import { Button, List, ProgressBar, Text } from "react-native-paper";

const MAX_SAFE_TEXT_BYTES = 5 * 1024 * 1024;

interface ItemViewerProps {
  item: FolderFiles[number];
  setRenderModal: React.Dispatch<React.SetStateAction<ModalData>>;
  onLongPress: OnLongPress;
}

const getFileSelectionKey = (item: FolderFiles[number]) => {
  return item.originalUri || item.uri;
};

const ItemViewer: React.FC<ItemViewerProps> = ({
  item,
  onLongPress,
  setRenderModal,
}) => {
  const { styles, colors } = useStylesVaultScreen();
  const selectFile = useVaultStore((s) => s.selectFile);

  const fileKey = getFileSelectionKey(item);
  const normalizedKey = normalizeVaultUri(fileKey);
  const isSelecting = useVaultStore((s) => !!s.filesSelected.selecting);
  const isSelected = useVaultStore(
    (s) => !!s.filesSelected.files[s.currentFolderId]?.[fileKey],
  );
  const decryptProgress = useVaultStore(
    (s) => s.filesDecrypting[normalizedKey],
  );

  const onPress = useCallback(() => {
    if (item.decrypting) return;

    if (isSelecting || isSelected) {
      selectFile(item);
      return;
    }

    if (item.decryptError) {
      useVaultStore.getState().retryFailedFile(item);
      return;
    }

    const typeMain = useVaultStore
      .getState()
      .getTypeModalData(item.mimeType || "none");

    if (typeMain) {
      setRenderModal({
        item,
        show: true,
        type: typeMain,
      });
      return;
    }

    const openEditorAfterInspection = async () => {
      const inspection = await inspectVaultTextFile(item.uri);
      if (!inspection) {
        modalRef.openSnackBar?.(tTyped("vault.textEditor.readError"));
        return;
      }

      const isTooLarge = inspection.size > MAX_SAFE_TEXT_BYTES;
      if (!isTooLarge && !inspection.isBinary) {
        setRenderModal({
          item,
          show: true,
          type: "text",
        });
        return;
      }

      const details = [
        isTooLarge ? bytes(inspection.size) : null,
        inspection.isBinary ? tTyped("vault.textEditor.binaryReason") : null,
      ]
        .filter(Boolean)
        .join(", ");

      modalRef.openModal?.(
        tTyped("vault.textEditor.warningTitle"),
        tTyped("vault.textEditor.largeOrBinaryWarning", {
          name: item.name,
          details,
        }),
        <>
          <Button mode="outlined" onPress={() => modalRef.closeModal?.()}>
            {tTyped("labels.cancel")}
          </Button>
          <Button
            mode="contained"
            onPress={() => {
              modalRef.closeModal?.();
              setRenderModal({
                item,
                show: true,
                type: "text",
              });
            }}
          >
            {tTyped("labels.continue")}
          </Button>
        </>,
      );
    };

    modalRef.openModal?.(
      tTyped("vault.textEditor.openPromptTitle"),
      tTyped("vault.textEditor.openPromptMessage", { name: item.name }),
      <>
        <Button mode="outlined" onPress={() => modalRef.closeModal?.()}>
          {tTyped("common.no")}
        </Button>
        <Button
          mode="contained"
          onPress={() => {
            modalRef.closeModal?.();
            void openEditorAfterInspection();
          }}
        >
          {tTyped("common.yes")}
        </Button>
      </>,
    );
  }, [item, isSelecting, isSelected, selectFile, setRenderModal]);

  const borderStyles = useMemo(
    () => [
      item.decryptError ? styles.fileItemError : {},
      isSelected ? styles.fileItemSelected : {},
    ],
    [
      isSelected,
      item.decryptError,
      styles.fileItemError,
      styles.fileItemSelected,
    ],
  );

  const renderedItem = useMemo(() => {
    const type = useVaultStore
      .getState()
      .getTypeModalData(item.mimeType || "none");
    let icon: "image" | "video" | "music" | "file" = "file";

    if (type === "image") {
      if (!item.decrypting && !item.decryptError && item.uri)
        return (
          <Image
            style={[styles.fileItem, ...borderStyles]}
            source={{ uri: item.uri }}
          />
        );

      icon = "image";
    }

    if (type === "video") {
      if (item.previewUri)
        return (
          <Image
            style={[styles.fileItem, ...borderStyles]}
            source={{ uri: item.previewUri }}
          />
        );

      icon = "video";
    }

    if (type === "audio") icon = "music";

    return (
      <>
        <List.Icon style={styles.iconLeft} icon={icon} />

        <Text style={styles.fileName} numberOfLines={1}>
          {item.name}
        </Text>
      </>
    );
  }, [item, styles, borderStyles]);

  return (
    <View style={styles.fileItemContainer}>
      <Pressable
        style={[styles.fileItem, ...borderStyles]}
        onPress={onPress}
        onLongPress={(event) => onLongPress(event, item)}
        delayLongPress={300}
      >
        {renderedItem}
      </Pressable>

      {item.decrypting && (
        <View style={styles.decryptProgressBarContainer}>
          <ProgressBar
            color={colors.primary}
            style={styles.decryptProgressBar}
            progress={Math.min(1, Math.max(0, (decryptProgress ?? 0) / 100))}
          />
        </View>
      )}
    </View>
  );
};

export default ItemViewer;
