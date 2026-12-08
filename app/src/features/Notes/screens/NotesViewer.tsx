import {
  findNoteById,
  stripAttachmentMarkers,
} from "@screens/Notes/domain/noteContent";
import {
  mapAttachmentType,
  getAttachmentPreviewKind,
} from "@screens/Notes/domain/attachments";
import { useLanguage } from "@context/LanguageContext";
import NotesLineEditor from "@screens/Notes/components/viewer/NotesLineEditor";
import { useNotesStore } from "@screens/Notes/services/zustand";
import NotesViewerHeader from "@screens/Notes/components/viewer/NotesViewerHeader";
import { useNotesEditor } from "@screens/Notes/hooks/useNotesEditor";
import NotesEditorToolbar from "@screens/Notes/components/viewer/NotesEditorToolbar";
import { NotesAttachment } from "@types";
import NotesPreviewContent from "@screens/Notes/components/viewer/NotesPreviewContent";
import { memoDeep, tTyped } from "@utils";
import useStylesNotesScreen from "@screens/Notes/styles/useStylesNotesScreen";
import NotesAudioChoiceModal from "@screens/Notes/components/viewer/NotesAudioChoiceModal";
import { ColorFormatsObject } from "reanimated-color-picker";
import { useNotesAudioPlayer } from "@screens/Notes/hooks/useNotesAudioPlayer";
import { resolveLineTextStyle } from "@screens/Notes/domain/richTextEditor";
import { Icon, Text, TextInput } from "react-native-paper";
import { useNotesAudioRecorder } from "@screens/Notes/hooks/useNotesAudioRecorder";
import NotesTextColorPickerModal from "@screens/Notes/components/viewer/NotesTextColorPickerModal";
import NotesAttachmentPreviewModal from "@screens/Notes/components/viewer/NotesAttachmentPreviewModal";
import { Pressable, ScrollView, View } from "react-native";
import Animated, { FadeInDown, FadeOutDown } from "react-native-reanimated";
import React, { useCallback, useEffect, useMemo, useState } from "react";

interface NotesViewerProps {
  onBackToList: () => void;
}

const NotesViewer: React.FC<NotesViewerProps> = ({ onBackToList }) => {
  const { t } = useLanguage();
  const { styles, colors } = useStylesNotesScreen();
  const getAdapters = useNotesStore((s) => s.getAdapters);
  const {
    filePicker,
    shareAdapter,
    feedbackAdapter,
    audioPlayerFactory,
    createAudioRecorder,
  } = getAdapters();

  const draftNote = useNotesStore((s) => s.draftNote);
  const draftSource = useNotesStore((s) =>
    findNoteById(s.notes, s.hiddenNotes, s.draftNote?.id),
  );
  const closeNote = useNotesStore((s) => s.closeNote);
  const saveDraft = useNotesStore((s) => s.saveDraft);
  const pinNoteById = useNotesStore((s) => s.pinNoteById);
  const setDraftNote = useNotesStore((s) => s.setDraftNote);
  const hideNoteById = useNotesStore((s) => s.hideNoteById);
  const attachToDraft = useNotesStore((s) => s.attachToDraft);

  const [menuVisible, setMenuVisible] = useState<boolean>(false);
  const [isPreviewMode, setIsPreviewMode] = useState<boolean>(false);
  const [showAudioChoiceModal, setShowAudioChoiceModal] =
    useState<boolean>(false);
  const [showTextCustomizeControls, setShowTextCustomizeControls] =
    useState<boolean>(false);
  const [showTextColorPicker, setShowTextColorPicker] =
    useState<boolean>(false);
  const [textColorPickerValue, setTextColorPickerValue] = useState<string>(
    colors.text,
  );
  const [openedAttachment, setOpenedAttachment] =
    useState<NotesAttachment | null>(null);

  const editor = useNotesEditor({
    draftNote,
    setDraftNote,
    isPreviewMode,
  });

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

  const handleAudioAttached = useCallback(
    (attachmentId: string) => {
      editor.insertAttachmentInDraft(attachmentId);
      setIsPreviewMode(false);
    },
    [editor],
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

      const inserted = await attachToDraft({
        uri: file.uri,
        name: file.name,
        type: mapAttachmentType(file.mimeType),
        mimeType: file.mimeType,
        size: file.size,
      });

      if (!inserted) return;
      editor.insertAttachmentInDraft(inserted.id);
      setIsPreviewMode(false);
    },
    [attachToDraft, draftNote, editor, filePicker],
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

  const handleAttachImage = useCallback(async () => {
    await handleAttach("image");
  }, [handleAttach]);

  const handleAttachDocument = useCallback(async () => {
    await handleAttach("document");
  }, [handleAttach]);

  const handleSaveAndPreview = useCallback(async () => {
    await saveDraft();
    setIsPreviewMode(true);
  }, [saveDraft]);

  const handleEditorSaveToggle = useCallback(async () => {
    if (isPreviewMode) {
      setIsPreviewMode(false);
      return;
    }
    await handleSaveAndPreview();
  }, [handleSaveAndPreview, isPreviewMode]);

  const handleShareDraft = useCallback(async () => {
    if (!draftNote) return;

    const shareText = `${draftNote.title}\n\n${stripAttachmentMarkers(editor.editableContent)}`;
    const outcome = await shareAdapter.shareNoteText(
      draftNote.title,
      shareText,
    );
    if (outcome === "copied") {
      feedbackAdapter.showAlert(tTyped("whatsappStickers.copied"));
    }
  }, [draftNote, editor.editableContent, feedbackAdapter, shareAdapter]);

  const handleShareAttachment = useCallback(async () => {
    if (!openedAttachment) return;
    await shareAdapter.shareAttachment(openedAttachment);
  }, [openedAttachment, shareAdapter]);

  const handleOpenTextColorPicker = useCallback(() => {
    const resolvedStyle = resolveLineTextStyle(editor.activeLineStyle, colors);
    setTextColorPickerValue(resolvedStyle.color);
    setShowTextColorPicker(true);
  }, [colors, editor.activeLineStyle]);

  const handlePickTextColor = useCallback(
    (pickedColor: ColorFormatsObject) => {
      editor.setActiveCustomColor(pickedColor.hex);
      setTextColorPickerValue(pickedColor.hex);
    },
    [editor],
  );

  const handleDraftTitleChange = useCallback(
    (value: string) => {
      setIsPreviewMode(false);
      setDraftNote((prev) => (prev ? { ...prev, title: value } : prev));
    },
    [setDraftNote],
  );

  const handleBackPress = useCallback(() => {
    closeNote();
    onBackToList();
  }, [closeNote, onBackToList]);

  const handleMenuSave = useCallback(async () => {
    await handleSaveAndPreview();
    setMenuVisible(false);
  }, [handleSaveAndPreview]);

  const handleMenuHide = useCallback(async () => {
    if (!draftNote?.id) return;
    await hideNoteById(draftNote.id);
    setMenuVisible(false);
  }, [draftNote?.id, hideNoteById]);

  const handleMenuPin = useCallback(async () => {
    if (!draftNote?.id) return;
    await pinNoteById(draftNote.id, !draftSource?.isPinned);
    setMenuVisible(false);
  }, [draftNote?.id, draftSource?.isPinned, pinNoteById]);

  const handleToggleInlineAudio = useCallback(
    (attachment: NotesAttachment) => {
      if (getAttachmentPreviewKind(attachment) !== "audio") return;
      void toggleInlineAudioTrack(attachment.id, attachment.uri);
    },
    [toggleInlineAudioTrack],
  );

  const attachmentsMap = useMemo(
    () =>
      (draftSource?.attachments || []).reduce<Record<string, NotesAttachment>>(
        (acc, attachment) => {
          acc[attachment.id] = attachment;
          return acc;
        },
        {},
      ),
    [draftSource?.attachments],
  );

  const draftCharsLabel = useMemo(
    () => `${editor.editableCharsCount} ${t("notes.chars")}`,
    [editor.editableCharsCount, t],
  );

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
    if (!isPreviewMode) {
      stopInlineAudio();
    }
  }, [isPreviewMode, stopInlineAudio]);

  useEffect(() => {
    setIsPreviewMode(false);
    setShowTextCustomizeControls(false);
    setShowTextColorPicker(false);
    setOpenedAttachment(null);
    stopInlineAudio();
    recorder.resetRecording().catch(() => {});
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [draftNote?.id]);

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

  return (
    <Animated.View
      style={styles.viewerContainer}
      entering={FadeInDown.duration(180)}
      exiting={FadeOutDown.duration(140)}
    >
      <NotesViewerHeader
        menuVisible={menuVisible}
        onBackPress={handleBackPress}
        onSharePress={handleShareDraft}
        onOpenMenu={() => setMenuVisible(true)}
        onCloseMenu={() => setMenuVisible(false)}
        onMenuSave={handleMenuSave}
        onMenuHide={handleMenuHide}
        onMenuPin={handleMenuPin}
      />

      <View style={styles.editorMetaContainer}>
        <TextInput
          mode="flat"
          value={draftNote.title}
          onChangeText={handleDraftTitleChange}
          editable={!isPreviewMode}
          style={styles.editorTitleInput}
        />
        <Text style={styles.editorMetaText}>
          {draftSource?.updatedAt
            ? new Date(draftSource.updatedAt).toLocaleString()
            : t("notes.now")}
        </Text>
        <Text style={styles.editorMetaText}>{draftCharsLabel}</Text>
      </View>

      <ScrollView
        style={styles.editorBody}
        contentContainerStyle={styles.editorBodyContent}
      >
        {!isPreviewMode ? (
          <NotesLineEditor
            lines={editor.editableLines}
            getLineStyle={editor.getLineStyle}
            resolveLineSelection={editor.resolveLineSelection}
            registerLineInputRef={editor.registerLineInputRef}
            onChangeLineContent={editor.handleLineContentChange}
            onChangeLineSelection={editor.handleLineSelectionChange}
            onFocusLine={editor.handleLineFocus}
            onKeyPressLine={editor.handleLineBackspaceEmpty}
          />
        ) : (
          <NotesPreviewContent
            editableContent={editor.editableContent}
            previewBlocks={editor.previewBlocks}
            attachmentsMap={attachmentsMap}
            inlineAudioState={inlineAudioState}
            getLineStyle={editor.getLineStyle}
            onToggleInlineAudio={handleToggleInlineAudio}
            onOpenAttachment={setOpenedAttachment}
          />
        )}
      </ScrollView>

      {!isPreviewMode && (
        <NotesEditorToolbar
          showTextCustomizeControls={showTextCustomizeControls}
          activeLineStyle={editor.activeLineStyle}
          showAudioRecorderControls={recorder.showAudioRecorderControls}
          isRecordingAudio={recorder.isRecordingAudio}
          hasPausedAudioRecording={recorder.hasPausedAudioRecording}
          audioRecordedSeconds={recorder.audioRecordedSeconds}
          onOpenAudioOptions={() => setShowAudioChoiceModal(true)}
          onAttachImage={handleAttachImage}
          onToggleList={editor.insertListInDraft}
          onAttachDocument={handleAttachDocument}
          onToggleTextCustomize={() =>
            setShowTextCustomizeControls((prev) => !prev)
          }
          onToggleBold={editor.toggleActiveBold}
          onToggleItalic={editor.toggleActiveItalic}
          onCycleSizeLevel={editor.cycleActiveSizeLevel}
          onOpenColorPicker={handleOpenTextColorPicker}
          onToggleAudioRecording={recorder.toggleRecording}
          onSaveAudioRecording={recorder.saveRecording}
          onResetAudioRecording={recorder.resetRecording}
        />
      )}

      <Pressable style={styles.saveButton} onPress={handleEditorSaveToggle}>
        <Text style={styles.saveButtonText}>
          {isPreviewMode ? t("notes.edit") : t("labels.save")}
        </Text>
      </Pressable>

      <NotesTextColorPickerModal
        visible={showTextColorPicker}
        value={textColorPickerValue}
        onPickColor={handlePickTextColor}
        onDismiss={() => setShowTextColorPicker(false)}
      />

      <NotesAttachmentPreviewModal
        attachment={openedAttachment}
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
