import Animated, {
  withTiming,
  useSharedValue,
  useAnimatedStyle,
} from "react-native-reanimated";
import {
  usePanGesture,
  useTapGesture,
  GestureDetector,
  usePinchGesture,
  GestureHandlerRootView,
  useSimultaneousGestures,
} from "react-native-gesture-handler";
import { PdfImageInput } from "@types";
import { memoDeep } from "@utils";
import { useLanguage } from "@context/LanguageContext";
import { useStylesPDF } from "@screens/PDF/styles/useStylesPDF";
import { Image, Modal, View } from "react-native";
import { Button, IconButton, Text } from "react-native-paper";
import React, { useCallback, useEffect } from "react";

type PagePreviewModalProps = {
  page: PdfImageInput | null;
  onClose: () => void;
  onDelete: (page: PdfImageInput) => void;
};

const MIN_SCALE = 1;
const MAX_SCALE = 6;
const ZOOM_STEP = 0.75;

/**
 * Full-screen preview modal displaying a single PDF page/image with pinch/pan zoom and direct deletion.
 *
 * @param props Modal state and callbacks for closing or immediately deleting the inspected page.
 * @returns Rendered modal element.
 */
const PagePreviewModal: React.FC<PagePreviewModalProps> = ({
  page,
  onClose,
  onDelete,
}) => {
  const { t } = useLanguage();
  const { styles, colors } = useStylesPDF();

  const scale = useSharedValue(1);
  const savedScale = useSharedValue(1);
  const translateX = useSharedValue(0);
  const translateY = useSharedValue(0);
  const savedTranslateX = useSharedValue(0);
  const savedTranslateY = useSharedValue(0);

  const resetZoom = useCallback(() => {
    scale.value = withTiming(1);
    savedScale.value = 1;
    translateX.value = withTiming(0);
    translateY.value = withTiming(0);
    savedTranslateX.value = 0;
    savedTranslateY.value = 0;
  }, [
    scale,
    translateX,
    translateY,
    savedScale,
    savedTranslateX,
    savedTranslateY,
  ]);

  const handleZoomIn = useCallback(() => {
    const next = Math.min(MAX_SCALE, savedScale.value + ZOOM_STEP);
    savedScale.value = next;
    scale.value = withTiming(next);
  }, [savedScale, scale]);

  const handleZoomOut = useCallback(() => {
    const next = Math.max(MIN_SCALE, savedScale.value - ZOOM_STEP);
    savedScale.value = next;
    scale.value = withTiming(next);
    if (next <= MIN_SCALE) {
      translateX.value = withTiming(0);
      translateY.value = withTiming(0);
      savedTranslateX.value = 0;
      savedTranslateY.value = 0;
    }
  }, [
    savedScale,
    savedTranslateX,
    savedTranslateY,
    scale,
    translateX,
    translateY,
  ]);

  const handleDeletePress = useCallback(() => {
    if (!page) return;
    onDelete(page);
    onClose();
  }, [onClose, onDelete, page]);

  const pinchGesture = usePinchGesture({
    onUpdate: (event) => {
      const next = savedScale.value * event.scale;
      scale.value = Math.max(MIN_SCALE, Math.min(MAX_SCALE, next));
    },
    onDeactivate: () => {
      savedScale.value = scale.value;
      if (scale.value <= MIN_SCALE) {
        translateX.value = withTiming(0);
        translateY.value = withTiming(0);
        savedTranslateX.value = 0;
        savedTranslateY.value = 0;
      }
    },
  });

  const panGesture = usePanGesture({
    onUpdate: (event) => {
      if (scale.value <= MIN_SCALE) return;
      translateX.value = savedTranslateX.value + event.translationX;
      translateY.value = savedTranslateY.value + event.translationY;
    },
    onDeactivate: () => {
      savedTranslateX.value = translateX.value;
      savedTranslateY.value = translateY.value;
    },
  });

  const doubleTapGesture = useTapGesture({
    numberOfTaps: 2,
    onDeactivate: (event) => {
      if (event.canceled) return;
      if (scale.value > MIN_SCALE) {
        scale.value = withTiming(1);
        savedScale.value = 1;
        translateX.value = withTiming(0);
        translateY.value = withTiming(0);
        savedTranslateX.value = 0;
        savedTranslateY.value = 0;
      } else {
        scale.value = withTiming(2.5);
        savedScale.value = 2.5;
      }
    },
  });

  const composedGesture = useSimultaneousGestures(
    doubleTapGesture,
    pinchGesture,
    panGesture,
  );

  const animatedStyle = useAnimatedStyle(() => ({
    transform: [
      { translateX: translateX.value },
      { translateY: translateY.value },
      { scale: scale.value },
    ],
  }));

  useEffect(() => {
    if (!page) return;
    scale.value = 1;
    savedScale.value = 1;
    translateX.value = 0;
    translateY.value = 0;
    savedTranslateX.value = 0;
    savedTranslateY.value = 0;
  }, [
    page,
    scale,
    translateX,
    translateY,
    savedScale,
    savedTranslateX,
    savedTranslateY,
  ]);

  return (
    <Modal
      visible={Boolean(page)}
      transparent
      animationType="fade"
      onRequestClose={onClose}
    >
      <GestureHandlerRootView style={styles.previewModalRoot}>
        <View style={styles.previewModalOverlay}>
          <View style={styles.previewModalHeader}>
            <Text
              variant="titleMedium"
              numberOfLines={1}
              style={styles.previewModalTitle}
            >
              {page?.name ?? ""}
            </Text>
            <View style={styles.previewModalHeaderActions}>
              <IconButton
                icon="magnify-minus-outline"
                onPress={handleZoomOut}
              />

              <IconButton icon="magnify-plus-outline" onPress={handleZoomIn} />

              <IconButton icon="fit-to-screen-outline" onPress={resetZoom} />
              <IconButton icon="close" onPress={onClose} />
            </View>
          </View>

          <View style={styles.previewZoomViewport}>
            <GestureDetector gesture={composedGesture}>
              <Animated.View
                style={[styles.previewAnimatedContainer, animatedStyle]}
              >
                {!!page && (
                  <Image
                    source={{ uri: page.uri }}
                    style={styles.previewZoomImage}
                    resizeMode="contain"
                  />
                )}
              </Animated.View>
            </GestureDetector>
          </View>

          <View style={styles.previewModalFooter}>
            <Button
              mode="outlined"
              style={styles.previewModalFooterButton}
              onPress={onClose}
            >
              {t("common.close")}
            </Button>

            <Button
              mode="contained"
              style={styles.previewModalFooterButton}
              onPress={handleDeletePress}
              buttonColor={colors.error}
            >
              {t("common.delete")}
            </Button>
          </View>
        </View>
      </GestureHandlerRootView>
    </Modal>
  );
};

export default memoDeep(PagePreviewModal);
