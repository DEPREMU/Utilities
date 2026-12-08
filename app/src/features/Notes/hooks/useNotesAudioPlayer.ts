import {
  NotesAudioPlayerHandle,
  NotesAudioPlayerFactory,
} from "@screens/Notes/domain/contracts";
import { Timers } from "@common";
import { NotesAudioPlaybackState } from "@screens/Notes/domain/models";
import { useCallback, useEffect, useRef, useState } from "react";

type AudioPlayerViewState = NotesAudioPlaybackState & {
  activeId: string | null;
};

const INITIAL_PLAYER_STATE: AudioPlayerViewState = {
  playing: false,
  duration: 0,
  activeId: null,
  currentTime: 0,
};

/**
 * Reusable audio playback hook powered by an abstract NotesAudioPlayerFactory.
 */
export const useNotesAudioPlayer = (
  audioPlayerFactory: NotesAudioPlayerFactory,
) => {
  const [state, setState] =
    useState<AudioPlayerViewState>(INITIAL_PLAYER_STATE);
  const playerRef = useRef<NotesAudioPlayerHandle | null>(null);
  const timerIdRef = useRef<number | null>(null);
  const activeIdRef = useRef<string | null>(null);

  const clearTimer = useCallback(() => {
    Timers.clearInterval(timerIdRef.current);
    timerIdRef.current = null;
  }, []);

  const stopAndClear = useCallback(() => {
    clearTimer();
    playerRef.current?.remove();
    playerRef.current = null;
    activeIdRef.current = null;
    setState(INITIAL_PLAYER_STATE);
  }, [clearTimer]);

  const startPolling = useCallback(
    (id: string, player: NotesAudioPlayerHandle) => {
      clearTimer();
      const timerId = Timers.setInterval(() => {
        setState({
          playing: player.playing,
          activeId: id,
          duration: player.duration || 0,
          currentTime: player.currentTime || 0,
        });
      }, 200);
      timerIdRef.current = timerId as unknown as number;
    },
    [clearTimer],
  );

  const loadSource = useCallback(
    (id: string | null, uri: string | null) => {
      stopAndClear();
      if (!id || !uri) return;

      const player = audioPlayerFactory(uri);
      playerRef.current = player;
      activeIdRef.current = id;
      setState({
        playing: false,
        activeId: id,
        duration: 0,
        currentTime: 0,
      });
      startPolling(id, player);
    },
    [audioPlayerFactory, startPolling, stopAndClear],
  );

  const togglePlayback = useCallback(async () => {
    const player = playerRef.current;
    if (!player) return;

    if (player.playing) {
      player.pause();
      setState((prev) => ({ ...prev, playing: false }));
      return;
    }

    if (player.currentTime >= player.duration && player.duration > 0) {
      await player.seekTo(0);
    }

    player.play();
    setState((prev) => ({ ...prev, playing: true }));
  }, []);

  const toggleTrack = useCallback(
    async (id: string, uri: string) => {
      if (activeIdRef.current === id && playerRef.current) {
        await togglePlayback();
        return;
      }

      loadSource(id, uri);
      playerRef.current?.play();
      setState((prev) => ({ ...prev, playing: true }));
    },
    [loadSource, togglePlayback],
  );

  useEffect(() => {
    return () => {
      stopAndClear();
    };
  }, [stopAndClear]);

  return {
    playbackState: state,
    loadSource,
    toggleTrack,
    stopAndClear,
    togglePlayback,
  };
};
