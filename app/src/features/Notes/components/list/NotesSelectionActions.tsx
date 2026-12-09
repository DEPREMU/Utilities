import React from "react";
import { Icon } from "react-native-paper";
import { memoDeep } from "@utils";
import { Pressable } from "react-native";
import { NotesSyncSource } from "@types";
import useStylesNotesScreen from "@screens/Notes/styles/useStylesNotesScreen";
import Animated, { FadeInDown, FadeOutDown } from "react-native-reanimated";

interface NotesSelectionActionsProps {
  syncSourceTarget: NotesSyncSource;
  onHide: () => void;
  onPin: () => void;
  onMove: () => void;
  onToggleSyncSource: () => void;
  onDelete: () => void;
  onCancel: () => void;
}

const NotesSelectionActions: React.FC<NotesSelectionActionsProps> = ({
  syncSourceTarget,
  onHide,
  onPin,
  onMove,
  onToggleSyncSource,
  onDelete,
  onCancel,
}) => {
  const { styles, colors } = useStylesNotesScreen();

  return (
    <Animated.View
      style={styles.bottomActions}
      entering={FadeInDown.duration(180)}
      exiting={FadeOutDown.duration(140)}
    >
      <Pressable style={styles.actionButton} onPress={onHide}>
        <Icon source="eye-off" size={18} color={colors.text} />
      </Pressable>
      <Pressable style={styles.actionButton} onPress={onPin}>
        <Icon source="pin" size={18} color={colors.text} />
      </Pressable>
      <Pressable style={styles.actionButton} onPress={onMove}>
        <Icon source="folder-move" size={18} color={colors.text} />
      </Pressable>
      <Pressable style={styles.actionButton} onPress={onToggleSyncSource}>
        <Icon
          source={
            syncSourceTarget === "server" ? "cloud-upload-outline" : "cellphone"
          }
          size={18}
          color={syncSourceTarget === "server" ? colors.primary : colors.text}
        />
      </Pressable>
      <Pressable style={styles.actionButton} onPress={onDelete}>
        <Icon source="delete" size={18} color={colors.error} />
      </Pressable>
      <Pressable style={styles.actionButton} onPress={onCancel}>
        <Icon source="close" size={18} color={colors.text} />
      </Pressable>
    </Animated.View>
  );
};

export default memoDeep(NotesSelectionActions);
