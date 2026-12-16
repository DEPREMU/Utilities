import Modal from "../components/Modal";
import ItemViewer from "../components/ItemViewer";
import { REPLACERS } from "@utils";
import { FolderFiles } from "@types";
import { useLanguage } from "@context/LanguageContext";
import { useVaultStore } from "@screens/Vault/services/zustand";
import { useStylesVaultScreen } from "../styles/useStylesVaultScreen";
import { List, Text, Button, Divider } from "react-native-paper";
import ActionsMenu, { defaultMenuState } from "../components/ActionsMenu";
import React, { useCallback, useEffect, useRef, useState } from "react";
import { View, FlatList, Pressable, GestureResponderEvent } from "react-native";

export type ModalData = {
  show: boolean;
  item: FolderFiles[number];
  type: "none" | "text" | "image" | "video" | "audio" | "info" | "pdf";
};

export type Menu = {
  x: number;
  y: number;
  item: FolderFiles[number] | null;
  visible: boolean;
  folderId?: string;
};

const defaultModalData: ModalData = {
  show: false,
  type: "none",
  item: {} as FolderFiles[number],
};

export type OnLongPress = (
  event: GestureResponderEvent,
  item: FolderFiles[number],
) => void;

const VaultViewer: React.FC = () => {
  const { t } = useLanguage();
  const { styles } = useStylesVaultScreen();

  const folders = useVaultStore((s) => s.folders);
  const unlockFolder = useVaultStore((s) => s.unlockFolder);
  const currentFolderId = useVaultStore((s) => s.currentFolderId);

  const [menu, setMenu] = useState<Menu>(defaultMenuState);
  const [renderModal, setRenderModal] = useState<ModalData>(defaultModalData);

  const renderModalRef = useRef(renderModal);
  useEffect(() => {
    renderModalRef.current = renderModal;
  }, [renderModal]);

  const onLongPress = useCallback<OnLongPress>((event, item) => {
    if (renderModalRef.current.type === "video") return;

    const { pageX, pageY } = event.nativeEvent;
    setMenu({
      x: pageX,
      y: pageY,
      item,
      visible: true,
    });
  }, []);

  const onLongPressFolder = useCallback(
    (event: GestureResponderEvent, folderId: string) => {
      const x = event.nativeEvent.pageX;
      const y = event.nativeEvent.pageY;

      setMenu({
        x,
        y,
        item: null,
        folderId,
        visible: true,
      });
    },
    [],
  );

  const renderItem = useCallback(
    ({ item }: { item: FolderFiles[number] }) => {
      return (
        <ItemViewer
          item={item}
          onLongPress={onLongPress}
          setRenderModal={setRenderModal}
        />
      );
    },
    [onLongPress],
  );

  const renderEmptyOrLocked = useCallback(() => {
    if (folders[currentFolderId] === "locked") {
      return (
        <View style={styles.container}>
          <Text style={styles.lockedTitle}>
            {t("vault.viewer.lockedTitle")}
          </Text>
          <Button mode="contained" onPress={unlockFolder}>
            {t("vault.unlock")}
          </Button>
        </View>
      );
    } else {
      return (
        <View style={styles.container}>
          <Text style={styles.lockedMessage}>{t("common.empty")}</Text>
        </View>
      );
    }
  }, [t, styles, folders, unlockFolder, currentFolderId]);

  const renderItemFolder = useCallback(
    ({ item }: { item: [string, FolderFiles | "locked"] }) => {
      const [folderName, files] = item;

      let icon = "folder-lock";
      const isCurrent = currentFolderId === folderName;

      if (files === "locked") {
        if (isCurrent) icon = "folder-lock-outline";
      } else {
        if (isCurrent) icon = "folder";
        else icon = "folder-outline";
      }

      return (
        <Pressable
          key={folderName}
          style={styles.folderItem}
          delayLongPress={300}
          onPress={() => {
            useVaultStore.getState().setCurrentFolderId(folderName);
          }}
          onLongPress={(event) => onLongPressFolder(event, folderName)}
        >
          <List.Icon style={styles.folderIcon} icon={icon} color={"#666"} />

          <Text style={styles.folderName}>{folderName}</Text>
        </Pressable>
      );
    },
    [
      currentFolderId,
      onLongPressFolder,
      styles.folderIcon,
      styles.folderItem,
      styles.folderName,
    ],
  );

  const onDismiss = useCallback(() => {
    setRenderModal(defaultModalData);
  }, []);

  return (
    <View style={styles.container}>
      <ActionsMenu
        menu={menu}
        setMenu={setMenu}
        onDismissModal={onDismiss}
        setRenderModal={setRenderModal}
      />

      <Modal
        onDismiss={onDismiss}
        renderModal={renderModal}
        onLongPress={onLongPress}
        setRenderModal={setRenderModal}
      />

      <Text style={styles.title}>{t("vault.viewer.title")}</Text>

      <FlatList
        horizontal
        data={Object.entries(folders)}
        style={styles.foldersList}
        renderItem={renderItemFolder}
        contentContainerStyle={styles.content}
      />

      <Divider style={styles.divider} />

      <FlatList
        data={
          Array.isArray(folders[currentFolderId])
            ? folders[currentFolderId]
            : []
        }
        style={styles.filesViewerContainer}
        renderItem={renderItem}
        numColumns={REPLACERS.isWeb ? 4 : 3}
        keyExtractor={(item) => item.originalUri || item.uri}
        ListEmptyComponent={renderEmptyOrLocked}
        contentContainerStyle={styles.filesViewerList}
      />
    </View>
  );
};

export default VaultViewer;
