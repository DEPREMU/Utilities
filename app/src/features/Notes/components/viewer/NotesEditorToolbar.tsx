import Animated, {
  FadeIn,
  FadeInDown,
  FadeOutDown,
} from "react-native-reanimated";
import React from "react";
import { memoDeep } from "@utils";
import { useLanguage } from "@context/LanguageContext";
import { NotesLineStyle } from "@screens/Notes/domain/models";
import { formatAudioTime } from "@screens/Notes/domain/attachments";
import useStylesNotesScreen from "@screens/Notes/styles/useStylesNotesScreen";
import { Icon, IconButton, Text } from "react-native-paper";
import { Pressable, ScrollView, View } from "react-native";

interface NotesEditorToolbarProps {
  activeLineStyle: NotesLineStyle;
  isRecordingAudio: boolean;
  audioRecordedSeconds: number;
  hasPausedAudioRecording: boolean;
  showTextCustomizeControls: boolean;
  showAudioRecorderControls: boolean;
  onToggleList: () => void;
  onToggleBold: () => void;
  onAttachImage: () => void;
  onToggleItalic: () => void;
  onAttachDocument: () => void;
  onCycleSizeLevel: () => void;
  onOpenColorPicker: () => void;
  onOpenAudioOptions: () => void;
  onSaveAudioRecording: () => void;
  onResetAudioRecording: () => void;
  onToggleTextCustomize: () => void;
  onToggleAudioRecording: () => void;
}

const NotesEditorToolbar: React.FC<NotesEditorToolbarProps> = ({
  activeLineStyle,
  isRecordingAudio,
  audioRecordedSeconds,
  hasPausedAudioRecording,
  showTextCustomizeControls,
  showAudioRecorderControls,
  onToggleList,
  onToggleBold,
  onAttachImage,
  onToggleItalic,
  onAttachDocument,
  onCycleSizeLevel,
  onOpenColorPicker,
  onOpenAudioOptions,
  onSaveAudioRecording,
  onResetAudioRecording,
  onToggleTextCustomize,
  onToggleAudioRecording,
}) => {
  const { styles, colors } = useStylesNotesScreen();
  const { t } = useLanguage();

  return (
    <>
      <Animated.View entering={FadeIn.duration(160)} exiting={FadeOutDown}>
        <ScrollView horizontal style={styles.editorToolbar}>
          <View style={styles.editorToolbarRow}>
            <Pressable
              style={styles.toolbarButton}
              onPress={onOpenAudioOptions}
            >
              <Icon source="microphone" size={20} color={colors.text} />
              <Text style={styles.toolbarButtonText}>{t("notes.record")}</Text>
            </Pressable>
            <Pressable style={styles.toolbarButton} onPress={onAttachImage}>
              <Icon source="image" size={20} color={colors.text} />
              <Text style={styles.toolbarButtonText}>{t("notes.image")}</Text>
            </Pressable>
            <Pressable style={styles.toolbarButton} onPress={onToggleList}>
              <Icon
                source="format-list-bulleted"
                size={20}
                color={colors.text}
              />
              <Text style={styles.toolbarButtonText}>{t("notes.list")}</Text>
            </Pressable>
            <Pressable style={styles.toolbarButton} onPress={onAttachDocument}>
              <Icon
                source="file-document-outline"
                size={20}
                color={colors.text}
              />
              <Text style={styles.toolbarButtonText}>
                {t("notes.document")}
              </Text>
            </Pressable>
            <Pressable
              style={styles.toolbarButton}
              onPress={onToggleTextCustomize}
            >
              <Icon source="format-color-text" size={20} color={colors.text} />
              <Text style={styles.toolbarButtonText}>{t("notes.text")}</Text>
            </Pressable>
          </View>
        </ScrollView>
      </Animated.View>

      {showTextCustomizeControls && (
        <Animated.View
          style={styles.textCustomizeControlsRow}
          entering={FadeInDown.duration(180)}
          exiting={FadeOutDown.duration(140)}
        >
          <IconButton
            icon="format-bold"
            size={20}
            mode={activeLineStyle.bold ? "contained" : "outlined"}
            onPress={onToggleBold}
          />
          <IconButton
            icon="format-italic"
            size={20}
            mode={activeLineStyle.italic ? "contained" : "outlined"}
            onPress={onToggleItalic}
          />
          <IconButton
            icon="format-size"
            size={20}
            mode="outlined"
            onPress={onCycleSizeLevel}
          />
          <IconButton
            icon="palette"
            size={20}
            mode="outlined"
            onPress={onOpenColorPicker}
          />
        </Animated.View>
      )}

      {showAudioRecorderControls && (
        <Animated.View
          style={styles.audioRecordControlsRow}
          entering={FadeInDown.duration(180)}
          exiting={FadeOutDown.duration(140)}
        >
          <IconButton
            icon={isRecordingAudio ? "pause" : "microphone"}
            size={24}
            mode="contained"
            onPress={onToggleAudioRecording}
          />

          {hasPausedAudioRecording && (
            <>
              <IconButton
                icon="check"
                size={24}
                mode="contained"
                onPress={onSaveAudioRecording}
              />
              <IconButton
                icon="delete"
                size={24}
                mode="contained"
                onPress={onResetAudioRecording}
              />
            </>
          )}

          <Text style={styles.audioRecordTimer}>
            {formatAudioTime(audioRecordedSeconds)}
          </Text>
        </Animated.View>
      )}
    </>
  );
};

export default memoDeep(NotesEditorToolbar);
