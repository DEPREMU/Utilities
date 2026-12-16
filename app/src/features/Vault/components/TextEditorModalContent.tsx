import {
  View,
  KeyboardAvoidingView,
  TextInput as RNTextInput,
} from "react-native";
import {
  Text,
  Button,
  TextInput,
  IconButton,
  ActivityIndicator,
} from "react-native-paper";
import React, {
  useRef,
  useMemo,
  useState,
  useEffect,
  useCallback,
} from "react";
import { modalRef } from "@refs";
import { FolderFiles } from "@types";
import { useVaultStore } from "@screens/Vault/services/zustand";
import { tTyped, Timers } from "@utils";
import { readVaultTextFile } from "../utils";
import { useStylesVaultScreen } from "../styles/useStylesVaultScreen";

interface TextEditorModalContentProps {
  item: FolderFiles[number];
  hasUnsavedChangesRef: React.RefObject<boolean>;
  styles: ReturnType<typeof useStylesVaultScreen>["styles"];
}

const MAX_HISTORY = 50;

const findMatchIndices = (source: string, query: string): number[] => {
  if (!query) return [];
  const lowerSource = source.toLowerCase();
  const lowerQuery = query.toLowerCase();
  const indices: number[] = [];

  let fromIndex = 0;
  while (fromIndex <= lowerSource.length - lowerQuery.length) {
    const foundIndex = lowerSource.indexOf(lowerQuery, fromIndex);
    if (foundIndex === -1) break;
    indices.push(foundIndex);
    fromIndex = foundIndex + Math.max(1, lowerQuery.length);
  }
  return indices;
};

const TextEditorModalContent: React.FC<TextEditorModalContentProps> = ({
  item,
  styles,
  hasUnsavedChangesRef,
}) => {
  const saveTextFile = useVaultStore((s) => s.saveTextFile);

  const [saving, setSaving] = useState(false);
  const [content, setContent] = useState("");
  const [loading, setLoading] = useState(true);
  const [history, setHistory] = useState<string[]>([""]);
  const [showSearch, setShowSearch] = useState(false);
  const [searchQuery, setSearchQuery] = useState("");
  const [replaceText, setReplaceText] = useState("");
  const [historyIndex, setHistoryIndex] = useState(0);
  const [savedContent, setSavedContent] = useState("");
  const [activeMatchIndex, setActiveMatchIndex] = useState(0);
  const [selection, setSelection] = useState<
    { start: number; end: number } | undefined
  >();

  const editorRef = useRef<React.ComponentRef<typeof RNTextInput> | null>(null);
  const historyTimerRef = useRef<number | null>(null);

  const historyIndexRef = useRef(0);
  useEffect(() => {
    historyIndexRef.current = historyIndex;
  }, [historyIndex]);

  const hasUnsavedChanges = content !== savedContent;
  hasUnsavedChangesRef.current = hasUnsavedChanges;

  const pushHistoryImmediate = useCallback((nextText: string) => {
    Timers.clearTimeout(historyTimerRef.current);
    historyTimerRef.current = null;

    setHistory((prev) => {
      const sliced = prev.slice(0, historyIndexRef.current + 1);
      if (sliced[sliced.length - 1] === nextText) return sliced;
      const appended = [...sliced, nextText];
      return appended.length > MAX_HISTORY
        ? appended.slice(appended.length - MAX_HISTORY)
        : appended;
    });
    setHistoryIndex((prev) => Math.min(prev + 1, MAX_HISTORY - 1));
  }, []);

  const handleChangeContent = useCallback(
    (nextText: string) => {
      setContent(nextText);
      setSelection(undefined);

      Timers.clearTimeout(historyTimerRef.current);
      historyTimerRef.current = Timers.setTimeout(() => {
        pushHistoryImmediate(nextText);
      }, 400);
    },
    [pushHistoryImmediate],
  );

  const canUndo = historyIndex > 0;
  const canRedo = historyIndex < history.length - 1;

  const handleUndo = useCallback(() => {
    Timers.clearTimeout(historyTimerRef.current);
    historyTimerRef.current = null;
    if (!canUndo) return;

    const nextIndex = historyIndex - 1;
    setHistoryIndex(nextIndex);
    setContent(history[nextIndex]);
    setSelection(undefined);
  }, [canUndo, history, historyIndex]);

  const handleRedo = useCallback(() => {
    Timers.clearTimeout(historyTimerRef.current);
    historyTimerRef.current = null;
    if (!canRedo) return;

    const nextIndex = historyIndex + 1;
    setHistoryIndex(nextIndex);
    setContent(history[nextIndex]);
    setSelection(undefined);
  }, [canRedo, history, historyIndex]);

  const handleDiscard = useCallback(() => {
    if (!hasUnsavedChanges) return;

    setContent(savedContent);
    setSelection(undefined);
    pushHistoryImmediate(savedContent);
  }, [savedContent, hasUnsavedChanges, pushHistoryImmediate]);

  const handleSave = useCallback(async () => {
    if (saving || !hasUnsavedChanges) return;
    setSaving(true);
    try {
      const success = await saveTextFile(item, content);
      if (success) {
        setSavedContent(content);
      }
    } finally {
      setSaving(false);
    }
  }, [content, hasUnsavedChanges, item, saveTextFile, saving]);

  const matches = useMemo(
    () => findMatchIndices(content, searchQuery),
    [content, searchQuery],
  );

  const focusMatch = useCallback(
    (index: number) => {
      if (!matches.length || !searchQuery) return;
      const clamped =
        ((index % matches.length) + matches.length) % matches.length;
      const start = matches[clamped];
      setActiveMatchIndex(clamped);
      setSelection({ start, end: start + searchQuery.length });
      editorRef.current?.focus();
    },
    [matches, searchQuery],
  );

  const handleReplaceCurrent = useCallback(() => {
    if (!matches.length || !searchQuery) return;
    const clamped =
      ((activeMatchIndex % matches.length) + matches.length) % matches.length;
    const start = matches[clamped];
    const nextText =
      content.slice(0, start) +
      replaceText +
      content.slice(start + searchQuery.length);

    setContent(nextText);
    pushHistoryImmediate(nextText);
    setSelection({ start, end: start + replaceText.length });
  }, [
    activeMatchIndex,
    content,
    matches,
    pushHistoryImmediate,
    replaceText,
    searchQuery,
  ]);

  const handleReplaceAll = useCallback(() => {
    if (!matches.length || !searchQuery) return;
    let result = "";
    let lastPos = 0;

    for (const start of matches) {
      result += content.slice(lastPos, start) + replaceText;
      lastPos = start + searchQuery.length;
    }
    result += content.slice(lastPos);

    setContent(result);
    pushHistoryImmediate(result);
    setSelection(undefined);
  }, [content, matches, pushHistoryImmediate, replaceText, searchQuery]);

  useEffect(() => {
    let cancelled = false;
    setLoading(true);

    void readVaultTextFile(item.uri).then((loaded) => {
      if (cancelled) return;
      if (loaded === null) {
        modalRef.openSnackBar?.(tTyped("vault.textEditor.readError"));
        setContent("");
        setSavedContent("");
        setHistory([""]);
        setHistoryIndex(0);
      } else {
        setContent(loaded);
        setSavedContent(loaded);
        setHistory([loaded]);
        setHistoryIndex(0);
      }
      setLoading(false);
    });

    return () => {
      cancelled = true;
      Timers.clearTimeout(historyTimerRef.current);
      historyTimerRef.current = null;
    };
  }, [item.uri]);

  useEffect(() => {
    if (matches.length === 0) {
      setActiveMatchIndex(0);
      return;
    }

    if (activeMatchIndex >= matches.length) setActiveMatchIndex(0);
  }, [activeMatchIndex, matches.length]);

  useEffect(() => {
    let cancelled = false;
    setLoading(true);

    void readVaultTextFile(item.uri).then((loaded) => {
      if (cancelled) return;
      if (loaded === null) {
        modalRef.openSnackBar?.(tTyped("vault.textEditor.readError"));
        setContent("");
        setSavedContent("");
        setHistory([""]);
        setHistoryIndex(0);
      } else {
        setContent(loaded);
        setSavedContent(loaded);
        setHistory([loaded]);
        setHistoryIndex(0);
      }
      setLoading(false);
    });

    return () => {
      cancelled = true;
      Timers.clearTimeout(historyTimerRef.current);
      historyTimerRef.current = null;
    };
  }, [item.uri]);

  if (loading)
    return (
      <View style={styles.textEditorLoading}>
        <ActivityIndicator size="large" />
      </View>
    );

  return (
    <KeyboardAvoidingView style={styles.textEditorContainer}>
      <View style={styles.textEditorToolbar}>
        <View style={styles.textEditorToolbarActions}>
          <IconButton icon="undo" disabled={!canUndo} onPress={handleUndo} />

          <IconButton icon="redo" disabled={!canRedo} onPress={handleRedo} />

          <IconButton
            icon="magnify"
            selected={showSearch}
            onPress={() => setShowSearch((prev) => !prev)}
          />

          <IconButton
            icon="restore"
            disabled={!hasUnsavedChanges}
            onPress={handleDiscard}
          />
        </View>

        <Button
          compact
          mode="contained"
          loading={saving}
          onPress={() => handleSave()}
          disabled={!hasUnsavedChanges || saving}
        >
          {tTyped("labels.save")}
        </Button>
      </View>

      {hasUnsavedChanges && (
        <Text style={styles.textEditorStatus}>
          {tTyped("vault.textEditor.unsavedChanges")}
        </Text>
      )}

      {showSearch && (
        <View style={styles.textEditorSearchPanel}>
          <View style={styles.textEditorSearchRow}>
            <TextInput
              dense
              mode="outlined"
              value={searchQuery}
              style={styles.textEditorSearchInput}
              placeholder={tTyped("vault.textEditor.searchPlaceholder")}
              onChangeText={(text) => {
                setSearchQuery(text);
                setActiveMatchIndex(0);
              }}
            />

            <Text style={styles.textEditorMatchCount}>
              {matches.length
                ? `${activeMatchIndex + 1}/${matches.length}`
                : "0/0"}
            </Text>

            <IconButton
              icon="chevron-up"
              size={20}
              disabled={!matches.length}
              onPress={() => focusMatch(activeMatchIndex - 1)}
            />

            <IconButton
              icon="chevron-down"
              size={20}
              disabled={!matches.length}
              onPress={() => focusMatch(activeMatchIndex + 1)}
            />
          </View>

          <View style={styles.textEditorSearchRow}>
            <TextInput
              dense
              mode="outlined"
              value={replaceText}
              style={styles.textEditorSearchInput}
              placeholder={tTyped("vault.textEditor.replacePlaceholder")}
              onChangeText={setReplaceText}
            />

            <Button
              compact
              mode="outlined"
              disabled={!matches.length}
              onPress={handleReplaceCurrent}
            >
              {tTyped("vault.textEditor.replace")}
            </Button>

            <Button
              compact
              mode="contained-tonal"
              disabled={!matches.length}
              onPress={handleReplaceAll}
            >
              {tTyped("vault.textEditor.replaceAll")}
            </Button>
          </View>
        </View>
      )}

      <RNTextInput
        multiline
        ref={editorRef}
        value={content}
        style={styles.textEditorInput}
        selection={selection}
        autoCorrect={false}
        onChangeText={handleChangeContent}
        autoCapitalize="none"
        textAlignVertical="top"
      />
    </KeyboardAvoidingView>
  );
};

export default TextEditorModalContent;
