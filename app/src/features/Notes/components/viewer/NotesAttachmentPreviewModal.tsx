import {
  formatAudioTime,
  getAttachmentPreviewKind,
} from "@screens/Notes/domain/attachments";
import {
  Icon,
  Text,
  Modal,
  Button,
  Portal,
  IconButton,
} from "react-native-paper";
import { useLanguage } from "@context/LanguageContext";
import { memoDeep, PDF } from "@utils";
import { NotesAttachment } from "@types";
import useStylesNotesScreen from "@screens/Notes/styles/useStylesNotesScreen";
import { Image, Pressable, View } from "react-native";
import { NotesAudioPlaybackState } from "@screens/Notes/domain/models";
import React, { useEffect, useMemo, useState } from "react";

interface NotesAttachmentPreviewModalProps {
  onDismiss: () => void;
  attachment: NotesAttachment | null;
  audioState: NotesAudioPlaybackState;
  onShareAttachment: () => void;
  onToggleAudioPlayback: () => void;
}

const NotesAttachmentPreviewModal: React.FC<
  NotesAttachmentPreviewModalProps
> = ({
  onDismiss,
  attachment,
  audioState,
  onShareAttachment,
  onToggleAudioPlayback,
}) => {
  const { styles, colors } = useStylesNotesScreen();
  const { t } = useLanguage();
  const [isImageError, setIsImageError] = useState<boolean>(false);

  const encodedUri = useMemo(() => {
    if (!attachment?.uri) return "";
    return encodeURI(attachment.uri);
  }, [attachment?.uri]);

  const audioTimeText = useMemo(
    () =>
      `${formatAudioTime(audioState.currentTime)} / ${formatAudioTime(audioState.duration)}`,
    [audioState.currentTime, audioState.duration],
  );

  useEffect(() => {
    setIsImageError(false);
  }, [attachment?.id]);

  const previewKind = attachment
    ? getAttachmentPreviewKind(attachment)
    : "file";

  return (
    <Portal>
      <Modal
        visible={!!attachment}
        onDismiss={onDismiss}
        contentContainerStyle={styles.attachmentPreviewModal}
      >
        {attachment && (
          <View style={styles.attachmentPreviewWrapper}>
            <View style={styles.attachmentPreviewHeader}>
              <Text numberOfLines={1} style={styles.attachmentPreviewTitle}>
                {attachment.name}
              </Text>

              <Pressable onPress={onDismiss}>
                <Icon source="close" size={20} color={colors.text} />
              </Pressable>
            </View>

            {previewKind === "image" ? (
              isImageError ? (
                <View style={styles.attachmentPreviewError}>
                  <Icon source="image-off" size={42} color={colors.text} />
                  <Text style={styles.attachmentPreviewErrorText}>
                    {t("common.error")}
                  </Text>
                  <Button mode="contained" onPress={onShareAttachment}>
                    {t("notes.openFile")}
                  </Button>
                </View>
              ) : (
                <Image
                  source={{ uri: encodedUri }}
                  resizeMode="contain"
                  style={styles.attachmentPreviewImage}
                  onError={() => setIsImageError(true)}
                />
              )
            ) : previewKind === "pdf" ? (
              <PDF
                source={{ uri: encodedUri }}
                style={styles.attachmentPreviewPdf}
                maxScale={20}
                minScale={0.5}
              />
            ) : previewKind === "audio" ? (
              <View style={styles.attachmentPreviewAudioContainer}>
                <IconButton
                  icon={audioState.playing ? "pause" : "play"}
                  mode="contained"
                  size={34}
                  onPress={onToggleAudioPlayback}
                />
                <Text style={styles.attachmentPreviewAudioTime}>
                  {audioTimeText}
                </Text>
              </View>
            ) : (
              <View style={styles.attachmentPreviewFileContainer}>
                <Icon source="file" size={42} color={colors.text} />
                <Text style={styles.attachmentPreviewFileName}>
                  {attachment.name}
                </Text>
                <Button mode="contained" onPress={onShareAttachment}>
                  {t("notes.openFile")}
                </Button>
              </View>
            )}
          </View>
        )}
      </Modal>
    </Portal>
  );
};

export default memoDeep(NotesAttachmentPreviewModal);
