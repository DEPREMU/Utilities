import React from "react";
import { View } from "react-native";
import { memoDeep } from "@utils";
import { formatAudioTime } from "@screens/Notes/domain/attachments";
import { IconButton, Text } from "react-native-paper";
import useStylesNotesScreen from "@screens/Notes/styles/useStylesNotesScreen";
import Animated, { FadeInDown, FadeOutDown } from "react-native-reanimated";

interface NotesAudioRecorderBarProps {
  visible: boolean;
  isRecordingAudio: boolean;
  audioRecordedSeconds: number;
  hasPausedAudioRecording: boolean;
  onSaveRecording: () => void;
  onResetRecording: () => void;
  onToggleRecording: () => void;
}

const NotesAudioRecorderBar: React.FC<NotesAudioRecorderBarProps> = ({
  visible,
  isRecordingAudio,
  audioRecordedSeconds,
  hasPausedAudioRecording,
  onSaveRecording,
  onResetRecording,
  onToggleRecording,
}) => {
  const { styles, colors } = useStylesNotesScreen();

  if (!visible) return null;

  return (
    <Animated.View
      style={styles.audioRecorderBar}
      entering={FadeInDown.duration(180)}
      exiting={FadeOutDown.duration(140)}
    >
      <IconButton
        icon={isRecordingAudio ? "pause" : "record-circle-outline"}
        mode="contained"
        size={22}
        iconColor={isRecordingAudio ? colors.background : colors.error}
        onPress={onToggleRecording}
      />
      <Text style={styles.audioRecordTimer}>
        {formatAudioTime(audioRecordedSeconds)}
      </Text>
      <View style={styles.audioRecorderSpacer} />
      {(isRecordingAudio || hasPausedAudioRecording) && (
        <IconButton
          icon="check"
          mode="contained"
          size={20}
          onPress={onSaveRecording}
        />
      )}
      <IconButton
        icon="close"
        mode="outlined"
        size={20}
        onPress={onResetRecording}
      />
    </Animated.View>
  );
};

export default memoDeep(NotesAudioRecorderBar);
