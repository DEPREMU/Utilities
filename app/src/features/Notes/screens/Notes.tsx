import Animated, {
  FadeIn,
  FadeInDown,
  FadeOutDown,
} from "react-native-reanimated";
import {
  View,
  RefreshControl,
  NativeScrollEvent,
  NativeSyntheticEvent,
} from "react-native";
import React, {
  useRef,
  useMemo,
  useState,
  useEffect,
  useCallback,
} from "react";
import { Timers } from "@common";
import NotesCardItem from "@screens/Notes/components/list/NotesCardItem";
import { useLanguage } from "@context/LanguageContext";
import NotesListHeader from "@screens/Notes/components/list/NotesListHeader";
import { useNotesStore } from "@screens/Notes/services/zustand";
import { FAB, Icon, Text } from "react-native-paper";
import useStylesNotesScreen from "@screens/Notes/styles/useStylesNotesScreen";
import NotesSelectionActions from "@screens/Notes/components/list/NotesSelectionActions";

import { getSelectedNoteIds } from "@screens/Notes/services/notesStore";
import { useNotesListModals } from "@screens/Notes/hooks/useNotesListModals";
import { formatNotesWithPreview } from "@screens/Notes/application/notesPresentation";
import { getFormattedDate, memoDeep } from "@utils";

interface NotesProps {
  onSelectedNote: () => void;
}

const formatNotePreviewDate = (date: Date) =>
  getFormattedDate(date, undefined, {
    dateStyle: "short",
    timeStyle: "short",
  });

const Notes: React.FC<NotesProps> = ({ onSelectedNote }) => {
  const { styles, colors } = useStylesNotesScreen();
  const { t } = useLanguage();
  const getAdapters = useNotesStore((s) => s.getAdapters);
  const { feedbackAdapter } = getAdapters();

  const settings = useNotesStore((s) => s.settings);
  const hasOwnPassword = useNotesStore((s) => s.hasOwnPassword);
  const setNotesPassword = useNotesStore((s) => s.setNotesPassword);
  const validateUnlockPassword = useNotesStore((s) => s.validateUnlockPassword);

  const query = useNotesStore((s) => s.query);
  const notes = useNotesStore((s) => s.notes);
  const folders = useNotesStore((s) => s.folders);
  const isLoading = useNotesStore((s) => s.isLoading);
  const isSyncing = useNotesStore((s) => s.isSyncing);
  const syncNotes = useNotesStore((s) => s.syncNotes);
  const hiddenNotes = useNotesStore((s) => s.hiddenNotes);
  const selectedMap = useNotesStore((s) => s.selectedMap);
  const selectedFolderId = useNotesStore((s) => s.selectedFolderId);
  const refresh = useNotesStore((s) => s.refresh);
  const setQuery = useNotesStore((s) => s.setQuery);
  const openNote = useNotesStore((s) => s.openNote);
  const bulkMove = useNotesStore((s) => s.bulkMove);
  const createNote = useNotesStore((s) => s.createNote);
  const bulkDelete = useNotesStore((s) => s.bulkDelete);
  const createFolder = useNotesStore((s) => s.createFolder);
  const bulkSetHidden = useNotesStore((s) => s.bulkSetHidden);
  const bulkSetPinned = useNotesStore((s) => s.bulkSetPinned);
  const bulkSetSyncSource = useNotesStore((s) => s.bulkSetSyncSource);
  const resetSelection = useNotesStore((s) => s.resetSelection);
  const toggleSelection = useNotesStore((s) => s.toggleSelection);
  const setSelectedFolderId = useNotesStore((s) => s.setSelectedFolderId);

  const selectedIds = useMemo(
    () => getSelectedNoteIds(selectedMap),
    [selectedMap],
  );
  const hasSelection = selectedIds.length > 0;

  const [showLockHint, setShowLockHint] = useState<boolean>(false);
  const [isShowingHiddenNotes, setIsShowingHiddenNotes] =
    useState<boolean>(false);
  const [isUnlockRefreshing, setIsUnlockRefreshing] = useState<boolean>(false);
  const [showSearch, setShowSearch] = useState<boolean>(false);

  const unlockTimeoutRef = useRef<number | null>(null);
  const handleScrollRef = useRef(
    (event: NativeSyntheticEvent<NativeScrollEvent>) => {
      setShowLockHint(event.nativeEvent.contentOffset.y < -30);
    },
  );

  const {
    openUnlockModal,
    isTextPromptOpen,
    openMoveNotesModal,
    openCreateFolderModal,
    confirmDeleteSelected,
  } = useNotesListModals({
    folders,
    settings,
    hasOwnPassword,
    feedbackAdapter,
    bulkMove,
    bulkDelete,
    createFolder,
    resetSelection,
    setNotesPassword,
    validateUnlockPassword,
  });

  const selectedCount = selectedIds.length;
  const activeSourceNotes = isShowingHiddenNotes ? hiddenNotes : notes;
  const displayedNotes = useMemo(
    () =>
      formatNotesWithPreview(
        activeSourceNotes,
        t("notes.emptyPreview"),
        formatNotePreviewDate,
      ),
    [activeSourceNotes, t],
  );

  const hasAnySelectedUnpinned = useMemo(
    () => displayedNotes.some((note) => selectedMap[note.id] && !note.isPinned),
    [displayedNotes, selectedMap],
  );

  const syncSourceTarget = useMemo(
    () =>
      displayedNotes.some(
        (note) => selectedMap[note.id] && note.syncSource === "local",
      )
        ? "server"
        : "local",
    [displayedNotes, selectedMap],
  );

  const handleOpenUnlockFlow = useCallback(() => {
    openUnlockModal(() => {
      setIsShowingHiddenNotes(true);
    });
  }, [openUnlockModal]);

  const handleOpenUnlockFlowRef = useRef(handleOpenUnlockFlow);
  handleOpenUnlockFlowRef.current = handleOpenUnlockFlow;

  const handlePullToUnlockRef = useRef(async () => {
    setIsUnlockRefreshing(true);
    handleOpenUnlockFlowRef.current();

    if (unlockTimeoutRef.current) Timers.clearTimeout(unlockTimeoutRef.current);
    unlockTimeoutRef.current = Timers.setTimeout(() => {
      setIsUnlockRefreshing(false);
    }, 200);
  });

  const handleSelectVisibleNote = useCallback(
    (item: (typeof displayedNotes)[number]) => {
      if (hasSelection) {
        toggleSelection(item.id);
        return;
      }

      openNote(item);
      onSelectedNote();
    },
    [hasSelection, onSelectedNote, openNote, toggleSelection],
  );

  const renderItem = useCallback(
    ({
      item,
      index,
    }: {
      item: (typeof displayedNotes)[number];
      index: number;
    }) => (
      <NotesCardItem
        isGrid
        isSelected={!!selectedMap[item.id]}
        title={item.title}
        preview={item.preview}
        previewLines={3}
        dateText={item.formattedUpdatedAt}
        isPinned={item.isPinned}
        isHidden={isShowingHiddenNotes}
        syncSource={item.syncSource}
        animationDelay={Math.min(index, 8) * 35}
        onLongPress={() => toggleSelection(item.id)}
        onPress={() => handleSelectVisibleNote(item)}
      />
    ),
    [
      selectedMap,
      toggleSelection,
      isShowingHiddenNotes,
      handleSelectVisibleNote,
    ],
  );

  const handleCreateNote = useCallback(async () => {
    await createNote(t("notes.untitled"));
    onSelectedNote();
  }, [createNote, onSelectedNote, t]);

  const handleHideSelection = useCallback(() => {
    bulkSetHidden(!isShowingHiddenNotes).catch(() => {});
  }, [bulkSetHidden, isShowingHiddenNotes]);

  const handlePinSelection = useCallback(() => {
    bulkSetPinned(hasAnySelectedUnpinned).catch(() => {});
  }, [bulkSetPinned, hasAnySelectedUnpinned]);

  const handleToggleSyncSourceSelection = useCallback(() => {
    bulkSetSyncSource(syncSourceTarget).catch(() => {});
  }, [bulkSetSyncSource, syncSourceTarget]);

  const handleDeleteSelection = useCallback(() => {
    confirmDeleteSelected(selectedCount);
  }, [confirmDeleteSelected, selectedCount]);

  const handleToggleSearch = useCallback(() => {
    setShowSearch((prev) => !prev);
  }, []);

  const handleExitHiddenNotes = useCallback(() => {
    resetSelection();
    setIsShowingHiddenNotes(false);
  }, [resetSelection]);

  useEffect(() => {
    return () => Timers.clearTimeout(unlockTimeoutRef.current);
  }, []);

  return (
    <Animated.View style={styles.container} entering={FadeInDown.duration(180)}>
      <NotesListHeader
        query={query}
        folders={folders}
        selectedFolderId={selectedFolderId}
        showSearch={showSearch}
        isShowingHiddenNotes={isShowingHiddenNotes}
        syncEnabled={settings.syncEnabled}
        isSyncing={isSyncing}
        onSyncPress={() => {
          void syncNotes({ showFeedback: true });
        }}
        onChangeQuery={setQuery}
        onSelectFolder={setSelectedFolderId}
        onToggleSearch={handleToggleSearch}
        onOpenUnlockModal={handleOpenUnlockFlow}
        onExitHiddenNotes={handleExitHiddenNotes}
        onOpenCreateFolder={openCreateFolderModal}
      />

      {showLockHint && !isShowingHiddenNotes && (
        <Animated.View
          style={styles.lockHintContainer}
          entering={FadeIn.duration(160)}
          exiting={FadeOutDown.duration(140)}
        >
          <Icon source="lock" size={16} color={colors.text} />
          <Text style={styles.lockHintText}>{t("notes.unlockHint")}</Text>
        </Animated.View>
      )}

      <Animated.FlatList
        data={displayedNotes}
        renderItem={renderItem}
        key={isShowingHiddenNotes ? "notes-grid-hidden" : "notes-grid-2"}
        numColumns={2}
        columnWrapperStyle={styles.notesGridRow}
        contentContainerStyle={styles.listContent}
        keyExtractor={(item) => item.id}
        onScroll={handleScrollRef.current}
        refreshControl={
          !isShowingHiddenNotes ? (
            <RefreshControl
              refreshing={isUnlockRefreshing}
              onRefresh={handlePullToUnlockRef.current}
              tintColor={colors.text}
            />
          ) : undefined
        }
        onRefresh={refresh}
        refreshing={isLoading}
        ListEmptyComponent={
          <View style={styles.emptyContainer}>
            <Text style={styles.emptyText}>{t("notes.emptyNotes")}</Text>
          </View>
        }
      />

      {!isTextPromptOpen && !isShowingHiddenNotes && (
        <Animated.View
          exiting={FadeOutDown.duration(140)}
          entering={FadeInDown.duration(200)}
        >
          <FAB
            animated
            icon="plus"
            size="medium"
            style={styles.fab}
            color={colors.background}
            onPress={handleCreateNote}
          />
        </Animated.View>
      )}

      {hasSelection && !isTextPromptOpen && (
        <Animated.View
          exiting={FadeOutDown.duration(140)}
          entering={FadeInDown.duration(200)}
        >
          <NotesSelectionActions
            syncSourceTarget={syncSourceTarget}
            onPin={handlePinSelection}
            onMove={openMoveNotesModal}
            onHide={handleHideSelection}
            onToggleSyncSource={handleToggleSyncSourceSelection}
            onCancel={resetSelection}
            onDelete={handleDeleteSelection}
          />
        </Animated.View>
      )}
    </Animated.View>
  );
};

export default memoDeep(Notes);
