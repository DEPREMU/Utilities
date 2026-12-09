import {
  NotesDocumentFontScale,
  NotesDocumentAppearance,
  NotesDocumentThemePreset,
} from "@types";
import React from "react";
import { memoDeep } from "@utils";
import { useLanguage } from "@context/LanguageContext";
import { Pressable, View } from "react-native";
import useStylesNotesScreen from "@screens/Notes/styles/useStylesNotesScreen";
import { Button, Modal, Portal, Text } from "react-native-paper";

interface NotesStyleModalProps {
  visible: boolean;
  appearance: NotesDocumentAppearance;
  onChangeAppearance: (next: NotesDocumentAppearance) => void;
  onDismiss: () => void;
}

const THEME_OPTIONS: readonly {
  id: NotesDocumentThemePreset;
  labelKey:
    | "notes.themeSepia"
    | "notes.themeSlate"
    | "notes.themePaper"
    | "notes.themeDefault"
    | "notes.themeMidnight";
}[] = [
  { id: "default", labelKey: "notes.themeDefault" },
  { id: "midnight", labelKey: "notes.themeMidnight" },
  { id: "slate", labelKey: "notes.themeSlate" },
  { id: "sepia", labelKey: "notes.themeSepia" },
  { id: "paper", labelKey: "notes.themePaper" },
];

const FONT_SCALE_OPTIONS: readonly {
  id: NotesDocumentFontScale;
  labelKey: "notes.fontSmall" | "notes.fontMedium" | "notes.fontLarge";
}[] = [
  { id: "sm", labelKey: "notes.fontSmall" },
  { id: "md", labelKey: "notes.fontMedium" },
  { id: "lg", labelKey: "notes.fontLarge" },
];

const NotesStyleModal: React.FC<NotesStyleModalProps> = ({
  visible,
  appearance,
  onChangeAppearance,
  onDismiss,
}) => {
  const { t } = useLanguage();
  const { styles } = useStylesNotesScreen();

  return (
    <Portal>
      <Modal
        visible={visible}
        onDismiss={onDismiss}
        contentContainerStyle={styles.modalContainer}
      >
        <Text style={styles.modalTitle}>{t("notes.appearanceTitle")}</Text>

        <Text style={styles.modalSubtitle}>{t("notes.themePreset")}</Text>
        <View style={styles.styleChipsWrap}>
          {THEME_OPTIONS.map((option) => {
            const isSelected = appearance.themePreset === option.id;
            return (
              <Pressable
                key={option.id}
                style={[
                  styles.styleChip,
                  isSelected ? styles.styleChipActive : null,
                ]}
                onPress={() =>
                  onChangeAppearance({
                    ...appearance,
                    themePreset: option.id,
                  })
                }
              >
                <Text
                  style={[
                    styles.styleChipText,
                    isSelected ? styles.styleChipTextActive : null,
                  ]}
                >
                  {t(option.labelKey)}
                </Text>
              </Pressable>
            );
          })}
        </View>

        <Text style={styles.modalSubtitle}>{t("notes.fontSize")}</Text>
        <View style={styles.styleChipsWrap}>
          {FONT_SCALE_OPTIONS.map((option) => {
            const isSelected = appearance.fontScale === option.id;
            return (
              <Pressable
                key={option.id}
                style={[
                  styles.styleChip,
                  isSelected ? styles.styleChipActive : null,
                ]}
                onPress={() =>
                  onChangeAppearance({
                    ...appearance,
                    fontScale: option.id,
                  })
                }
              >
                <Text
                  style={[
                    styles.styleChipText,
                    isSelected ? styles.styleChipTextActive : null,
                  ]}
                >
                  {t(option.labelKey)}
                </Text>
              </Pressable>
            );
          })}
        </View>

        <Button mode="contained" onPress={onDismiss}>
          {t("common.close")}
        </Button>
      </Modal>
    </Portal>
  );
};

export default memoDeep(NotesStyleModal);
