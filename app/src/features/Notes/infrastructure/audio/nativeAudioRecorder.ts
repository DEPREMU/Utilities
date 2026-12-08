import {
  FileFormat,
  FilePreset,
  AudioRecorder,
  FileDirectory,
} from "react-native-audio-api";
import { File } from "expo-file-system";
import { AudioModule } from "expo-audio";
import { NotesAudioMetadata } from "@screens/Notes/domain/models";
import { NotesAudioRecorderAdapter } from "@screens/Notes/domain/contracts";

const deleteNativeTempFile = (uri: string): void => {
  if (!uri) return;
  try {
    const file = new File(uri);
    if (file.exists) file.delete();
  } catch {
    // Ignore errors
  }
};

/**
 * Android native audio recorder adapter backed by `react-native-audio-api` (WAV output in cache).
 */
export const createNativeAudioRecorder = (): NotesAudioRecorderAdapter => {
  let recorder: AudioRecorder | null = null;

  return {
    isSupported: () => true,

    requestPermission: async () => {
      const permission = await AudioModule.requestRecordingPermissionsAsync();
      return permission.granted;
    },

    start: async () => {
      const current = recorder || new AudioRecorder();
      if (!recorder) {
        current.enableFileOutput({
          format: FileFormat.Wav,
          preset: FilePreset.High,
          directory: FileDirectory.Cache,
          subDirectory: "notes-recordings",
        });
        recorder = current;
      }

      const startResult = await current.start();
      if (startResult.status === "error") {
        return { ok: false, error: startResult.message };
      }

      return { ok: true };
    },

    pause: async () => {
      if (!recorder) {
        return { ok: true, result: { uri: "" } };
      }

      const stopResult = await recorder.stop();
      if (stopResult.status === "error") {
        return { ok: false, error: stopResult.message };
      }

      recorder.disableFileOutput();
      recorder = null;

      return {
        ok: true,
        result: {
          uri: stopResult.paths[0] || "",
        },
      };
    },

    cancel: async () => {
      if (!recorder) return;

      try {
        const stopResult = await recorder.stop();
        if (stopResult.status === "success" && stopResult.paths[0]) {
          deleteNativeTempFile(stopResult.paths[0]);
        }
      } finally {
        recorder.disableFileOutput();
        recorder = null;
      }
    },

    dispose: () => {
      if (!recorder) return;
      recorder.disableFileOutput();
      recorder = null;
    },

    cleanupTemporaryUri: deleteNativeTempFile,

    readRecordingMetadata: async (uri): Promise<NotesAudioMetadata> => {
      const file = new File(uri);
      return {
        mimeType: "audio/wav",
        size: file.size || null,
      };
    },
  };
};
