import {
  ModalData,
  Menu as MenuType,
} from "@screens/Vault/screens/VaultViewer";
import {
  List,
  Menu,
  Text,
  Button,
  Divider,
  TextInput,
} from "react-native-paper";
import { modalRef } from "@refs";
import { cloneDeep } from "lodash";
import { useVaultStore } from "@screens/Vault/services/zustand";
import { ScrollView, View } from "react-native";
import { useStylesVaultScreen } from "@screens/Vault/styles/useStylesVaultScreen";
import { FolderFiles, PickedFile } from "../utils";
import { getRandomUUID, memoDeep, tTyped } from "@utils";
import React, { useCallback, useRef, useState } from "react";

type ActionFolder = {
  icon: string;
  action: "rename" | "delete";
};

type Action = {
  action:
    | "info"
    | "select"
    | "rename"
    | "delete"
    | "copyToFolder"
    | "moveToFolder"
    | "selectFromLastToHere";
  icon: string;
};

export const defaultMenuState: MenuType = {
  x: 0,
  y: 0,
  item: null,
  visible: false,
};

const getFileSelectionKey = (file: FolderFiles[number] | PickedFile) => {
  return (file as FolderFiles[number]).originalUri || file.uri;
};

const RenameModalInput: React.FC<{
  initialValue: string;
  onChange: (text: string) => void;
}> = ({ initialValue, onChange }) => {
  const [value, setValue] = useState(initialValue);

  return (
    <TextInput
      label={tTyped("vault.modal.enterNewName")}
      value={value}
      onChangeText={(text) => {
        setValue(text);
        onChange(text);
      }}
    />
  );
};

const ACTIONS_MENU: Action[] = [
  { icon: "select", action: "select" },
  { icon: "select-multiple", action: "selectFromLastToHere" },
  { icon: "folder-move", action: "copyToFolder" },
  { icon: "folder-move", action: "moveToFolder" },
  { icon: "pencil", action: "rename" },
  { icon: "information", action: "info" },
  { icon: "delete", action: "delete" },
];

const ACTIONS_MENU_FOLDER: ActionFolder[] = [
  { icon: "pencil", action: "rename" },
  { icon: "delete", action: "delete" },
];

interface ActionsMenuProps {
  menu: MenuType;
  setMenu: React.Dispatch<React.SetStateAction<MenuType>>;
  onDismissModal: () => void;
  setRenderModal: React.Dispatch<React.SetStateAction<ModalData>>;
}

const ActionsMenu: React.FC<ActionsMenuProps> = ({
  menu,
  setMenu,
  onDismissModal,
  setRenderModal,
}) => {
  const { styles } = useStylesVaultScreen();
  const folders = useVaultStore((s) => s.folders);
  const setFilesSelected = useVaultStore((s) => s.setFilesSelected);

  const renameRef = useRef(async (currentName: string) => {
    let newName = currentName;

    return await new Promise<string | null>((r) => {
      const onDismiss = () => {
        modalRef.closeModal?.();
        r(null);
      };

      modalRef.openModal?.(
        tTyped("vault.menu.rename"),
        <View style={styles.modalScrollView}>
          <Text style={styles.modalText}>
            {tTyped("vault.modal.renameMessage")}
          </Text>

          <Divider style={styles.divider} />

          <RenameModalInput
            key={getRandomUUID()}
            initialValue={currentName}
            onChange={(text) => (newName = text)}
          />
        </View>,
        <>
          <Button mode="outlined" onPress={onDismiss}>
            {tTyped("labels.cancel")}
          </Button>
          <Button
            mode="contained"
            onPress={() => {
              modalRef.closeModal?.();
              modalRef.openModal?.(
                tTyped("vault.modal.renameConfirmTitle"),
                <View style={styles.modalScrollView}>
                  <Text style={styles.modalText}>
                    {tTyped("vault.modal.renameConfirmMessage", {
                      oldName: currentName,
                      newName: newName || currentName,
                    })}
                  </Text>
                </View>,
                <>
                  <Button mode="outlined" onPress={onDismiss}>
                    {tTyped("labels.cancel")}
                  </Button>
                  <Button
                    mode="contained"
                    onPress={() => {
                      r(newName);
                      onDismiss();
                    }}
                  >
                    {tTyped("common.confirm")}
                  </Button>
                </>,
              );
            }}
          >
            {tTyped("vault.menu.rename")}
          </Button>
        </>,
      );
    });
  });

  const handlePressByActionFolder = useCallback(
    (action: ActionFolder["action"], folderId: string) => {
      setMenu(defaultMenuState);

      if (!folderId) return;

      onDismissModal();

      switch (action) {
        case "delete": {
          modalRef.openModal?.(
            tTyped("vault.modal.deleteTitle"),
            tTyped("vault.modal.deleteFolderMessage", {
              folderName: folderId,
            }),
            <>
              <Button mode="outlined" onPress={() => modalRef.closeModal?.()}>
                {tTyped("labels.cancel")}
              </Button>
              <Button
                mode="contained"
                onPress={() => {
                  useVaultStore.getState().deleteFolder(folderId);
                  modalRef.closeModal?.();
                }}
              >
                {tTyped("common.delete")}
              </Button>
            </>,
          );
          break;
        }
        case "rename":
          renameRef.current(folderId).then((newName) => {
            const { folders: currentFolders, renameFolder } =
              useVaultStore.getState();
            if (!newName || newName === folderId || currentFolders[newName])
              return;

            renameFolder(folderId, newName);
          });
          break;
      }
    },
    [setMenu, onDismissModal],
  );

  const handlePressByAction = useCallback(
    (action: Action["action"], item: FolderFiles[number] | null) => {
      setMenu(defaultMenuState);

      if (!item) return;
      onDismissModal();

      const onDismiss = () => {
        modalRef.closeModal?.();
      };

      switch (action) {
        case "info":
          setRenderModal({ show: true, item, type: "info" });
          break;
        case "delete": {
          const {
            filesSelected,
            folders: currentFolders,
            deleteFile,
          } = useVaultStore.getState();

          const selectedItems: {
            folderId: string;
            file: FolderFiles[number];
          }[] = [];

          if (filesSelected.selecting) {
            for (const [fid, selectedMap] of Object.entries(
              filesSelected.files,
            )) {
              const folderList = currentFolders[fid];
              if (!Array.isArray(folderList)) continue;

              for (const folderFile of folderList) {
                if (selectedMap[getFileSelectionKey(folderFile)]) {
                  selectedItems.push({ folderId: fid, file: folderFile });
                }
              }
            }
          }

          const hasMultipleSelected = selectedItems.length > 1;
          const deleteMessage = hasMultipleSelected
            ? tTyped("vault.modal.deleteMultipleMessage", {
                count: String(selectedItems.length),
              })
            : tTyped("vault.modal.deleteMessage", { name: item.name });

          modalRef.openModal?.(
            tTyped("vault.modal.deleteTitle"),
            deleteMessage,
            <>
              <Button mode="outlined" onPress={() => modalRef.closeModal?.()}>
                {tTyped("labels.cancel")}
              </Button>
              <Button
                mode="contained"
                onPress={() => {
                  if (hasMultipleSelected) {
                    selectedItems.forEach(({ file, folderId }) =>
                      deleteFile(file, folderId),
                    );
                  } else deleteFile(item);

                  modalRef.closeModal?.();
                }}
              >
                {tTyped("common.delete")}
              </Button>
            </>,
          );
          break;
        }
        case "rename": {
          renameRef.current(item.name).then((newName) => {
            if (!newName || newName === item.name) return;

            useVaultStore.getState().renameFile(item, newName);
          });

          break;
        }
        case "moveToFolder":
        case "copyToFolder": {
          const {
            folders: currentFolders,
            actionWithFile,
            currentFolderId,
          } = useVaultStore.getState();

          modalRef.openModal?.(
            tTyped(`vault.menu.${action}`),
            <ScrollView style={styles.modalScrollView}>
              {Object.entries(currentFolders).map(([folderName, files], i) => {
                if (folderName === currentFolderId) return null;
                return (
                  <List.Item
                    key={i}
                    title={folderName}
                    left={() => (
                      <List.Icon
                        style={styles.iconLeft}
                        icon={files === "locked" ? "folder-lock" : "folder"}
                      />
                    )}
                    onPress={() => {
                      actionWithFile(
                        action === "moveToFolder" ? "move" : "copy",
                        item,
                        folderName,
                      );
                      modalRef.closeModal?.();
                    }}
                  />
                );
              })}
            </ScrollView>,
            <Button mode="contained" onPress={onDismiss}>
              {tTyped("labels.cancel")}
            </Button>,
            onDismiss,
          );
          break;
        }
        case "select": {
          useVaultStore.getState().selectFile(item);
          break;
        }
        case "selectFromLastToHere": {
          const {
            folders: currentFolders,
            filesSelected,
            currentFolderId,
          } = useVaultStore.getState();

          const folderFiles = currentFolders[currentFolderId] as PickedFile[];
          const selectedFilesMap = filesSelected.files[currentFolderId] || {};

          const lastSelectedIndex = folderFiles.findIndex((file) =>
            Object.keys(selectedFilesMap).includes(getFileSelectionKey(file)),
          );
          const currentIndex = folderFiles.findIndex(
            (file) => getFileSelectionKey(file) === getFileSelectionKey(item),
          );

          if (lastSelectedIndex === -1) {
            // If no previous selection, just select the current item
            setFilesSelected((prev) => {
              const updated = cloneDeep(prev);
              if (!updated.files[currentFolderId])
                updated.files[currentFolderId] = {};
              updated.files[currentFolderId][getFileSelectionKey(item)] = true;
              return updated;
            });
          } else {
            const [start, end] =
              lastSelectedIndex < currentIndex
                ? [lastSelectedIndex, currentIndex]
                : [currentIndex, lastSelectedIndex];

            const itemsToSelect = folderFiles.slice(start, end + 1);

            setFilesSelected((prev) => {
              const updated = cloneDeep(prev);
              if (!updated.files[currentFolderId])
                updated.files[currentFolderId] = {};
              itemsToSelect.forEach((file) => {
                updated.files[currentFolderId][getFileSelectionKey(file)] =
                  true;
              });
              return updated;
            });
          }
          break;
        }
      }
    },
    [styles, setMenu, onDismissModal, setRenderModal, setFilesSelected],
  );

  const actionsMenu = useCallback(() => {
    if (menu.visible && menu.folderId) {
      const folderId = menu.folderId;
      return ACTIONS_MENU_FOLDER.map((action) => {
        return (
          <Menu.Item
            key={action.action}
            title={tTyped(`vault.menu.${action.action}`)}
            onPress={() => {
              handlePressByActionFolder(action.action, folderId);
              setMenu(defaultMenuState);
            }}
            leadingIcon={action.icon}
          />
        );
      });
    }
    if (!menu.item) return null;
    const menuItem = menu.item;

    return ACTIONS_MENU.map((action) => {
      let title = "";
      if (
        action.action === "copyToFolder" ||
        action.action === "moveToFolder"
      ) {
        const folderCount = Object.keys(folders).length;
        if (folderCount <= 1) return null;
      } else if (
        action.action === "select" ||
        action.action === "selectFromLastToHere"
      ) {
        const {
          folders: currentFolders,
          filesSelected,
          currentFolderId,
        } = useVaultStore.getState();
        const folderFiles = currentFolders[currentFolderId];

        if (folderFiles === "locked") return null;

        const isSelected =
          filesSelected.files[currentFolderId]?.[getFileSelectionKey(menuItem)];
        if (isSelected && action.action === "select") {
          title = tTyped("labels.deselect");
        } else if (!isSelected && action.action === "selectFromLastToHere") {
          const currentIndex = folderFiles.findIndex(
            (f) => getFileSelectionKey(f) === getFileSelectionKey(menuItem),
          );
          const lastSelectedIndex = folderFiles.findIndex((file) =>
            Object.keys(filesSelected.files[currentFolderId] || {}).includes(
              getFileSelectionKey(file),
            ),
          );

          if (lastSelectedIndex === -1 || currentIndex === -1) return null;

          if (
            (lastSelectedIndex < currentIndex &&
              currentIndex - lastSelectedIndex === 1) ||
            (lastSelectedIndex > currentIndex &&
              lastSelectedIndex - currentIndex === 1)
          )
            return null;

          title = tTyped("vault.menu.selectFromLastToHere");
        } else if (isSelected && action.action === "selectFromLastToHere") {
          return null;
        }
      }

      return (
        <Menu.Item
          key={action.action}
          title={title || tTyped(`vault.menu.${action.action}`)}
          onPress={() => {
            handlePressByAction(action.action, menuItem);
            setMenu(defaultMenuState);
          }}
          leadingIcon={action.icon}
        />
      );
    });
  }, [menu, folders, setMenu, handlePressByAction, handlePressByActionFolder]);

  if (!menu.visible) return null;

  return (
    <Menu
      visible
      onDismiss={() => setMenu(defaultMenuState)}
      anchor={{ x: menu.x, y: menu.y }}
    >
      {actionsMenu()}
    </Menu>
  );
};

export default memoDeep(ActionsMenu);
