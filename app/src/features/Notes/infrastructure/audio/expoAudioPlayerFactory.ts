import { createAudioPlayer } from "expo-audio";
import { NotesAudioPlayerFactory } from "@screens/Notes/domain/contracts";

/**
 * Creates an `expo-audio` playback handle for an attachment URI.
 */
export const createExpoAudioPlayerFactory = (): NotesAudioPlayerFactory => {
  return (uri: string) => {
    const player = createAudioPlayer({ uri: encodeURI(uri) });

    return {
      get playing() {
        return player.playing;
      },
      get currentTime() {
        return player.currentTime || 0;
      },
      get duration() {
        return player.duration || 0;
      },
      play: () => player.play(),
      pause: () => player.pause(),
      seekTo: (seconds: number) => player.seekTo(seconds),
      remove: () => player.remove(),
    };
  };
};
