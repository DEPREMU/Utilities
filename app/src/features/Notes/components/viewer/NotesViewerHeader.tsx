import React from "react";
import { memoDeep } from "@utils";
import { NotesSyncSource } from "@types";
import { useLanguage } from "@context/LanguageContext";
import { Pressable, View } from "react-native";
import useStylesNotesScreen from "@screens/Notes/styles/useStylesNotesScreen";
import Animated, { FadeInDown, FadeOutDown } from "react-native-reanimated";
import { Icon as PaperIcon, Menu as PaperMenu } from "react-native-paper";

interface NotesViewerHeaderProps {
  canUndo: boolean;
  canRedo: boolean;
  isPinned: boolean;
  menuVisible: boolean;
  syncSource: NotesSyncSource;
  onUndo: () => void;
  onRedo: () => void;
  onMenuPin: () => void;
  onOpenMenu: () => void;
  onMenuSave: () => void;
  onMenuHide: () => void;
  onMenuToggleSyncSource: () => void;
  onBackPress: () => void;
  onCloseMenu: () => void;
  onMenuDelete: () => void;
  onSharePress: () => void;
  onOpenStyleModal: () => void;
  onMenuExportMarkdown: () => void;
}

const NotesViewerHeader: React.FC<NotesViewerHeaderProps> = ({
  canUndo,
  canRedo,
  isPinned,
  syncSource,
  menuVisible,
  onUndo,
  onRedo,
  onMenuPin,
  onOpenMenu,
  onMenuSave,
  onMenuHide,
  onMenuToggleSyncSource,
  onMenuDelete,
  onMenuExportMarkdown,
  onBackPress,
  onCloseMenu,
  onSharePress,
  onOpenStyleModal,
}) => {
  const { t } = useLanguage();
  const { styles, colors } = useStylesNotesScreen();

  return (
    <Animated.View
      style={styles.editorHeaderTop}
      entering={FadeInDown.duration(180).delay(30)}
      exiting={FadeOutDown.duration(120)}
    >
      <View style={styles.editorHeaderLeft}>
        <Pressable style={styles.headerActionButton} onPress={onBackPress}>
          <PaperIcon source="arrow-left" size={22} color={colors.text} />
        </Pressable>
      </View>

      <View style={styles.editorHeaderActions}>
        <Pressable
          disabled={!canUndo}
          style={[
            styles.headerActionButton,
            !canUndo ? styles.headerActionButtonDisabled : null,
          ]}
          onPress={onUndo}
        >
          <PaperIcon source="undo" size={20} color={colors.text} />
        </Pressable>

        <Pressable
          disabled={!canRedo}
          style={[
            styles.headerActionButton,
            !canRedo ? styles.headerActionButtonDisabled : null,
          ]}
          onPress={onRedo}
        >
          <PaperIcon source="redo" size={20} color={colors.text} />
        </Pressable>

        <Pressable style={styles.headerActionButton} onPress={onSharePress}>
          <PaperIcon source="export-variant" size={20} color={colors.text} />
        </Pressable>

        <Pressable style={styles.headerActionButton} onPress={onOpenStyleModal}>
          <PaperIcon
            source="tshirt-crew-outline"
            size={20}
            color={colors.text}
          />
        </Pressable>

        <PaperMenu
          visible={menuVisible}
          onDismiss={onCloseMenu}
          anchor={
            <Pressable style={styles.headerActionButton} onPress={onOpenMenu}>
              <PaperIcon source="dots-vertical" size={20} color={colors.text} />
            </Pressable>
          }
        >
          <PaperMenu.Item
            leadingIcon="content-save-outline"
            title={t("labels.save")}
            onPress={onMenuSave}
          />
          <PaperMenu.Item
            leadingIcon={isPinned ? "pin-off-outline" : "pin-outline"}
            title={isPinned ? t("notes.unpin") : t("notes.pin")}
            onPress={onMenuPin}
          />
          <PaperMenu.Item
            leadingIcon="eye-off-outline"
            title={t("notes.hide")}
            onPress={onMenuHide}
          />
          <PaperMenu.Item
            leadingIcon={
              syncSource === "server" ? "cellphone" : "cloud-upload-outline"
            }
            title={
              syncSource === "server"
                ? t("notes.setSourceLocal")
                : t("notes.setSourceServer")
            }
            onPress={onMenuToggleSyncSource}
          />
          <PaperMenu.Item
            leadingIcon="language-markdown-outline"
            title={t("notes.exportMarkdown")}
            onPress={onMenuExportMarkdown}
          />
          <PaperMenu.Item
            leadingIcon="delete-outline"
            title={t("notes.deleteNote")}
            onPress={onMenuDelete}
          />
        </PaperMenu>
      </View>
    </Animated.View>
  );
};

export default memoDeep(NotesViewerHeader);
