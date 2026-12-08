import React from "react";
import { Pressable, View } from "react-native";
import { Icon, Menu } from "react-native-paper";
import Animated, { FadeInDown, FadeOutDown } from "react-native-reanimated";
import { useLanguage } from "@context/LanguageContext";
import { memoDeep } from "@utils";
import useStylesNotesScreen from "@screens/Notes/styles/useStylesNotesScreen";

interface NotesViewerHeaderProps {
  menuVisible: boolean;
  onMenuPin: () => void;
  onOpenMenu: () => void;
  onMenuSave: () => void;
  onMenuHide: () => void;
  onBackPress: () => void;
  onCloseMenu: () => void;
  onSharePress: () => void;
}

const NotesViewerHeader: React.FC<NotesViewerHeaderProps> = ({
  menuVisible,
  onMenuPin,
  onOpenMenu,
  onMenuSave,
  onMenuHide,
  onBackPress,
  onCloseMenu,
  onSharePress,
}) => {
  const { t } = useLanguage();
  const { styles } = useStylesNotesScreen();

  return (
    <Animated.View
      style={styles.editorHeaderTop}
      entering={FadeInDown.duration(200).delay(40)}
      exiting={FadeOutDown.duration(120)}
    >
      <Pressable onPress={onBackPress}>
        <Icon source="arrow-left" size={22} />
      </Pressable>

      <View style={styles.editorHeaderActions}>
        <Pressable onPress={onSharePress}>
          <Icon source="share-variant" size={20} />
        </Pressable>
        <Menu
          visible={menuVisible}
          onDismiss={onCloseMenu}
          anchor={
            <Pressable onPress={onOpenMenu}>
              <Icon source="dots-vertical" size={20} />
            </Pressable>
          }
        >
          <Menu.Item title={t("labels.save")} onPress={onMenuSave} />
          <Menu.Item title={t("notes.hide")} onPress={onMenuHide} />
          <Menu.Item title={t("notes.pin")} onPress={onMenuPin} />
        </Menu>
      </View>
    </Animated.View>
  );
};

export default memoDeep(NotesViewerHeader);
