import {
  NotesLineStyle,
  SelectionRange,
  BASE_LINE_STYLE,
} from "@screens/Notes/domain/models";

const LIST_PREFIX = "- ";

/**
 * Resolves the zero-based line index for a character position inside note content.
 */
export const getLineIndexFromPosition = (
  content: string,
  position: number,
): number => {
  const safePosition = Math.max(0, Math.min(position, content.length));
  const sliced = content.slice(0, safePosition);
  return sliced.length === 0 ? 0 : sliced.split("\n").length - 1;
};

/**
 * Resolves the global character offset where a zero-based line begins.
 */
export const getLineStartPosition = (
  content: string,
  lineIndex: number,
): number => {
  if (lineIndex <= 0) return 0;

  const lines = content.split("\n");
  let cursor = 0;
  for (let index = 0; index < lineIndex; index += 1) {
    cursor += (lines[index] || "").length + 1;
  }

  return cursor;
};

/**
 * Shifts or inherits per-line styles when lines are inserted or removed around a pivot line.
 */
export const remapLineStylesMapByLineCount = (
  previousMap: Record<number, NotesLineStyle>,
  pivotLineIndex: number,
  previousLineCount: number,
  nextLineCount: number,
): Record<number, NotesLineStyle> => {
  if (previousLineCount === nextLineCount) return previousMap;

  const nextMap: Record<number, NotesLineStyle> = {};
  const insertedCount = Math.max(0, nextLineCount - previousLineCount);
  const removedCount = Math.max(0, previousLineCount - nextLineCount);

  Object.entries(previousMap).forEach(([key, style]) => {
    const index = Number(key);

    if (insertedCount > 0) {
      if (index <= pivotLineIndex) {
        nextMap[index] = style;
        return;
      }

      nextMap[index + insertedCount] = style;
      return;
    }

    if (index <= pivotLineIndex) {
      nextMap[index] = style;
      return;
    }

    if (index <= pivotLineIndex + removedCount) return;
    nextMap[index - removedCount] = style;
  });

  if (insertedCount > 0) {
    const styleToInherit =
      previousMap[pivotLineIndex] ||
      previousMap[Math.max(0, pivotLineIndex - 1)] ||
      BASE_LINE_STYLE;

    for (let index = 1; index <= insertedCount; index += 1) {
      nextMap[pivotLineIndex + index] = {
        ...styleToInherit,
      };
    }
  }

  return nextMap;
};

/**
 * Continues bulleted lists on Enter or clears an empty bullet item.
 */
export const applyListAutoBehavior = (
  previousValue: string,
  nextValue: string,
): { value: string; cursor?: number } => {
  if (!nextValue.endsWith("\n")) return { value: nextValue };
  if (nextValue.length <= previousValue.length) return { value: nextValue };

  const lineBeforeBreak = nextValue.slice(0, -1).split("\n").pop() || "";
  if (!lineBeforeBreak.startsWith(LIST_PREFIX)) return { value: nextValue };

  if (/^-\s*$/.test(lineBeforeBreak)) {
    const withoutEmptyBullet = nextValue.slice(
      0,
      -(lineBeforeBreak.length + 1),
    );
    return {
      value: withoutEmptyBullet,
      cursor: withoutEmptyBullet.length,
    };
  }

  const value = `${nextValue}${LIST_PREFIX}`;
  return {
    value,
    cursor: value.length,
  };
};

/**
 * Toggles the `- ` list prefix on a target line and adjusts the cursor offset accordingly.
 */
export const toggleListBulletAtLine = (
  content: string,
  targetLineIndex: number,
  currentSelection: SelectionRange,
): { content: string; selection: SelectionRange; lineIndex: number } => {
  const lines = content.split("\n");
  const lineIndex = Math.max(0, Math.min(targetLineIndex, lines.length - 1));
  const currentLine = lines[lineIndex] || "";
  const lineStart = getLineStartPosition(content, lineIndex);
  const lineCursor = Math.max(0, currentSelection.start - lineStart);

  const hasListPrefix = currentLine.startsWith(LIST_PREFIX);
  const nextLine = hasListPrefix
    ? currentLine.slice(LIST_PREFIX.length)
    : `${LIST_PREFIX}${currentLine}`;
  lines[lineIndex] = nextLine;

  const nextContent = lines.join("\n");
  const nextLineStart = getLineStartPosition(nextContent, lineIndex);
  const adjustedCursor = hasListPrefix
    ? Math.max(0, lineCursor - LIST_PREFIX.length)
    : lineCursor + LIST_PREFIX.length;
  const cursor = nextLineStart + Math.min(adjustedCursor, nextLine.length);

  return {
    content: nextContent,
    selection: { start: cursor, end: cursor },
    lineIndex,
  };
};

/**
 * Removes the current line on Backspace at column 0 and moves focus/cursor to the end of the previous line.
 */
export const removeLineOnBackspaceAtStart = (
  content: string,
  lineIndex: number,
  lineStylesMap: Record<number, NotesLineStyle>,
): {
  content: string;
  lineStylesMap: Record<number, NotesLineStyle>;
  selection: SelectionRange;
  targetLineIndex: number;
} | null => {
  if (lineIndex <= 0) return null;

  const previousLines = content.split("\n");
  if (lineIndex >= previousLines.length) return null;

  const nextLines = previousLines.filter((_, index) => index !== lineIndex);
  const nextContent = nextLines.join("\n");
  const targetLineIndex = Math.max(0, lineIndex - 1);
  const nextStylesMap = remapLineStylesMapByLineCount(
    lineStylesMap,
    targetLineIndex,
    previousLines.length,
    nextLines.length,
  );

  const previousLineStart = getLineStartPosition(nextContent, targetLineIndex);
  const previousLineLength = (nextLines[targetLineIndex] || "").length;
  const cursor = previousLineStart + previousLineLength;

  return {
    content: nextContent,
    lineStylesMap: nextStylesMap,
    selection: { start: cursor, end: cursor },
    targetLineIndex,
  };
};

/**
 * Resolves a concrete React Native text style object from line style config and theme palette.
 */
export const resolveLineTextStyle = (
  styleConfig: NotesLineStyle | undefined,
  palette: { text: string; primary: string; error: string },
): {
  color: string;
  fontSize: number;
  fontWeight: "700" | "400";
  fontStyle: "italic" | "normal";
} => {
  const style = styleConfig || BASE_LINE_STYLE;
  return {
    color:
      style.customColor ||
      [palette.text, palette.primary, palette.error][style.colorLevel],
    fontSize: [14, 17, 20][style.sizeLevel],
    fontWeight: style.bold ? "700" : "400",
    fontStyle: style.italic ? "italic" : "normal",
  };
};

/**
 * Updates a single line's style entry cleanly without mutating the map.
 */
export const updateLineStyleEntry = (
  previousMap: Record<number, NotesLineStyle>,
  lineIndex: number,
  updater: (current: NotesLineStyle) => NotesLineStyle,
): Record<number, NotesLineStyle> => {
  const current = previousMap[lineIndex] || BASE_LINE_STYLE;
  return {
    ...previousMap,
    [lineIndex]: updater(current),
  };
};
