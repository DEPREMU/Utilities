import {
  TextInputKeyPressEvent,
  TextInputSelectionChangeEvent,
} from "react-native";
import {
  parsePreviewBlocks,
  insertAttachmentMarker,
  countEditableCharacters,
} from "@screens/Notes/domain/noteContent";
import {
  NotesDraft,
  NotesLineStyle,
  SelectionRange,
  BASE_LINE_STYLE,
} from "@screens/Notes/domain/models";
import React, {
  useRef,
  useMemo,
  useState,
  useEffect,
  useCallback,
} from "react";
import {
  getLineStartPosition,
  updateLineStyleEntry,
  applyListAutoBehavior,
  toggleListBulletAtLine,
  getLineIndexFromPosition,
  removeLineOnBackspaceAtStart,
  remapLineStylesMapByLineCount,
} from "@screens/Notes/domain/richTextEditor";
import { Timers } from "@common";

type UseNotesEditorParams = {
  draftNote: NotesDraft | null;
  setDraftNote: React.Dispatch<React.SetStateAction<NotesDraft | null>>;
  isPreviewMode: boolean;
};

/**
 * Manages line-based rich-text editing, selection offsets, bullet behavior, and preview blocks.
 */
export const useNotesEditor = ({
  draftNote,
  setDraftNote,
  isPreviewMode,
}: UseNotesEditorParams) => {
  const [lineStylesMap, setLineStylesMap] = useState<
    Record<number, NotesLineStyle>
  >({});
  const [selection, setSelection] = useState<SelectionRange>({
    start: 0,
    end: 0,
  });
  const [focusedLineIndex, setFocusedLineIndex] = useState<number>(0);
  const [forcedSelection, setForcedSelection] = useState<
    SelectionRange | undefined
  >();

  const draftNoteRef = useRef<NotesDraft | null>(draftNote);
  draftNoteRef.current = draftNote;

  const lineInputsRef = useRef<Record<number, { focus?: () => void } | null>>(
    {},
  );
  const lineSelectionMapRef = useRef<Record<number, SelectionRange>>({});
  const pendingFocusLineIndexRef = useRef<number | null>(null);

  const editableContent = draftNote?.content || "";
  const editableLines = useMemo(
    () => editableContent.split("\n"),
    [editableContent],
  );

  const getLineStyle = useCallback(
    (lineIndex: number): NotesLineStyle =>
      lineStylesMap[lineIndex] || BASE_LINE_STYLE,
    [lineStylesMap],
  );

  const activeLineIndex = useMemo(() => {
    if (focusedLineIndex >= 0) return focusedLineIndex;
    return getLineIndexFromPosition(editableContent, selection.start);
  }, [editableContent, focusedLineIndex, selection.start]);

  const activeLineStyle = useMemo(
    () => getLineStyle(activeLineIndex),
    [activeLineIndex, getLineStyle],
  );

  const editableCharsCount = useMemo(
    () => (draftNote ? countEditableCharacters(editableContent) : 0),
    [draftNote, editableContent],
  );

  const previewBlocks = useMemo(
    () => parsePreviewBlocks(editableContent),
    [editableContent],
  );

  const handleLineSelectionChange = useCallback(
    (lineIndex: number, event: TextInputSelectionChangeEvent) => {
      const lineStart = getLineStartPosition(editableContent, lineIndex);
      const nextSelection = {
        start: lineStart + event.nativeEvent.selection.start,
        end: lineStart + event.nativeEvent.selection.end,
      };

      lineSelectionMapRef.current[lineIndex] = nextSelection;
      setFocusedLineIndex(lineIndex);
      setSelection(nextSelection);
      if (forcedSelection) setForcedSelection(undefined);
    },
    [editableContent, forcedSelection],
  );

  const handleLineFocus = useCallback(
    (lineIndex: number) => {
      setFocusedLineIndex(lineIndex);

      const savedSelection = lineSelectionMapRef.current[lineIndex];
      if (savedSelection) {
        setSelection(savedSelection);
        if (forcedSelection) setForcedSelection(undefined);
        return;
      }

      const lineStart = getLineStartPosition(editableContent, lineIndex);
      const lineLength = (editableLines[lineIndex] || "").length;
      const nextSelection = {
        start: lineStart + lineLength,
        end: lineStart + lineLength,
      };

      lineSelectionMapRef.current[lineIndex] = nextSelection;
      setSelection(nextSelection);
      if (forcedSelection) setForcedSelection(undefined);
    },
    [editableContent, editableLines, forcedSelection],
  );

  const handleLineContentChange = useCallback(
    (lineIndex: number, value: string) => {
      const currentDraft = draftNoteRef.current;
      if (!currentDraft) return;

      const previousLines = currentDraft.content.split("\n");
      const nextLines = [...previousLines];
      nextLines[lineIndex] = value;

      const rawNextContent = nextLines.join("\n");
      const autoResult = applyListAutoBehavior(
        currentDraft.content,
        rawNextContent,
      );
      const nextContent = autoResult.value;
      const previousLineCount = previousLines.length;
      const nextLineCount = nextContent.split("\n").length;

      if (nextLineCount !== previousLineCount) {
        setLineStylesMap((currentMap) =>
          remapLineStylesMapByLineCount(
            currentMap,
            lineIndex,
            previousLineCount,
            nextLineCount,
          ),
        );

        if (nextLineCount > previousLineCount) {
          pendingFocusLineIndexRef.current = Math.min(
            lineIndex + 1,
            nextLineCount - 1,
          );
        }
      }

      if (typeof autoResult.cursor === "number") {
        const nextSelection = {
          start: autoResult.cursor,
          end: autoResult.cursor,
        };
        pendingFocusLineIndexRef.current = getLineIndexFromPosition(
          nextContent,
          autoResult.cursor,
        );
        setSelection(nextSelection);
        setForcedSelection(nextSelection);
      }

      setDraftNote((prev) => (prev ? { ...prev, content: nextContent } : prev));
    },
    [setDraftNote],
  );

  const handleLineBackspaceEmpty = useCallback(
    (lineIndex: number, event: TextInputKeyPressEvent) => {
      if (event.nativeEvent.key !== "Backspace") return;
      if (lineIndex <= 0) return;

      const lineSelection = lineSelectionMapRef.current[lineIndex];
      const lineStart = getLineStartPosition(editableContent, lineIndex);
      const localStart = (lineSelection?.start ?? lineStart) - lineStart;
      const localEnd = (lineSelection?.end ?? lineStart) - lineStart;

      if (localStart !== 0 || localEnd !== 0) return;

      const currentDraft = draftNoteRef.current;
      if (!currentDraft) return;

      lineInputsRef.current[lineIndex - 1]?.focus?.();

      const mergeResult = removeLineOnBackspaceAtStart(
        currentDraft.content,
        lineIndex,
        lineStylesMap,
      );
      if (!mergeResult) return;

      setLineStylesMap(mergeResult.lineStylesMap);
      pendingFocusLineIndexRef.current = mergeResult.targetLineIndex;
      setFocusedLineIndex(mergeResult.targetLineIndex);
      lineSelectionMapRef.current[mergeResult.targetLineIndex] =
        mergeResult.selection;
      setSelection(mergeResult.selection);
      setForcedSelection(mergeResult.selection);

      setDraftNote((prev) =>
        prev ? { ...prev, content: mergeResult.content } : prev,
      );
    },
    [editableContent, lineStylesMap, setDraftNote],
  );

  const insertListInDraft = useCallback(() => {
    const currentDraft = draftNoteRef.current;
    if (!currentDraft) return;

    const lines = currentDraft.content.split("\n");
    const targetLineIndex = Math.max(
      0,
      Math.min(activeLineIndex, lines.length - 1),
    );
    const activeSelection =
      lineSelectionMapRef.current[targetLineIndex] || selection;

    const updated = toggleListBulletAtLine(
      currentDraft.content,
      targetLineIndex,
      activeSelection,
    );

    setFocusedLineIndex(updated.lineIndex);
    lineSelectionMapRef.current[updated.lineIndex] = updated.selection;
    setSelection(updated.selection);
    setForcedSelection(updated.selection);
    setDraftNote((prev) =>
      prev ? { ...prev, content: updated.content } : prev,
    );
  }, [activeLineIndex, selection, setDraftNote]);

  const insertAttachmentInDraft = useCallback(
    (attachmentId: string) => {
      setDraftNote((prev) =>
        prev
          ? {
              ...prev,
              content: insertAttachmentMarker(
                prev.content,
                attachmentId,
                selection,
              ),
            }
          : prev,
      );
    },
    [selection, setDraftNote],
  );

  const resolveLineSelection = useCallback(
    (lineIndex: number): SelectionRange | undefined => {
      if (!forcedSelection) return undefined;

      const lineStart = getLineStartPosition(editableContent, lineIndex);
      const lineValue = editableLines[lineIndex] || "";
      const lineEnd = lineStart + lineValue.length;

      if (forcedSelection.start < lineStart || forcedSelection.end > lineEnd) {
        return undefined;
      }

      return {
        start: forcedSelection.start - lineStart,
        end: forcedSelection.end - lineStart,
      };
    },
    [editableContent, editableLines, forcedSelection],
  );

  const toggleActiveBold = useCallback(() => {
    setLineStylesMap((prev) =>
      updateLineStyleEntry(prev, activeLineIndex, (current) => ({
        ...current,
        bold: !current.bold,
      })),
    );
  }, [activeLineIndex]);

  const toggleActiveItalic = useCallback(() => {
    setLineStylesMap((prev) =>
      updateLineStyleEntry(prev, activeLineIndex, (current) => ({
        ...current,
        italic: !current.italic,
      })),
    );
  }, [activeLineIndex]);

  const cycleActiveSizeLevel = useCallback(() => {
    setLineStylesMap((prev) =>
      updateLineStyleEntry(prev, activeLineIndex, (current) => ({
        ...current,
        sizeLevel: ((current.sizeLevel + 1) % 3) as 0 | 1 | 2,
      })),
    );
  }, [activeLineIndex]);

  const setActiveCustomColor = useCallback(
    (hex: string) => {
      setLineStylesMap((prev) =>
        updateLineStyleEntry(prev, activeLineIndex, (current) => ({
          ...current,
          customColor: hex,
        })),
      );
    },
    [activeLineIndex],
  );

  const registerLineInputRef = useCallback(
    (lineIndex: number, instance: unknown) => {
      lineInputsRef.current[lineIndex] =
        (instance as { focus?: () => void } | null) || null;
    },
    [],
  );

  useEffect(() => {
    setLineStylesMap({});
    lineSelectionMapRef.current = {};
    pendingFocusLineIndexRef.current = null;
    setFocusedLineIndex(0);
    setSelection({ start: 0, end: 0 });
    setForcedSelection(undefined);
  }, [draftNote?.id]);

  useEffect(() => {
    const targetLineIndex = pendingFocusLineIndexRef.current;
    if (targetLineIndex === null || isPreviewMode) return;

    const timeoutId = Timers.setTimeout(() => {
      lineInputsRef.current[targetLineIndex]?.focus?.();
      pendingFocusLineIndexRef.current = null;
    }, 0);

    return () => Timers.clearTimeout(timeoutId);
  }, [editableLines, isPreviewMode]);

  return {
    editableLines,
    previewBlocks,
    editableContent,
    activeLineStyle,
    editableCharsCount,
    getLineStyle,
    handleLineFocus,
    toggleActiveBold,
    insertListInDraft,
    toggleActiveItalic,
    resolveLineSelection,
    registerLineInputRef,
    cycleActiveSizeLevel,
    setActiveCustomColor,
    handleLineContentChange,
    insertAttachmentInDraft,
    handleLineBackspaceEmpty,
    handleLineSelectionChange,
  };
};
