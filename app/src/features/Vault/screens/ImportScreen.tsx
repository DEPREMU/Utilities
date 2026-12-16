import {
  List,
  Text,
  Button,
  TextInput,
  IconButton,
  ProgressBar,
} from "react-native-paper";
import { modalRef } from "@refs";
import { useLanguage } from "@context/LanguageContext";
import { useVaultStore } from "@screens/Vault/services/zustand";
import { View, FlatList } from "react-native";
import { memoDeep, tTyped } from "@utils";
import { useRenderFileType } from "../hooks/renderFileType";
import React, { useCallback } from "react";
import { useStylesVaultScreen } from "../styles/useStylesVaultScreen";
import { PickedFile, DownloadableMimeType } from "@types";

interface ImportFileItemProps {
  file: PickedFile;
  onRemove: (file: PickedFile) => void;
  renderFileType: (
    mimeType: DownloadableMimeType | null,
    uri: string,
  ) => React.ReactNode;
}

const ImportFileItem: React.FC<ImportFileItemProps> = memoDeep(
  ({ file, onRemove, renderFileType }) => {
    const progress = useVaultStore((s) => s.filesUploading[file.uri]);

    return (
      <View>
        <List.Item
          title={file.name}
          description={file.uri}
          left={() => renderFileType(file.mimeType, file.uri)}
          right={() => (
            <IconButton icon="delete" onPress={() => onRemove(file)} />
          )}
        />
        {progress !== undefined && <ProgressBar progress={progress / 100} />}
      </View>
    );
  },
);

const ImportScreen: React.FC = () => {
  const { t } = useLanguage();
  const { styles } = useStylesVaultScreen();
  const renderFileType = useRenderFileType();

  const files = useVaultStore((s) => s.files);
  const pickFiles = useVaultStore((s) => s.pickFiles);
  const pickFolder = useVaultStore((s) => s.pickFolder);
  const removeFile = useVaultStore((s) => s.removeFile);
  const encryptFiles = useVaultStore((s) => s.encryptFiles);
  const currentFolderId = useVaultStore((s) => s.currentFolderId);
  const setCurrentFolderId = useVaultStore((s) => s.setCurrentFolderId);

  const renderFileItem = useCallback(
    ({ item }: { item: PickedFile }) => (
      <ImportFileItem
        key={item.uri}
        file={item}
        onRemove={removeFile}
        renderFileType={renderFileType}
      />
    ),
    [removeFile, renderFileType],
  );

  const handlePressImport = useCallback(() => {
    modalRef.openModal?.(
      tTyped("vault.import.import"),
      tTyped("vault.import.chooseTypeMessage"),
      <>
        <Button
          mode="outlined"
          onPress={() => {
            modalRef.closeModal?.();
            pickFiles();
          }}
        >
          {t("vault.import.selectFiles")}
        </Button>

        <Button
          mode="contained"
          onPress={() => {
            modalRef.closeModal?.();
            pickFolder();
          }}
        >
          {t("vault.import.selectFolder")}
        </Button>
      </>,
    );
  }, [t, pickFiles, pickFolder]);

  return (
    <View style={styles.container}>
      <Text style={styles.title}>{t("vault.import.title")}</Text>

      <View style={styles.sectionContainer}>
        <TextInput
          value={currentFolderId}
          label={t("vault.import.folderName")}
          onChangeText={setCurrentFolderId}
        />

        <Button mode="contained" onPress={handlePressImport}>
          {t("vault.import.import")}
        </Button>
      </View>

      {files.length > 0 && (
        <View style={styles.scrollViewContainer}>
          <FlatList
            data={files}
            style={styles.scrollViewContainer}
            renderItem={renderFileItem}
            contentContainerStyle={styles.scrollViewContentContainer}
          />

          <Button mode="contained" onPress={encryptFiles}>
            {t("vault.import.encryptFiles")}
          </Button>
        </View>
      )}
    </View>
  );
};

export default ImportScreen;
