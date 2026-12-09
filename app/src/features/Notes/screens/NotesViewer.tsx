import {
  NotesAttachment,
  NotesDocumentAppearance,
  NotesResolvedAttachment,
} from "@types";
import {
  NotesEditorLabels,
  NotesEditorThemePalette,
  NotesRichEditorDomHandle,
} from "@screens/Notes/components/editor/editorTypes";
import {
  mapAttachmentType,
  resolveMimeTypeFromFile,
  getAttachmentPreviewKind,
} from "@screens/Notes/domain/attachments";
import React, {
  useRef,
  useMemo,
  useState,
  useEffect,
  useCallback,
} from "react";
import {
  findNoteById,
  exportDocumentToMarkdown,
  parseNoteDocumentEnvelope,
  extractPlainTextFromDocument,
  serializeNoteDocumentEnvelope,
} from "@screens/Notes/domain/noteDocument";
import { Timers } from "@common";
import { Icon, Text } from "react-native-paper";
import { useLanguage } from "@context/LanguageContext";
import NotesStyleModal from "@screens/Notes/components/viewer/NotesStyleModal";
import { useNotesStore } from "@screens/Notes/services/zustand";
import NotesViewerHeader from "@screens/Notes/components/viewer/NotesViewerHeader";
import NotesRichEditorDom from "@screens/Notes/components/editor/NotesRichEditorDom";
import useStylesNotesScreen from "@screens/Notes/styles/useStylesNotesScreen";
import NotesAudioRecorderBar from "@screens/Notes/components/viewer/NotesAudioRecorderBar";
import NotesAudioChoiceModal from "@screens/Notes/components/viewer/NotesAudioChoiceModal";
import { ColorFormatsObject } from "reanimated-color-picker";
import { useNotesAudioPlayer } from "@screens/Notes/hooks/useNotesAudioPlayer";
import { KeyboardAvoidingView } from "react-native-keyboard-controller";
import { useNotesAudioRecorder } from "@screens/Notes/hooks/useNotesAudioRecorder";
import NotesTextColorPickerModal from "@screens/Notes/components/viewer/NotesTextColorPickerModal";
import { AppState, Linking, View } from "react-native";
import NotesAttachmentPreviewModal from "@screens/Notes/components/viewer/NotesAttachmentPreviewModal";
import { DEFAULT_DOCUMENT_APPEARANCE } from "@screens/Notes/domain/models";
import Animated, { FadeInDown, FadeOutDown } from "react-native-reanimated";
import { getFormattedDate, memoDeep, REPLACERS, tTyped } from "@utils";

interface NotesViewerProps {
  onBackToList: () => void;
}

const AUTO_SAVE_DELAY_MS = 750;

const NotesViewer: React.FC<NotesViewerProps> = ({ onBackToList }) => {
  const { t } = useLanguage();
  const { styles, colors, isLight } = useStylesNotesScreen();
  const getAdapters = useNotesStore((s) => s.getAdapters);
  const {
    filePicker,
    shareAdapter,
    feedbackAdapter,
    audioPlayerFactory,
    createAudioRecorder,
    attachmentPreviewResolver,
  } = getAdapters();

  const draftNote = useNotesStore((s) => s.draftNote);
  const isSaving = useNotesStore((s) => s.isSaving);
  const draftSource = useNotesStore((s) =>
    findNoteById(s.notes, s.hiddenNotes, s.draftNote?.id),
  );
  const closeNote = useNotesStore((s) => s.closeNote);
  const saveDraft = useNotesStore((s) => s.saveDraft);
  const pinNoteById = useNotesStore((s) => s.pinNoteById);
  const setDraftNote = useNotesStore((s) => s.setDraftNote);
  const hideNoteById = useNotesStore((s) => s.hideNoteById);
  const deleteNoteById = useNotesStore((s) => s.deleteNoteById);
  const attachToDraft = useNotesStore((s) => s.attachToDraft);
  const setNoteSyncSource = useNotesStore((s) => s.setNoteSyncSource);

  const editorDomRef = useRef<NotesRichEditorDomHandle | null>(null);
  const autoSaveTimerRef = useRef<number | null>(null);
  const pendingAttachmentIdsRef = useRef<Set<string>>(new Set());
  const lastSavedSnapshotRef = useRef<{
    id: string;
    title: string;
    content: string;
  } | null>(null);

  const [menuVisible, setMenuVisible] = useState<boolean>(false);
  const [canUndo, setCanUndo] = useState<boolean>(false);
  const [canRedo, setCanRedo] = useState<boolean>(false);
  const [isDirty, setIsDirty] = useState<boolean>(false);
  const [showStyleModal, setShowStyleModal] = useState<boolean>(false);
  const [showAudioChoiceModal, setShowAudioChoiceModal] =
    useState<boolean>(false);
  const [showTextColorPicker, setShowTextColorPicker] =
    useState<boolean>(false);
  const [textColorPickerValue, setTextColorPickerValue] = useState<string>(
    colors.text,
  );
  const [openedAttachment, setOpenedAttachment] =
    useState<NotesAttachment | null>(null);
  const [openedAttachmentText, setOpenedAttachmentText] = useState<
    string | null
  >(null);
  const [resolvedAttachmentsMap, setResolvedAttachmentsMap] = useState<
    Record<string, NotesResolvedAttachment>
  >({});

  const {
    toggleTrack: toggleInlineAudioTrack,
    stopAndClear: stopInlineAudio,
    playbackState: inlineAudioState,
  } = useNotesAudioPlayer(audioPlayerFactory);
  const {
    loadSource: loadModalAudioSource,
    playbackState: modalAudioState,
    togglePlayback: toggleModalAudioPlayback,
  } = useNotesAudioPlayer(audioPlayerFactory);

  const flushAutoSaveTimer = useCallback(() => {
    Timers.clearTimeout(autoSaveTimerRef.current);
    autoSaveTimerRef.current = null;
  }, []);

  const persistIfDirty = useCallback(
    async (options?: { closeDraft?: boolean }) => {
      flushAutoSaveTimer();
      const current = useNotesStore.getState().draftNote;
      if (!current) return;

      const snapshot = {
        id: current.id,
        title: current.title,
        content: current.content,
      };
      await saveDraft({
        ...options,
        ignoreRemovedAttachmentIds: new Set(pendingAttachmentIdsRef.current),
      });
      lastSavedSnapshotRef.current = snapshot;

      const latest = useNotesStore.getState().draftNote;
      if (
        !latest ||
        (latest.title === snapshot.title && latest.content === snapshot.content)
      ) {
        setIsDirty(false);
      }
    },
    [flushAutoSaveTimer, saveDraft],
  );

  const scheduleAutoSave = useCallback(() => {
    flushAutoSaveTimer();
    const timerId = Timers.setTimeout(() => {
      void persistIfDirty();
    }, AUTO_SAVE_DELAY_MS);
    autoSaveTimerRef.current = timerId as unknown as number;
  }, [flushAutoSaveTimer, persistIfDirty]);

  const combinedAttachments = useMemo(() => {
    const byId = new Map<string, NotesAttachment>();
    (draftSource?.attachments || []).forEach((item) => byId.set(item.id, item));
    (draftNote?.attachments || []).forEach((item) => byId.set(item.id, item));
    return Array.from(byId.values());
  }, [draftNote?.attachments, draftSource?.attachments]);

  useEffect(() => {
    let canceled = false;
    if (combinedAttachments.length === 0) {
      setResolvedAttachmentsMap({});
      return () => {
        canceled = true;
      };
    }

    const resolveAll = async () => {
      const entries = await Promise.all(
        combinedAttachments.map(async (item) => {
          const resolved =
            await attachmentPreviewResolver.resolveAttachmentForEditor(item);
          return [item.id, resolved] as const;
        }),
      );
      if (canceled) return;
      setResolvedAttachmentsMap(Object.fromEntries(entries));
    };

    void resolveAll();
    return () => {
      canceled = true;
    };
  }, [attachmentPreviewResolver, combinedAttachments]);

  const insertAttachedMediaIntoEditor = useCallback(
    async (savedAttachment: NotesAttachment) => {
      pendingAttachmentIdsRef.current.add(savedAttachment.id);
      const [resolved, preview] = await Promise.all([
        attachmentPreviewResolver.resolveAttachmentForEditor(savedAttachment),
        attachmentPreviewResolver.extractInitialPreview(savedAttachment),
      ]);

      setResolvedAttachmentsMap((prev) => ({
        ...prev,
        [savedAttachment.id]: resolved,
      }));

      editorDomRef.current?.insertUploadedAttachment(
        JSON.stringify(savedAttachment),
        preview.previewText ?? resolved.previewText ?? null,
        preview.pageCount ?? resolved.pageCount ?? null,
      );
      setIsDirty(true);
      scheduleAutoSave();
    },
    [attachmentPreviewResolver, scheduleAutoSave],
  );

  const handleAudioAttached = useCallback(
    (savedAttachment: NotesAttachment) => {
      flushAutoSaveTimer();
      void insertAttachedMediaIntoEditor(savedAttachment);
    },
    [flushAutoSaveTimer, insertAttachedMediaIntoEditor],
  );

  const recorder = useNotesAudioRecorder({
    createAudioRecorder,
    feedbackAdapter,
    onAttachAudio: attachToDraft,
    onAudioAttached: handleAudioAttached,
  });

  const handleAttach = useCallback(
    async (category: "image" | "audio" | "document") => {
      if (!draftNote) return;

      const file = await filePicker.pickAttachment(category);
      if (!file) return;

      flushAutoSaveTimer();

      const mimeType = resolveMimeTypeFromFile({
        name: file.name,
        mimeType: file.mimeType,
      });

      const inserted = await attachToDraft({
        uri: file.uri,
        name: file.name,
        type: mapAttachmentType(mimeType, file.name),
        mimeType,
        size: file.size,
      });

      if (!inserted) return;
      await insertAttachedMediaIntoEditor(inserted);
    },
    [
      attachToDraft,
      draftNote,
      filePicker,
      flushAutoSaveTimer,
      insertAttachedMediaIntoEditor,
    ],
  );

  const handleInsertExternalFile = useCallback(
    (
      uri: string,
      name: string,
      mimeType: string | null,
      size: number | null,
    ) => {
      const insertAsync = async () => {
        try {
          if (!useNotesStore.getState().draftNote) return;
          flushAutoSaveTimer();
          const resolvedMime = resolveMimeTypeFromFile({ name, mimeType });
          const inserted = await attachToDraft({
            uri,
            name,
            type: mapAttachmentType(resolvedMime, name),
            mimeType: resolvedMime,
            size,
          });
          if (!inserted) return;
          await insertAttachedMediaIntoEditor(inserted);
        } finally {
          if (uri.startsWith("blob:")) {
            URL.revokeObjectURL(uri);
          }
        }
      };

      void insertAsync();
    },
    [attachToDraft, flushAutoSaveTimer, insertAttachedMediaIntoEditor],
  );

  const handleRequestReplaceImage = useCallback(
    (targetAttachmentId: string) => {
      const replaceAsync = async () => {
        if (!useNotesStore.getState().draftNote) return;
        const file = await filePicker.pickAttachment("image");
        if (!file) return;

        flushAutoSaveTimer();

        const mimeType = resolveMimeTypeFromFile({
          name: file.name,
          mimeType: file.mimeType,
        });
        const inserted = await attachToDraft({
          uri: file.uri,
          name: file.name,
          type: mapAttachmentType(mimeType, file.name),
          mimeType,
          size: file.size,
        });
        if (!inserted) return;

        pendingAttachmentIdsRef.current.add(inserted.id);
        const resolved =
          await attachmentPreviewResolver.resolveAttachmentForEditor(inserted);
        setResolvedAttachmentsMap((prev) => ({
          ...prev,
          [inserted.id]: resolved,
        }));

        editorDomRef.current?.replaceImageAttachment(
          targetAttachmentId,
          JSON.stringify(inserted),
        );
        setIsDirty(true);
        scheduleAutoSave();
      };

      void replaceAsync();
    },
    [
      attachToDraft,
      attachmentPreviewResolver,
      filePicker,
      flushAutoSaveTimer,
      scheduleAutoSave,
    ],
  );

  const handleChooseRecordAudio = useCallback(async () => {
    const ready = await recorder.prepareRecorder();
    if (!ready) return;
    setShowAudioChoiceModal(false);
  }, [recorder]);

  const handleChooseSelectAudio = useCallback(async () => {
    setShowAudioChoiceModal(false);
    await handleAttach("audio");
  }, [handleAttach]);

  const handleAttachImage = useCallback(() => {
    void handleAttach("image");
  }, [handleAttach]);

  const handleAttachDocument = useCallback(() => {
    void handleAttach("document");
  }, [handleAttach]);

  const handleTitleChange = useCallback(
    (nextTitle: string) => {
      setDraftNote((prev) => (prev ? { ...prev, title: nextTitle } : prev));
      setIsDirty(true);
      scheduleAutoSave();
    },
    [scheduleAutoSave, setDraftNote],
  );

  const handleDocumentChange = useCallback(
    (nextSerializedContent: string, nextUndo: boolean, nextRedo: boolean) => {
      pendingAttachmentIdsRef.current.forEach((id) => {
        if (nextSerializedContent.includes(id)) {
          pendingAttachmentIdsRef.current.delete(id);
        }
      });
      setCanUndo(nextUndo);
      setCanRedo(nextRedo);
      setDraftNote((prev) =>
        prev ? { ...prev, content: nextSerializedContent } : prev,
      );
      setIsDirty(true);
      scheduleAutoSave();
    },
    [scheduleAutoSave, setDraftNote],
  );

  const handleHistoryStateChange = useCallback(
    (nextUndo: boolean, nextRedo: boolean) => {
      setCanUndo(nextUndo);
      setCanRedo(nextRedo);
    },
    [],
  );

  const handleChangeAppearance = useCallback(
    (nextAppearance: NotesDocumentAppearance) => {
      setDraftNote((prev) => {
        if (!prev) return prev;
        const envelope = parseNoteDocumentEnvelope(
          prev.content,
          prev.attachments,
        );
        const nextContent = serializeNoteDocumentEnvelope({
          ...envelope,
          appearance: nextAppearance,
        });
        return { ...prev, content: nextContent };
      });
      setIsDirty(true);
      scheduleAutoSave();
    },
    [scheduleAutoSave, setDraftNote],
  );

  const handleBackPress = useCallback(() => {
    const finishBack = async () => {
      if (isDirty) {
        await persistIfDirty({ closeDraft: true });
      } else {
        flushAutoSaveTimer();
        closeNote();
      }
      onBackToList();
    };
    void finishBack();
  }, [closeNote, flushAutoSaveTimer, isDirty, onBackToList, persistIfDirty]);

  const handleMenuSave = useCallback(() => {
    setMenuVisible(false);
    void persistIfDirty();
  }, [persistIfDirty]);

  const handleMenuHide = useCallback(() => {
    if (!draftNote?.id) return;
    setMenuVisible(false);
    const hideAsync = async () => {
      if (isDirty) await persistIfDirty();
      await hideNoteById(draftNote.id);
      onBackToList();
    };
    void hideAsync();
  }, [draftNote?.id, hideNoteById, isDirty, onBackToList, persistIfDirty]);

  const handleMenuPin = useCallback(() => {
    if (!draftNote?.id) return;
    setMenuVisible(false);
    void pinNoteById(draftNote.id, !draftSource?.isPinned);
  }, [draftNote?.id, draftSource?.isPinned, pinNoteById]);

  const handleMenuToggleSyncSource = useCallback(() => {
    if (!draftNote?.id) return;
    setMenuVisible(false);
    const nextSource = draftNote.syncSource === "server" ? "local" : "server";
    void setNoteSyncSource(draftNote.id, nextSource);
  }, [draftNote?.id, draftNote?.syncSource, setNoteSyncSource]);

  const handleMenuDelete = useCallback(() => {
    if (!draftNote?.id) return;
    setMenuVisible(false);
    feedbackAdapter.confirmDelete({
      title: tTyped("notes.deleteNotesTitle"),
      message: tTyped("notes.deleteSelectedMessage", { count: "1" }),
      cancelLabel: tTyped("labels.cancel"),
      confirmLabel: tTyped("common.delete"),
      onConfirm: async () => {
        flushAutoSaveTimer();
        await deleteNoteById(draftNote.id);
        onBackToList();
      },
    });
  }, [
    deleteNoteById,
    draftNote?.id,
    feedbackAdapter,
    flushAutoSaveTimer,
    onBackToList,
  ]);

  const handleShareDraft = useCallback(() => {
    if (!draftNote) return;
    const shareAsync = async () => {
      const plain = extractPlainTextFromDocument(
        draftNote.content,
        combinedAttachments,
      );
      const shareText = plain
        ? `${draftNote.title}\n\n${plain}`
        : draftNote.title;
      const outcome = await shareAdapter.shareNoteText(
        draftNote.title,
        shareText,
      );
      if (outcome === "copied") {
        feedbackAdapter.showAlert(tTyped("whatsappStickers.copied"));
      }
    };
    void shareAsync();
  }, [combinedAttachments, draftNote, feedbackAdapter, shareAdapter]);

  const handleExportMarkdown = useCallback(() => {
    setMenuVisible(false);
    if (!draftNote) return;
    const exportAsync = async () => {
      const markdown = exportDocumentToMarkdown(
        draftNote.title,
        draftNote.content,
      );
      const outcome = await shareAdapter.shareNoteText(
        draftNote.title,
        markdown,
      );
      if (outcome === "copied") {
        feedbackAdapter.showAlert(tTyped("whatsappStickers.copied"));
      }
    };
    void exportAsync();
  }, [draftNote, feedbackAdapter, shareAdapter]);

  const handleOpenAttachment = useCallback(
    (attachmentId: string) => {
      const target =
        combinedAttachments.find((item) => item.id === attachmentId) ?? null;
      setOpenedAttachment(target);
    },
    [combinedAttachments],
  );

  const handleToggleAudio = useCallback(
    (attachmentId: string) => {
      const target = combinedAttachments.find(
        (item) => item.id === attachmentId,
      );
      if (!target || getAttachmentPreviewKind(target) !== "audio") return;
      void toggleInlineAudioTrack(target.id, target.uri);
    },
    [combinedAttachments, toggleInlineAudioTrack],
  );

  const handleOpenExternalLink = useCallback((url: string) => {
    if (REPLACERS.isWeb && typeof window !== "undefined") {
      window.open(url, "_blank", "noopener,noreferrer");
      return;
    }
    Linking.openURL(url).catch(() => {});
  }, []);

  const handleRequestCustomColor = useCallback(
    (currentColor: string) => {
      setTextColorPickerValue(currentColor || colors.text);
      setShowTextColorPicker(true);
    },
    [colors.text],
  );

  const handlePickTextColor = useCallback((pickedColor: ColorFormatsObject) => {
    setTextColorPickerValue(pickedColor.hex);
    editorDomRef.current?.applyCustomTextColor(pickedColor.hex);
  }, []);

  const handleShareAttachment = useCallback(async () => {
    if (!openedAttachment) return;
    await shareAdapter.shareAttachment(openedAttachment);
  }, [openedAttachment, shareAdapter]);

  const openedAttachmentAudioId =
    openedAttachment && getAttachmentPreviewKind(openedAttachment) === "audio"
      ? openedAttachment.id
      : null;
  const openedAttachmentAudioUri = openedAttachmentAudioId
    ? openedAttachment?.uri || null
    : null;

  useEffect(() => {
    loadModalAudioSource(openedAttachmentAudioId, openedAttachmentAudioUri);
  }, [loadModalAudioSource, openedAttachmentAudioId, openedAttachmentAudioUri]);

  useEffect(() => {
    let canceled = false;
    if (
      !openedAttachment ||
      getAttachmentPreviewKind(openedAttachment) !== "text"
    ) {
      setOpenedAttachmentText(null);
      return () => {
        canceled = true;
      };
    }

    attachmentPreviewResolver
      .readFullTextContent(openedAttachment)
      .then((content) => {
        if (!canceled) {
          setOpenedAttachmentText(content ?? "");
        }
      })
      .catch(() => {
        if (!canceled) setOpenedAttachmentText("");
      });

    return () => {
      canceled = true;
    };
  }, [attachmentPreviewResolver, openedAttachment]);

  const resetControlsRef = useRef({
    flushAutoSaveTimer,
    stopInlineAudio,
    resetRecording: recorder.resetRecording,
  });
  resetControlsRef.current = {
    flushAutoSaveTimer,
    stopInlineAudio,
    resetRecording: recorder.resetRecording,
  };

  useEffect(() => {
    resetControlsRef.current.flushAutoSaveTimer();
    pendingAttachmentIdsRef.current.clear();
    setShowStyleModal(false);
    setShowTextColorPicker(false);
    setOpenedAttachment(null);
    setMenuVisible(false);
    setIsDirty(false);
    setCanUndo(false);
    setCanRedo(false);
    resetControlsRef.current.stopInlineAudio();
    resetControlsRef.current.resetRecording().catch(() => {});

    const currentDraft = useNotesStore.getState().draftNote;
    if (currentDraft) {
      lastSavedSnapshotRef.current = {
        id: currentDraft.id,
        title: currentDraft.title,
        content: currentDraft.content,
      };
    } else {
      lastSavedSnapshotRef.current = null;
    }
  }, [draftNote?.id]);

  useEffect(() => {
    const subscription = AppState.addEventListener("change", (nextState) => {
      if (nextState !== "active" && isDirty) {
        void persistIfDirty();
      }
    });

    return () => {
      subscription.remove();
    };
  }, [isDirty, persistIfDirty]);

  useEffect(() => {
    return () => {
      flushAutoSaveTimer();
    };
  }, [flushAutoSaveTimer]);

  const appearance = useMemo(() => {
    if (!draftNote) return { ...DEFAULT_DOCUMENT_APPEARANCE };
    return (
      parseNoteDocumentEnvelope(draftNote.content, combinedAttachments)
        .appearance || { ...DEFAULT_DOCUMENT_APPEARANCE }
    );
  }, [combinedAttachments, draftNote]);

  const themePalette = useMemo<NotesEditorThemePalette>(
    () => ({
      background: colors.background,
      secondary: colors.secondary,
      accent: colors.accent,
      primary: colors.primary,
      text: colors.text,
      border: colors.border,
      error: colors.error,
      isLight,
    }),
    [colors, isLight],
  );

  const editorLabels = useMemo<NotesEditorLabels>(
    () => ({
      titlePlaceholder: t("notes.untitled"),
      draftPlaceholder: t("notes.draftPlaceholder"),
      chars: t("notes.chars"),
      words: t("notes.words"),
      saved: t("notes.saved"),
      saving: t("notes.saving"),
      unsaved: t("notes.unsaved"),
      now: t("notes.now"),
      undo: t("notes.undo"),
      redo: t("notes.redo"),
      bold: t("notes.bold"),
      italic: t("notes.italic"),
      underline: t("notes.underline"),
      strikethrough: t("notes.strikethrough"),
      heading1: t("notes.heading1"),
      heading2: t("notes.heading2"),
      heading3: t("notes.heading3"),
      paragraph: t("notes.paragraph"),
      bulletList: t("notes.bulletList"),
      numberedList: t("notes.numberedList"),
      taskList: t("notes.taskList"),
      blockquote: t("notes.blockquote"),
      divider: t("notes.divider"),
      link: t("notes.link"),
      linkUrlLabel: t("notes.linkUrlLabel"),
      linkTextLabel: t("notes.linkTextLabel"),
      linkPlaceholder: t("notes.linkPlaceholder"),
      removeLink: t("notes.removeLink"),
      apply: t("notes.apply"),
      alignLeft: t("notes.alignLeft"),
      alignCenter: t("notes.alignCenter"),
      alignRight: t("notes.alignRight"),
      alignJustify: t("notes.alignJustify"),
      textColor: t("notes.textColor"),
      clearFormatting: t("notes.clearFormatting"),
      image: t("notes.image"),
      document: t("notes.document"),
      audio: t("notes.audio"),
      imageCaptionPlaceholder: t("notes.imageCaptionPlaceholder"),
      imageWidthSmall: t("notes.imageWidthSmall"),
      imageWidthMedium: t("notes.imageWidthMedium"),
      imageWidthFull: t("notes.imageWidthFull"),
      replaceImage: t("notes.replaceImage"),
      removeBlock: t("notes.removeBlock"),
      viewFullscreen: t("notes.viewFullscreen"),
      attachmentLoading: t("notes.attachmentLoading"),
      attachmentMissing: t("notes.attachmentMissing"),
      openExternal: t("notes.openExternal"),
      indent: t("notes.indent"),
      outdent: t("notes.outdent"),
      code: t("notes.code"),
      pagesLabel: t("notes.pagesCount", { count: "{{count}}" }),
      customColorLabel: t("colors.selectColor"),
    }),
    [t],
  );

  const attachmentsJson = useMemo(
    () => JSON.stringify(Object.values(resolvedAttachmentsMap)),
    [resolvedAttachmentsMap],
  );

  const audioStateJson = useMemo(
    () => JSON.stringify(inlineAudioState),
    [inlineAudioState],
  );

  const updatedAtLabel = useMemo(() => {
    if (!draftSource?.updatedAt) return t("notes.now");
    return getFormattedDate(new Date(draftSource.updatedAt), undefined, {
      dateStyle: "medium",
      timeStyle: "short",
    });
  }, [draftSource?.updatedAt, t]);

  if (!draftNote) {
    return (
      <Animated.View
        style={styles.emptyContainerViewer}
        entering={FadeInDown.duration(180)}
        exiting={FadeOutDown.duration(140)}
      >
        <Icon source="note-outline" size={48} color={colors.text} />
        <Text style={styles.emptyText}>{t("notes.viewerEmpty")}</Text>
      </Animated.View>
    );
  }

  const saveStatus: "saved" | "saving" | "unsaved" = isSaving
    ? "saving"
    : isDirty
      ? "unsaved"
      : "saved";

  return (
    <Animated.View
      style={styles.viewerContainer}
      entering={FadeInDown.duration(180)}
      exiting={FadeOutDown.duration(140)}
    >
      <NotesViewerHeader
        canUndo={canUndo}
        canRedo={canRedo}
        isPinned={Boolean(draftSource?.isPinned)}
        syncSource={draftNote.syncSource}
        menuVisible={menuVisible}
        onUndo={() => editorDomRef.current?.undo()}
        onRedo={() => editorDomRef.current?.redo()}
        onBackPress={handleBackPress}
        onSharePress={handleShareDraft}
        onOpenStyleModal={() => setShowStyleModal(true)}
        onOpenMenu={() => setMenuVisible(true)}
        onCloseMenu={() => setMenuVisible(false)}
        onMenuSave={handleMenuSave}
        onMenuHide={handleMenuHide}
        onMenuPin={handleMenuPin}
        onMenuToggleSyncSource={handleMenuToggleSyncSource}
        onMenuExportMarkdown={handleExportMarkdown}
        onMenuDelete={handleMenuDelete}
      />

      <KeyboardAvoidingView
        behavior="padding"
        style={styles.editorDomContainer}
      >
        <View style={styles.editorDomSurface}>
          <NotesRichEditorDom
            ref={editorDomRef}
            dom={{
              scrollEnabled: false,
              nestedScrollEnabled: true,
            }}
            noteId={draftNote.id}
            title={draftNote.title}
            serializedContent={draftNote.content}
            updatedAtLabel={updatedAtLabel}
            saveStatus={saveStatus}
            attachmentsJson={attachmentsJson}
            audioStateJson={audioStateJson}
            themePalette={themePalette}
            labels={editorLabels}
            onTitleChange={handleTitleChange}
            onDocumentChange={handleDocumentChange}
            onHistoryStateChange={handleHistoryStateChange}
            onRequestPickImage={handleAttachImage}
            onRequestPickDocument={handleAttachDocument}
            onRequestAudioOptions={() => setShowAudioChoiceModal(true)}
            onRequestCustomColor={handleRequestCustomColor}
            onRequestReplaceImage={handleRequestReplaceImage}
            onOpenAttachment={handleOpenAttachment}
            onToggleAudio={handleToggleAudio}
            onOpenExternalLink={handleOpenExternalLink}
            onInsertExternalFile={handleInsertExternalFile}
          />
        </View>

        <NotesAudioRecorderBar
          visible={recorder.showAudioRecorderControls}
          isRecordingAudio={recorder.isRecordingAudio}
          hasPausedAudioRecording={recorder.hasPausedAudioRecording}
          audioRecordedSeconds={recorder.audioRecordedSeconds}
          onToggleRecording={recorder.toggleRecording}
          onSaveRecording={recorder.saveRecording}
          onResetRecording={recorder.resetRecording}
        />
      </KeyboardAvoidingView>

      <NotesStyleModal
        visible={showStyleModal}
        appearance={appearance}
        onChangeAppearance={handleChangeAppearance}
        onDismiss={() => setShowStyleModal(false)}
      />

      <NotesTextColorPickerModal
        visible={showTextColorPicker}
        value={textColorPickerValue}
        onPickColor={handlePickTextColor}
        onDismiss={() => setShowTextColorPicker(false)}
      />

      <NotesAttachmentPreviewModal
        attachment={openedAttachment}
        displayUriOverride={
          openedAttachment
            ? resolvedAttachmentsMap[openedAttachment.id]?.displayUri
            : null
        }
        textContent={openedAttachmentText}
        audioState={modalAudioState}
        onDismiss={() => setOpenedAttachment(null)}
        onToggleAudioPlayback={toggleModalAudioPlayback}
        onShareAttachment={handleShareAttachment}
      />

      <NotesAudioChoiceModal
        visible={showAudioChoiceModal}
        onDismiss={() => setShowAudioChoiceModal(false)}
        onPressRecord={handleChooseRecordAudio}
        onPressSelect={handleChooseSelectAudio}
      />
    </Animated.View>
  );
};

export default memoDeep(NotesViewer);
