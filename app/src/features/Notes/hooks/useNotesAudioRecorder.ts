import {
  NotesAudioMetadata,
  SaveAttachmentInput,
} from "@screens/Notes/domain/models";
import {
  NotesFeedbackAdapter,
  NotesAudioRecorderAdapter,
} from "@screens/Notes/domain/contracts";
import { Timers } from "@common";
import { tTyped } from "@utils";
import { NotesAttachment } from "@types";
import { resolveAudioExtensionFromMime } from "@screens/Notes/domain/attachments";
import { useCallback, useEffect, useRef, useState } from "react";

type UseNotesAudioRecorderParams = {
  feedbackAdapter: NotesFeedbackAdapter;
  onAttachAudio: (
    attachment: SaveAttachmentInput,
  ) => Promise<NotesAttachment | undefined>;
  onAudioAttached: (attachment: NotesAttachment) => void;
  createAudioRecorder: () => NotesAudioRecorderAdapter;
};

/**
 * Coordinates audio recording lifecycle, timer state, and attachment creation over an abstract recorder adapter.
 */
export const useNotesAudioRecorder = ({
  feedbackAdapter,
  onAttachAudio,
  onAudioAttached,
  createAudioRecorder,
}: UseNotesAudioRecorderParams) => {
  const [showAudioRecorderControls, setShowAudioRecorderControls] =
    useState<boolean>(false);
  const [isRecordingAudio, setIsRecordingAudio] = useState<boolean>(false);
  const [hasPausedAudioRecording, setHasPausedAudioRecording] =
    useState<boolean>(false);
  const [audioRecordedSeconds, setAudioRecordedSeconds] = useState<number>(0);

  const recorderRef = useRef<NotesAudioRecorderAdapter | null>(null);
  const recordTimerIdRef = useRef<number | null>(null);
  const recordingStartedAtMsRef = useRef<number | null>(null);
  const recordingAccumulatedMsRef = useRef<number>(0);
  const recordedDraftAudioUriRef = useRef<string>("");
  const recordedBlobMetaRef = useRef<NotesAudioMetadata | null>(null);

  const getRecorder = useCallback((): NotesAudioRecorderAdapter => {
    if (!recorderRef.current) {
      recorderRef.current = createAudioRecorder();
    }
    return recorderRef.current;
  }, [createAudioRecorder]);

  const clearRecordTimer = useCallback(() => {
    Timers.clearInterval(recordTimerIdRef.current);
    recordTimerIdRef.current = null;
  }, []);

  const prepareRecorder = useCallback(async (): Promise<boolean> => {
    const recorder = getRecorder();
    if (!recorder.isSupported()) {
      feedbackAdapter.showAlert(
        tTyped("common.error"),
        tTyped("recorder.permissionDenied"),
      );
      return false;
    }

    const granted = await recorder.requestPermission();
    if (!granted) {
      feedbackAdapter.showAlert(
        tTyped("common.error"),
        tTyped("recorder.permissionDenied"),
      );
      return false;
    }

    setShowAudioRecorderControls(true);
    setHasPausedAudioRecording(false);
    setAudioRecordedSeconds(0);
    recordingAccumulatedMsRef.current = 0;
    recordingStartedAtMsRef.current = null;
    return true;
  }, [feedbackAdapter, getRecorder]);

  const beginRecording = useCallback(async () => {
    const recorder = getRecorder();

    if (recordedDraftAudioUriRef.current) {
      recorder.cleanupTemporaryUri(recordedDraftAudioUriRef.current);
      recordedDraftAudioUriRef.current = "";
      recordedBlobMetaRef.current = null;
    }

    const startResult = await recorder.start();
    if (!startResult.ok) {
      feedbackAdapter.showAlert(tTyped("common.error"), startResult.error);
      return;
    }

    setIsRecordingAudio(true);
    setHasPausedAudioRecording(false);
    recordingStartedAtMsRef.current = Date.now();

    clearRecordTimer();
    const timerId = Timers.setInterval(() => {
      const startAt = recordingStartedAtMsRef.current;
      const elapsedMs =
        recordingAccumulatedMsRef.current +
        (startAt ? Date.now() - startAt : 0);
      setAudioRecordedSeconds(Math.floor(elapsedMs / 1000));
    }, 250);
    recordTimerIdRef.current = timerId as unknown as number;
  }, [clearRecordTimer, feedbackAdapter, getRecorder]);

  const pauseRecording = useCallback(async (): Promise<string> => {
    const recorder = recorderRef.current;
    if (!recorder) return "";

    const pauseResult = await recorder.pause();
    if (!pauseResult.ok) {
      feedbackAdapter.showAlert(
        tTyped("common.errorOccurred", { error: "" }),
        pauseResult.error,
      );
      return "";
    }

    const startAt = recordingStartedAtMsRef.current;
    if (startAt) {
      recordingAccumulatedMsRef.current += Math.max(0, Date.now() - startAt);
    }
    recordingStartedAtMsRef.current = null;

    const { uri, metadata } = pauseResult.result;
    recordedDraftAudioUriRef.current = uri;
    recordedBlobMetaRef.current = metadata ?? null;

    setAudioRecordedSeconds(
      Math.floor(recordingAccumulatedMsRef.current / 1000),
    );
    setIsRecordingAudio(false);
    setHasPausedAudioRecording(true);
    clearRecordTimer();
    return uri;
  }, [clearRecordTimer, feedbackAdapter]);

  const resetRecording = useCallback(async () => {
    const recorder = recorderRef.current;
    if (recorder) {
      await recorder.cancel();
      if (recordedDraftAudioUriRef.current) {
        recorder.cleanupTemporaryUri(recordedDraftAudioUriRef.current);
      }
    }

    clearRecordTimer();
    recordingStartedAtMsRef.current = null;
    recordingAccumulatedMsRef.current = 0;
    recordedDraftAudioUriRef.current = "";
    recordedBlobMetaRef.current = null;

    setAudioRecordedSeconds(0);
    setIsRecordingAudio(false);
    setHasPausedAudioRecording(false);
    setShowAudioRecorderControls(false);
  }, [clearRecordTimer]);

  const saveRecording = useCallback(async () => {
    const uri = isRecordingAudio
      ? await pauseRecording()
      : recordedDraftAudioUriRef.current;

    if (!uri) {
      await resetRecording();
      return;
    }

    const recorder = getRecorder();
    const metadata = await recorder.readRecordingMetadata(
      uri,
      recordedBlobMetaRef.current,
    );
    const extension = resolveAudioExtensionFromMime(metadata.mimeType);

    const savedAttachment = await onAttachAudio({
      uri,
      name: `note-recording-${Date.now().toString()}.${extension}`,
      type: "audio",
      mimeType: metadata.mimeType,
      size: metadata.size,
      durationMs: recordingAccumulatedMsRef.current,
    });

    recorder.cleanupTemporaryUri(uri);
    recordedBlobMetaRef.current = null;
    recordedDraftAudioUriRef.current = "";

    if (!savedAttachment) {
      await resetRecording();
      return;
    }

    clearRecordTimer();
    recordingStartedAtMsRef.current = null;
    recordingAccumulatedMsRef.current = 0;
    setShowAudioRecorderControls(false);
    setHasPausedAudioRecording(false);
    setIsRecordingAudio(false);
    setAudioRecordedSeconds(0);
    onAudioAttached(savedAttachment);
  }, [
    isRecordingAudio,
    getRecorder,
    onAttachAudio,
    pauseRecording,
    resetRecording,
    onAudioAttached,
    clearRecordTimer,
  ]);

  const toggleRecording = useCallback(async () => {
    if (isRecordingAudio) {
      await pauseRecording();
      return;
    }
    await beginRecording();
  }, [beginRecording, isRecordingAudio, pauseRecording]);

  useEffect(() => {
    return () => {
      clearRecordTimer();
      const recorder = recorderRef.current;
      if (recorder) {
        recorder.dispose();
        if (recordedDraftAudioUriRef.current) {
          recorder.cleanupTemporaryUri(recordedDraftAudioUriRef.current);
          recordedDraftAudioUriRef.current = "";
        }
      }
    };
  }, [clearRecordTimer]);

  return {
    isRecordingAudio,
    audioRecordedSeconds,
    hasPausedAudioRecording,
    showAudioRecorderControls,
    saveRecording,
    resetRecording,
    prepareRecorder,
    toggleRecording,
  };
};
