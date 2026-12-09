import {
  formatFileSize,
  formatAudioTime,
  getFileExtensionLabel,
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
import { NotesAudioPlaybackState } from "@screens/Notes/domain/models";
import { Image, Pressable, ScrollView, View } from "react-native";
import React, { useEffect, useMemo, useState } from "react";

interface NotesAttachmentPreviewModalProps {
  onDismiss: () => void;
  attachment: NotesAttachment | null;
  audioState: NotesAudioPlaybackState;
  textContent?: string | null;
  onShareAttachment: () => void;
  displayUriOverride?: string | null;
  onToggleAudioPlayback: () => void;
}

const NotesAttachmentPreviewModal: React.FC<
  NotesAttachmentPreviewModalProps
> = ({
  onDismiss,
  attachment,
  audioState,
  textContent,
  onShareAttachment,
  displayUriOverride,
  onToggleAudioPlayback,
}) => {
  const { styles, colors } = useStylesNotesScreen();
  const { t } = useLanguage();
  const [isImageError, setIsImageError] = useState<boolean>(false);

  const effectiveUri = displayUriOverride || attachment?.uri || "";

  const encodedUri = useMemo(() => {
    if (!effectiveUri) return "";
    if (effectiveUri.startsWith("data:") || effectiveUri.startsWith("blob:")) {
      return effectiveUri;
    }
    return encodeURI(effectiveUri);
  }, [effectiveUri]);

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

  const fileMetadataText = useMemo(() => {
    if (!attachment) return "";
    const parts = [
      getFileExtensionLabel(attachment.name, attachment.mimeType),
      formatFileSize(attachment.size),
    ].filter(Boolean);
    return parts.join(" · ");
  }, [attachment]);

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
              <View style={styles.attachmentPreviewTitleGroup}>
                <Text numberOfLines={1} style={styles.attachmentPreviewTitle}>
                  {attachment.name}
                </Text>
                {!!fileMetadataText && (
                  <Text numberOfLines={1} style={styles.attachmentPreviewMeta}>
                    {fileMetadataText}
                  </Text>
                )}
              </View>

              <View style={styles.attachmentPreviewHeaderActions}>
                <Pressable onPress={onShareAttachment}>
                  <Icon source="export-variant" size={20} color={colors.text} />
                </Pressable>
                <Pressable onPress={onDismiss}>
                  <Icon source="close" size={22} color={colors.text} />
                </Pressable>
              </View>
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
                source={{ uri: encodeURI(attachment.uri) }}
                style={styles.attachmentPreviewPdf}
                maxScale={20}
                minScale={0.5}
              />
            ) : previewKind === "text" ? (
              <ScrollView
                style={styles.attachmentPreviewTextScroll}
                contentContainerStyle={styles.attachmentPreviewTextContent}
              >
                <Text style={styles.attachmentPreviewTextBody}>
                  {textContent ?? t("notes.attachmentLoading")}
                </Text>
              </ScrollView>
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
                {!!fileMetadataText && (
                  <Text style={styles.attachmentPreviewMeta}>
                    {fileMetadataText}
                  </Text>
                )}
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
