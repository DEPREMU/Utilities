import {
  Text,
  Button,
  Divider,
  TextInput,
  IconButton,
  ProgressBar,
} from "react-native-paper";
import { modalRef } from "@refs";
import { cloneDeep } from "lodash";
import { REPLACERS } from "@common";
import { shareAsync } from "expo-sharing";
import { useLanguage } from "@context/LanguageContext";
import { windowModule } from "@modules";
import { useVaultStore } from "@screens/Vault/services/zustand";
import { tTyped, Logger } from "@utils";
import { FlatList, View } from "react-native";
import { useRenderFileType } from "../hooks/renderFileType";
import { FolderFiles, zipFile } from "../utils";
import { useStylesVaultScreen } from "../styles/useStylesVaultScreen";
import React, { useCallback, useEffect, useMemo, useState } from "react";

const logger = new Logger("FeaturesCompression");

const getFileSelectionKey = (item: FolderFiles[number]) => {
  return item.originalUri || item.uri;
};

const CompressionScreen: React.FC = () => {
  const { t } = useLanguage();
  const folders = useVaultStore((s) => s.folders);
  const { styles } = useStylesVaultScreen();
  const filesSelected = useVaultStore((s) => s.filesSelected);
  const currentFolderId = useVaultStore((s) => s.currentFolderId);
  const setFilesSelected = useVaultStore((s) => s.setFilesSelected);
  const renderFileType = useRenderFileType();

  const [progress, setProgress] = useState(0);
  const [excludedKeys, setExcludedKeys] = useState<string[]>([]);

  const files: FolderFiles = useMemo(() => {
    const excludedSet = new Set(excludedKeys);

    if (filesSelected.selecting) {
      const selectedFolders = filesSelected.files;
      const selected = Object.values(selectedFolders)
        .map((f) => Object.keys(f))
        .flat();

      const folderFiles = selected.map((fileUri) => {
        if (excludedSet.has(fileUri)) return null;

        const folderId = Object.keys(selectedFolders).find((fid) =>
          Object.prototype.hasOwnProperty.call(selectedFolders[fid], fileUri),
        );

        if (!folderId) return null;

        const filesInFolder = folders[folderId];
        if (!filesInFolder || filesInFolder === "locked") return null;

        const file = filesInFolder.find(
          (f) => getFileSelectionKey(f) === fileUri,
        );
        return file || null;
      });

      return folderFiles.filter((f): f is FolderFiles[number] => f !== null);
    }

    const filesInFolder = folders[currentFolderId];
    if (!filesInFolder || filesInFolder === "locked") return [];

    return filesInFolder.filter(
      (file) => !excludedSet.has(getFileSelectionKey(file)),
    );
  }, [currentFolderId, excludedKeys, filesSelected, folders]);

  const handlePressZip = useCallback(async () => {
    const fileUris = files.map((f) => f.uri);
    if (!fileUris.length) return;

    const folderId = currentFolderId;

    const password = await new Promise<string>((resolve) => {
      let pass = "";

      modalRef.openModal?.(
        tTyped("auth.passwordPlaceholder"),
        <View style={styles.modalContainer}>
          <Text style={styles.modalText}>
            {tTyped("vault.modal.enterPasswordZipMessage")}
          </Text>

          <TextInput
            secureTextEntry
            style={styles.modalTextInput}
            label={tTyped("auth.passwordPlaceholder")}
            onChangeText={(text) => (pass = text)}
            defaultValue=""
          />
        </View>,
        <>
          <Button
            mode="contained"
            onPress={() => {
              resolve(pass);
              modalRef.closeModal?.();
            }}
          >
            {t("common.confirm")}
          </Button>
          <Button
            mode="text"
            onPress={() => {
              resolve("");
              modalRef.closeModal?.();
            }}
          >
            {t("labels.cancel")}
          </Button>
        </>,
        () => resolve(""),
      );
    });

    let pathZip;

    if (REPLACERS.isWeb) {
      const path = await windowModule.file.askPath();
      if (!path) return;

      pathZip = await windowModule.file.zip(
        fileUris,
        { path, folderName: folderId },
        password || undefined,
        (progressPercent) => {
          setProgress(progressPercent / 100);
        },
        (error) => {
          logger.error("Error zipping folder:", error);
        },
      );
    } else {
      pathZip = await zipFile(
        fileUris,
        setProgress,
        password || undefined,
        async (pathZip, deleteTempFile) => {
          try {
            await shareAsync(pathZip, {
              mimeType: "application/zip",
            });
            deleteTempFile();
          } catch (error) {
            logger.error("Error sharing zip file:", error);
          }
        },
      );
    }

    setProgress(1);
    modalRef.openModal?.(
      tTyped("common.success"),
      <View style={styles.modalContainer}>
        <Text style={styles.modalText}>
          {tTyped("vault.modal.compressionSuccessMessage", { path: pathZip })}
        </Text>
      </View>,
      <Button mode="contained" onPress={() => modalRef.closeModal?.()}>
        {t("labels.continue")}
      </Button>,
    );
  }, [currentFolderId, files, t, styles]);

  const deleteFile = useCallback(
    async (item: FolderFiles[0]) => {
      modalRef.openModal?.(
        tTyped("labels.remove"),
        <View style={styles.modalContainer}>
          <Text style={styles.modalText}>
            {tTyped("vault.modal.deleteMessage", { name: item.name })}
          </Text>
        </View>,
        <>
          <Button mode="outlined" onPress={() => modalRef.closeModal?.()}>
            {tTyped("labels.cancel")}
          </Button>

          <Button
            mode="contained"
            onPress={() => {
              const key = getFileSelectionKey(item);
              setExcludedKeys((prev) =>
                prev.includes(key) ? prev : [...prev, key],
              );

              setFilesSelected((prev) => {
                if (!prev.selecting) return prev;
                const updated = cloneDeep(prev);
                for (const fid of Object.keys(updated.files)) {
                  if (updated.files[fid]?.[key]) {
                    delete updated.files[fid][key];
                    if (!Object.keys(updated.files[fid]).length) {
                      delete updated.files[fid];
                    }
                  }
                }
                if (!Object.keys(updated.files).length) {
                  updated.selecting = false;
                }
                return updated;
              });

              modalRef.closeModal?.();
            }}
          >
            {tTyped("labels.continue")}
          </Button>
        </>,
        () => modalRef.closeModal?.(),
      );
    },
    [setFilesSelected, styles.modalText, styles.modalContainer],
  );

  const renderItem = useCallback(
    ({ item }: { item: FolderFiles[0] }) => (
      <View style={styles.modalInfoRow}>
        {renderFileType(item.mimeType, item.uri)}

        <Text style={styles.fileName} numberOfLines={1}>
          {item.name}
        </Text>

        <IconButton icon="delete" onPress={() => deleteFile(item)} />
      </View>
    ),
    [styles, deleteFile, renderFileType],
  );

  const keyExtractor = useCallback(
    (_item: FolderFiles[0], i: number) => String(i),
    [],
  );

  useEffect(() => {
    setExcludedKeys([]);
  }, [currentFolderId]);

  useEffect(() => {
    if (!filesSelected.selecting) return;

    const selectedKeys = new Set(
      Object.values(filesSelected.files).flatMap((map) => Object.keys(map)),
    );
    setExcludedKeys((prev) => {
      const next = prev.filter((key) => !selectedKeys.has(key));
      return next.length === prev.length ? prev : next;
    });
  }, [filesSelected]);

  return (
    <View style={styles.container}>
      <FlatList
        data={files}
        style={styles.scrollViewContainer}
        renderItem={renderItem}
        keyExtractor={keyExtractor}
        contentContainerStyle={styles.scrollViewContentContainer}
      />

      <Divider style={styles.divider} />

      <ProgressBar progress={progress} style={styles.progressBar} />

      <Button mode="contained" onPress={handlePressZip}>
        {t("common.compress")}
      </Button>
    </View>
  );
};

export default CompressionScreen;
