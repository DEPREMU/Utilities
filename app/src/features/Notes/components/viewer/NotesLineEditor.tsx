import {
  View,
  TextInputKeyPressEvent,
  TextInput as NativeTextInput,
  TextInputSelectionChangeEvent,
} from "react-native";
import React from "react";
import { memoDeep } from "@utils";
import { useLanguage } from "@context/LanguageContext";
import useStylesNotesScreen from "@screens/Notes/styles/useStylesNotesScreen";
import { resolveLineTextStyle } from "@screens/Notes/domain/richTextEditor";
import { NotesLineStyle, SelectionRange } from "@screens/Notes/domain/models";

interface NotesLineEditorProps {
  lines: string[];
  onFocusLine: (lineIndex: number) => void;
  getLineStyle: (lineIndex: number) => NotesLineStyle;
  onKeyPressLine: (lineIndex: number, event: TextInputKeyPressEvent) => void;
  onChangeLineContent: (lineIndex: number, value: string) => void;
  resolveLineSelection: (lineIndex: number) => SelectionRange | undefined;
  registerLineInputRef: (lineIndex: number, instance: unknown) => void;
  onChangeLineSelection: (
    lineIndex: number,
    event: TextInputSelectionChangeEvent,
  ) => void;
}

const NotesLineEditor: React.FC<NotesLineEditorProps> = ({
  lines,
  onFocusLine,
  getLineStyle,
  onKeyPressLine,
  onChangeLineContent,
  resolveLineSelection,
  registerLineInputRef,
  onChangeLineSelection,
}) => {
  const { styles, colors } = useStylesNotesScreen();
  const { t } = useLanguage();

  return (
    <View style={styles.editorLinesContainer}>
      {lines.map((line, lineIndex) => {
        const lineStyle = resolveLineTextStyle(getLineStyle(lineIndex), colors);
        const lineInputDynamicStyle = {
          color: lineStyle.color,
          fontSize: lineStyle.fontSize,
          lineHeight: Math.round(lineStyle.fontSize * 1.45),
          fontWeight: lineStyle.fontWeight,
          fontStyle: lineStyle.fontStyle,
        };

        return (
          <NativeTextInput
            multiline
            key={`line-${lineIndex.toString()}`}
            ref={(instance: unknown) =>
              registerLineInputRef(lineIndex, instance)
            }
            value={line}
            placeholder={lineIndex === 0 ? t("notes.draftPlaceholder") : ""}
            placeholderTextColor={colors.text}
            selection={resolveLineSelection(lineIndex)}
            onChangeText={(value) => onChangeLineContent(lineIndex, value)}
            onSelectionChange={(event) =>
              onChangeLineSelection(lineIndex, event)
            }
            scrollEnabled={false}
            selectionColor={colors.primary}
            onFocus={() => onFocusLine(lineIndex)}
            onKeyPress={(event) => onKeyPressLine(lineIndex, event)}
            style={[styles.editorLineNativeInput, lineInputDynamicStyle]}
          />
        );
      })}
    </View>
  );
};

export default memoDeep(NotesLineEditor);
