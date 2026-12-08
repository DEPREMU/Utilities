import {
  formatAudioTime,
  getAttachmentPreviewKind,
} from "@screens/Notes/domain/attachments";
import type {
  NotesLineStyle,
  NotesPreviewBlock,
  NotesAudioPlaybackState,
} from "@screens/Notes/domain/models";
import { memoDeep } from "@utils";
import useStylesNotesScreen from "@screens/Notes/styles/useStylesNotesScreen";
import React, { useCallback } from "react";
import type { NotesAttachment } from "@types";
import { resolveLineTextStyle } from "@screens/Notes/domain/richTextEditor";
import { Image, Pressable, View } from "react-native";
import { Icon, IconButton, Text } from "react-native-paper";
import { stripAttachmentMarkers } from "@screens/Notes/domain/noteContent";

interface NotesPreviewContentProps {
  previewBlocks: NotesPreviewBlock[];
  attachmentsMap: Record<string, NotesAttachment>;
  editableContent: string;
  inlineAudioState: NotesAudioPlaybackState & {
    activeId: string | null;
  };
  getLineStyle: (lineIndex: number) => NotesLineStyle;
  onOpenAttachment: (attachment: NotesAttachment) => void;
  onToggleInlineAudio: (attachment: NotesAttachment) => void;
}

const NotesPreviewContent: React.FC<NotesPreviewContentProps> = ({
  previewBlocks,
  attachmentsMap,
  editableContent,
  inlineAudioState,
  getLineStyle,
  onOpenAttachment,
  onToggleInlineAudio,
}) => {
  const { styles, colors } = useStylesNotesScreen();

  const renderInlineTextBlock = useCallback(
    (value: string, keyPrefix: string, startLineIndex: number) => {
      const lines = value.split("\n");
      const nodes: React.ReactNode[] = [];

      lines.forEach((line, index) => {
        const lineIndex = startLineIndex + index;
        const currentLineStyle = resolveLineTextStyle(
          getLineStyle(lineIndex),
          colors,
        );

        if (line.startsWith("- ")) {
          nodes.push(
            <View
              key={`${keyPrefix}-list-${index.toString()}`}
              style={styles.previewInlineListItem}
            >
              <Icon
                source="checkbox-blank-circle"
                size={10}
                color={colors.text}
              />
              <Text style={[styles.previewInlineListText, currentLineStyle]}>
                {line.slice(2)}
              </Text>
            </View>,
          );
        } else if (line.length > 0) {
          nodes.push(
            <Text
              key={`${keyPrefix}-text-${index.toString()}`}
              style={[styles.previewInlineText, currentLineStyle]}
            >
              {line}
            </Text>,
          );
        }

        if (index < lines.length - 1) {
          nodes.push(
            <View
              key={`${keyPrefix}-break-${index.toString()}`}
              style={styles.previewInlineBreak}
            />,
          );
        }
      });

      return nodes;
    },
    [
      colors,
      getLineStyle,
      styles.previewInlineBreak,
      styles.previewInlineListItem,
      styles.previewInlineListText,
      styles.previewInlineText,
    ],
  );

  const renderPreviewItems = () => {
    let lineCursor = 0;

    return previewBlocks.map((block) => {
      if (block.type === "text") {
        const nodes = renderInlineTextBlock(block.value, block.key, lineCursor);
        lineCursor += (block.value.match(/\n/g) || []).length;
        return nodes;
      }

      const attachment = attachmentsMap[block.id];
      if (!attachment) return null;

      const previewKind = getAttachmentPreviewKind(attachment);

      if (previewKind === "audio") {
        const isCurrentAudio = inlineAudioState.activeId === attachment.id;
        const inlineTimeText = `${formatAudioTime(
          isCurrentAudio ? inlineAudioState.currentTime : 0,
        )} / ${formatAudioTime(isCurrentAudio ? inlineAudioState.duration : 0)}`;

        return (
          <View key={block.key} style={styles.previewInlineAudioChip}>
            <IconButton
              icon={
                isCurrentAudio && inlineAudioState.playing ? "pause" : "play"
              }
              size={18}
              mode="contained"
              onPress={() => onToggleInlineAudio(attachment)}
            />
            <Text numberOfLines={1} style={styles.previewInlineAudioText}>
              {inlineTimeText}
            </Text>
          </View>
        );
      }

      return (
        <Pressable
          key={block.key}
          style={styles.previewInlineAttachmentChip}
          onPress={() => onOpenAttachment(attachment)}
        >
          {previewKind === "image" ? (
            <Image
              source={{ uri: attachment.uri }}
              resizeMode="cover"
              style={styles.previewInlineImage}
            />
          ) : (
            <View style={styles.previewInlineFileRow}>
              <Icon source="file" size={16} color={colors.text} />
              <Text numberOfLines={1} style={styles.previewInlineFileText}>
                {attachment.name}
              </Text>
            </View>
          )}
        </Pressable>
      );
    });
  };

  return (
    <View style={styles.previewCard}>
      {previewBlocks.length > 0 ? (
        <View style={styles.previewInlineFlow}>{renderPreviewItems()}</View>
      ) : (
        <Text
          style={[
            styles.previewContent,
            resolveLineTextStyle(getLineStyle(0), colors),
          ]}
        >
          {stripAttachmentMarkers(editableContent)}
        </Text>
      )}
    </View>
  );
};

export default memoDeep(NotesPreviewContent);
