import Slider from "@react-native-community/slider";
import { View } from "react-native";
import { memoDeep } from "@utils";
import { useStylesVaultScreen } from "../styles/useStylesVaultScreen";
import { IconButton, List, Text } from "react-native-paper";
import { useAudioPlayer, useAudioPlayerStatus } from "expo-audio";
import React, { useCallback, useEffect, useState } from "react";

interface AudioPlayerContentProps {
  uri: string;
  name: string;
  styles: ReturnType<typeof useStylesVaultScreen>["styles"];
  colors: ReturnType<typeof useStylesVaultScreen>["colors"];
}

const formatAudioTime = (secondsValue?: number | null): string => {
  const totalSeconds =
    typeof secondsValue === "number" &&
    Number.isFinite(secondsValue) &&
    secondsValue > 0
      ? Math.floor(secondsValue)
      : 0;

  const mins = Math.floor(totalSeconds / 60)
    .toString()
    .padStart(2, "0");
  const secs = (totalSeconds % 60).toString().padStart(2, "0");

  return `${mins}:${secs}`;
};

const AudioPlayerContent: React.FC<AudioPlayerContentProps> = memoDeep(
  ({ uri, name, styles, colors }) => {
    const player = useAudioPlayer({ uri });
    const status = useAudioPlayerStatus(player);

    const [seekValue, setSeekValue] = useState(0);
    const [isSeeking, setIsSeeking] = useState(false);

    const duration = status.duration > 0 ? status.duration : 0;
    const currentTime = isSeeking ? seekValue : status.currentTime || 0;

    const handleTogglePlay = useCallback(() => {
      if (status.playing) {
        player.pause();
        return;
      }

      if (
        status.didJustFinish ||
        (duration > 0 && status.currentTime >= duration - 0.1)
      ) {
        void player.seekTo(0);
      }
      player.play();
    }, [
      duration,
      player,
      status.currentTime,
      status.didJustFinish,
      status.playing,
    ]);

    const handleSeekBy = useCallback(
      (deltaSeconds: number) => {
        const next = Math.min(
          duration || Number.MAX_SAFE_INTEGER,
          Math.max(0, (status.currentTime || 0) + deltaSeconds),
        );
        void player.seekTo(next);
      },
      [duration, player, status.currentTime],
    );

    const handleSlidingStart = useCallback(() => {
      setIsSeeking(true);
      setSeekValue(status.currentTime || 0);
    }, [status.currentTime]);

    const handleSlidingComplete = useCallback(
      (value: number) => {
        setIsSeeking(false);
        void player.seekTo(value);
      },
      [player],
    );

    useEffect(() => {
      return () => {
        try {
          if (player.playing) player.pause();
        } catch {
          // ignore cleanup error
        }
      };
    }, [player]);

    return (
      <View style={styles.audioPlayerContainer}>
        <List.Icon icon="music-circle" color={colors.primary} />
        <Text style={styles.audioTitle} numberOfLines={2}>
          {name}
        </Text>

        <View style={styles.audioSliderContainer}>
          <Slider
            style={styles.audioSlider}
            minimumValue={0}
            maximumValue={duration > 0 ? duration : 1}
            value={Math.min(currentTime, duration > 0 ? duration : 1)}
            disabled={duration <= 0}
            minimumTrackTintColor={colors.primary}
            maximumTrackTintColor={colors.border}
            thumbTintColor={colors.primary}
            onSlidingStart={handleSlidingStart}
            onValueChange={setSeekValue}
            onSlidingComplete={handleSlidingComplete}
          />
          <View style={styles.audioTimeRow}>
            <Text style={styles.audioTimeText}>
              {formatAudioTime(currentTime)}
            </Text>
            <Text style={styles.audioTimeText}>
              {formatAudioTime(duration)}
            </Text>
          </View>
        </View>

        <View style={styles.audioControlsRow}>
          <IconButton
            icon="rewind-10"
            size={32}
            disabled={duration <= 0}
            onPress={() => handleSeekBy(-10)}
          />
          <IconButton
            icon={status.playing ? "pause-circle" : "play-circle"}
            size={60}
            iconColor={colors.primary}
            onPress={handleTogglePlay}
          />
          <IconButton
            icon="fast-forward-10"
            size={32}
            disabled={duration <= 0}
            onPress={() => handleSeekBy(10)}
          />
        </View>
      </View>
    );
  },
);

export default AudioPlayerContent;
