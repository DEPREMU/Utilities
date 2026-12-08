import { AudioModule } from "expo-audio";
import { NotesAudioMetadata } from "@screens/Notes/domain/models";
import { NotesAudioRecorderAdapter } from "@screens/Notes/domain/contracts";

const stopStreamTracks = (stream: MediaStream | null): void => {
  if (!stream) return;
  stream.getTracks().forEach((track) => track.stop());
};

const revokeBlobUri = (uri: string): void => {
  if (uri && uri.startsWith("blob:") && typeof URL !== "undefined") {
    URL.revokeObjectURL(uri);
  }
};

/**
 * Web/Electron audio recorder adapter backed by `MediaRecorder` and `getUserMedia`.
 */
export const createWebAudioRecorder = (): NotesAudioRecorderAdapter => {
  let mediaRecorder: MediaRecorder | null = null;
  let mediaStream: MediaStream | null = null;
  let audioChunks: Blob[] = [];
  let lastMeta: NotesAudioMetadata | null = null;

  const isSupported = (): boolean =>
    typeof navigator !== "undefined" &&
    Boolean(navigator.mediaDevices?.getUserMedia) &&
    typeof MediaRecorder !== "undefined";

  const releaseStream = (): void => {
    stopStreamTracks(mediaStream);
    mediaStream = null;
  };

  return {
    isSupported,

    requestPermission: async () => {
      if (!isSupported()) return false;
      const permission = await AudioModule.requestRecordingPermissionsAsync();
      return permission.granted;
    },

    start: async () => {
      try {
        const stream = await navigator.mediaDevices.getUserMedia({
          audio: true,
        });
        mediaStream = stream;
        audioChunks = [];
        lastMeta = null;

        const recorder = new MediaRecorder(stream);
        recorder.addEventListener("dataavailable", (event) => {
          if (event.data.size > 0) audioChunks.push(event.data);
        });
        recorder.start(250);
        mediaRecorder = recorder;

        return { ok: true };
      } catch (error) {
        releaseStream();
        return {
          ok: false,
          error: error instanceof Error ? error.message : String(error),
        };
      }
    },

    pause: async () => {
      if (!mediaRecorder) {
        return { ok: true, result: { uri: "" } };
      }

      const activeRecorder = mediaRecorder;
      const recordedBlob = await new Promise<Blob>((resolve) => {
        if (activeRecorder.state === "inactive") {
          const mimeType = activeRecorder.mimeType || "audio/webm";
          resolve(new Blob(audioChunks, { type: mimeType }));
          return;
        }

        activeRecorder.addEventListener(
          "stop",
          () => {
            const mimeType = activeRecorder.mimeType || "audio/webm";
            resolve(new Blob(audioChunks, { type: mimeType }));
          },
          { once: true },
        );
        activeRecorder.stop();
      });

      mediaRecorder = null;
      audioChunks = [];
      releaseStream();

      const mimeType = recordedBlob.type || "audio/webm";
      const metadata: NotesAudioMetadata = {
        mimeType,
        size: recordedBlob.size,
      };
      lastMeta = metadata;

      return {
        ok: true,
        result: {
          uri: URL.createObjectURL(recordedBlob),
          metadata,
        },
      };
    },

    cancel: async () => {
      const activeRecorder = mediaRecorder;
      if (activeRecorder) {
        if (activeRecorder.state !== "inactive") {
          await new Promise<void>((resolve) => {
            activeRecorder.addEventListener("stop", () => resolve(), {
              once: true,
            });
            activeRecorder.stop();
          });
        }
        mediaRecorder = null;
      }

      audioChunks = [];
      lastMeta = null;
      releaseStream();
    },

    dispose: () => {
      if (mediaRecorder && mediaRecorder.state !== "inactive") {
        mediaRecorder.stop();
      }
      mediaRecorder = null;
      audioChunks = [];
      lastMeta = null;
      releaseStream();
    },

    cleanupTemporaryUri: revokeBlobUri,

    readRecordingMetadata: async (
      uri,
      fallbackMeta,
    ): Promise<NotesAudioMetadata> => {
      if (fallbackMeta) return fallbackMeta;
      if (lastMeta) return lastMeta;

      const response = await fetch(uri);
      const blob = await response.blob();
      return {
        mimeType: blob.type || "audio/webm",
        size: blob.size,
      };
    },
  };
};
