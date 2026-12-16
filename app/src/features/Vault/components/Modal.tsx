import {
  useVaultStore,
  DEFAULT_VAULT_DATA,
} from "@screens/Vault/services/zustand";
import {
  usePanGesture,
  GestureDetector,
  GestureHandlerRootView,
} from "react-native-gesture-handler";
import Animated, {
  withTiming,
  ReduceMotion,
  useSharedValue,
  useAnimatedStyle,
} from "react-native-reanimated";
import {
  Text,
  Modal,
  Button,
  Portal,
  Divider,
  IconButton,
} from "react-native-paper";
import bytes from "bytes";
import { tTyped } from "@utils";
import { modalRef } from "@refs";
import { ModalData } from "../screens/VaultViewer";
import { useLanguage } from "@context/LanguageContext";
import { scheduleOnRN } from "react-native-worklets";
import AudioPlayerContent from "./AudioPlayerContent";
import { REPLACERS, Timers } from "@common";
import TextEditorModalContent from "./TextEditorModalContent";
import { useStylesVaultScreen } from "@screens/Vault/styles/useStylesVaultScreen";
import { useVideoPlayer, VideoView } from "expo-video";
import { FileInfo, FolderFiles, fetchFileInfo } from "../utils";
import React, { useCallback, useEffect, useState } from "react";
import { PDF, memoDeep, Directories, getFormattedDate } from "@utils";
import { View, Image, Pressable, GestureResponderEvent } from "react-native";

type ModalComponentProps = {
  onDismiss: () => void;
  renderModal: ModalData;
  setRenderModal: React.Dispatch<React.SetStateAction<ModalData>>;
  onLongPress: (
    event: GestureResponderEvent,
    item: FolderFiles[number],
  ) => void;
};

const unknownInfo: FileInfo = {
  uri: "",
  size: 0,
  name: "",
  mimeType: undefined,
  extension: "",
  createdAt: new Date(),
  modifiedAt: new Date(),
};

const OPTIONS: Parameters<typeof withTiming>[1] = { duration: 200 };

const normalizeUriWeb = (uri: string): string => {
  const splitted = uri.replace(/\\/g, "/").split("/");
  const currentFolderId = useVaultStore.getState().currentFolderId;

  return `app-media://utilities/${Directories.DECRYPTED}/${currentFolderId}/${splitted[splitted.length - 1]}`;
};

const VideoPlayerContent: React.FC<{
  uri: string;
  style: ReturnType<typeof useStylesVaultScreen>["styles"]["videoModal"];
}> = memoDeep(({ uri, style }) => {
  const player = useVideoPlayer(
    REPLACERS.isNative ? uri : normalizeUriWeb(uri),
  );

  return <VideoView player={player} style={style} />;
});

const ModalComponent: React.FC<ModalComponentProps> = ({
  onDismiss,
  renderModal,
  onLongPress,
}) => {
  const { t } = useLanguage();
  const { styles, height, width, colors } = useStylesVaultScreen();

  const [info, setInfo] = React.useState<FileInfo | null>(null);
  const [localModal, setLocalModal] = useState(renderModal);

  const localModalRef = React.useRef(localModal);
  useEffect(() => {
    localModalRef.current = localModal;
  }, [localModal]);

  const hasUnsavedTextChangesRef = React.useRef(false);

  const translationX = useSharedValue<number>(0);
  const translationY = useSharedValue<number>(height * 2);
  const animatedStyle = useAnimatedStyle(() => {
    return {
      transform: [
        { translateY: translationY.value },
        { translateX: translationX.value },
      ],
    };
  });

  const cappedTranslationShared = useSharedValue({
    x: false,
    y: false,
  });
  const isTransitioningRef = useSharedValue(false);
  const isTextEditorShared = useSharedValue(localModal.type === "text");

  useEffect(() => {
    isTextEditorShared.value = localModal.type === "text";
  }, [isTextEditorShared, localModal.type]);

  const renderNewItem = useCallback(
    (direction: 1 | -1) => {
      if (isTransitioningRef.value) return;

      const exiting = () => {
        translationX.value = withTiming(0, { duration: 200 });
        isTransitioningRef.value = false;
      };

      const { folders, currentFolderId, getTypeModalData } =
        useVaultStore.getState();
      const currentItem = localModalRef.current.item;

      const currentFolder =
        folders[currentFolderId || DEFAULT_VAULT_DATA.DEFAULT_FOLDER_NAME];
      if (currentFolder === "locked") return exiting();

      isTransitioningRef.value = true;

      const currentIndex = currentFolder.findIndex(
        (f) => f.originalUri === currentItem.originalUri,
      );
      const nextIndex = currentIndex + direction;
      if (nextIndex < 0 || nextIndex >= currentFolder.length) {
        exiting();
        return;
      }

      const nextItem = currentFolder[nextIndex];
      if (nextItem.decrypting || nextItem.decryptError) return exiting();

      const type = getTypeModalData(nextItem.mimeType);
      if (type === "none" || type === "text") {
        exiting();
        return;
      }

      const startTransitionTimeout = () => {
        Timers.setTimeout(() => {
          scheduleOnRN(() => {
            translationX.value = withTiming(
              0,
              { duration: 200, reduceMotion: ReduceMotion.Never },
              () => {
                isTransitioningRef.value = false;
              },
            );
          });
        }, 100);
      };

      translationX.value = withTiming(
        direction * -width,
        { duration: 200, reduceMotion: ReduceMotion.Never },
        () => {
          translationX.value = width * direction;

          scheduleOnRN(setLocalModal, {
            show: true,
            item: nextItem,
            type,
          });

          scheduleOnRN(startTransitionTimeout);
        },
      );
    },
    [translationX, width, isTransitioningRef],
  );

  const closeModalImmediate = useCallback(() => {
    hasUnsavedTextChangesRef.current = false;
    translationY.value = withTiming(height * 2, { duration: 300 }, () => {
      scheduleOnRN(onDismiss);
    });
  }, [onDismiss, translationY, height]);

  const onDismissHandler = useCallback(() => {
    if (localModal.type === "text" && hasUnsavedTextChangesRef.current) {
      modalRef.openModal?.(
        tTyped("vault.textEditor.unsavedCloseTitle"),
        tTyped("vault.textEditor.unsavedCloseMessage"),
        <>
          <Button mode="outlined" onPress={() => modalRef.closeModal?.()}>
            {tTyped("labels.cancel")}
          </Button>
          <Button
            mode="contained"
            onPress={() => {
              modalRef.closeModal?.();
              closeModalImmediate();
            }}
          >
            {tTyped("common.confirm")}
          </Button>
        </>,
      );
      return;
    }

    closeModalImmediate();
  }, [closeModalImmediate, localModal.type]);

  const gesturePan = usePanGesture({
    onUpdate: (event) => {
      if (isTextEditorShared.value) return;

      const { velocityX, velocityY } = event;

      const absX = Math.abs(velocityX);
      const absY = Math.abs(velocityY);

      if (absX > 20 && absX >= absY && !cappedTranslationShared.value.y) {
        cappedTranslationShared.value.x = true;
      } else if (
        absY > 20 &&
        absY >= absX &&
        !cappedTranslationShared.value.x
      ) {
        cappedTranslationShared.value.y = true;
      }

      if (cappedTranslationShared.value.x) {
        translationX.value = event.translationX;
      } else if (cappedTranslationShared.value.y) {
        translationY.value = event.translationY;
      }
    },
    onFinalize: (event) => {
      if (isTextEditorShared.value) return;

      const {
        velocityX = 0,
        velocityY = 0,
        translationX: x = 0,
        translationY: y = 0,
      } = event as typeof event & {
        velocityX?: number;
        velocityY?: number;
        translationX?: number;
        translationY?: number;
      };

      if (cappedTranslationShared.value.x) {
        const absVelocityX = Math.abs(velocityX);
        const absTranslationX = Math.abs(x);

        if (absTranslationX < 50 && absVelocityX < 1000) {
          translationX.value = withTiming(0, OPTIONS);
        } else if (absTranslationX >= 50 || absVelocityX >= 1000) {
          if (isTransitioningRef.value) return;
          scheduleOnRN(renderNewItem, velocityX < 0 ? 1 : -1);
        }
      } else if (cappedTranslationShared.value.y) {
        const absVelocityY = Math.abs(velocityY);
        const absTranslationY = Math.abs(translationY.value);

        if (absTranslationY < 50 && absVelocityY < 1000) {
          translationY.value = withTiming(0, OPTIONS);
        } else if (y) {
          translationY.value = withTiming(
            height * 2 * (y > 0 ? 1 : -1),
            OPTIONS,
            () => scheduleOnRN(onDismiss),
          );
        }
      }

      cappedTranslationShared.value = { x: false, y: false };
    },
  });

  useEffect(() => {
    switch (localModal.type) {
      case "none":
        translationY.value = withTiming(height * 2, { duration: 300 }, () =>
          scheduleOnRN(onDismiss),
        );
        break;
      case "info": {
        const fetchInfo = async () => {
          const fileInfo = await fetchFileInfo(localModal.item.uri);

          translationY.value = withTiming(0, { duration: 300 });
          setInfo(!fileInfo ? unknownInfo : fileInfo);
        };

        fetchInfo();
        break;
      }

      default:
        translationY.value = withTiming(0, { duration: 300 });

        break;
    }
  }, [translationY, localModal.type, height, onDismiss, localModal.item.uri]);

  useEffect(() => setLocalModal(renderModal), [renderModal]);

  if (localModal.type === "none") return null;

  return (
    <Portal>
      <Modal
        visible
        style={styles.modal}
        onDismiss={onDismissHandler}
        contentContainerStyle={styles.modalContent}
      >
        <GestureHandlerRootView style={styles.modal}>
          <GestureDetector gesture={gesturePan}>
            <Pressable
              style={styles.modal}
              onLongPress={(event) => onLongPress(event, localModal.item)}
            >
              <Animated.View style={[styles.modal, animatedStyle]}>
                <View style={styles.modalHeader}>
                  <IconButton
                    icon="close"
                    onPress={onDismissHandler}
                    style={styles.modalCloseButton}
                  />
                  <Text style={styles.modalTitle} numberOfLines={1}>
                    {localModal.item.name}
                  </Text>
                </View>

                {localModal.type === "image" && (
                  <Image
                    style={styles.imageModal}
                    source={{ uri: localModal.item.uri }}
                    resizeMode="contain"
                  />
                )}
                {localModal.type === "video" && (
                  <VideoPlayerContent
                    key={localModal.item.originalUri || localModal.item.uri}
                    uri={localModal.item.uri}
                    style={styles.videoModal}
                  />
                )}
                {localModal.type === "audio" && (
                  <AudioPlayerContent
                    key={localModal.item.originalUri || localModal.item.uri}
                    uri={
                      REPLACERS.isNative
                        ? localModal.item.uri
                        : normalizeUriWeb(localModal.item.uri)
                    }
                    name={localModal.item.name}
                    styles={styles}
                    colors={colors}
                  />
                )}
                {localModal.type === "pdf" && (
                  <PDF
                    scale={1}
                    style={styles.pdf}
                    source={{ uri: localModal.item.uri }}
                    minScale={0.5}
                    maxScale={20}
                    fitPolicy={2}
                    scrollEnabled
                    enableAntialiasing
                    enableDoubleTapZoom
                  />
                )}
                {localModal.type === "text" && (
                  <TextEditorModalContent
                    key={localModal.item.originalUri || localModal.item.uri}
                    item={localModal.item}
                    styles={styles}
                    hasUnsavedChangesRef={hasUnsavedTextChangesRef}
                  />
                )}

                {localModal.type === "info" && (
                  <View style={styles.modalContent}>
                    <View style={styles.modalInfoColumn}>
                      <View style={styles.modalInfoRow}>
                        <Text style={styles.modalInfoLabel}>
                          {t("common.fileName", {
                            name: "",
                          })}
                        </Text>
                        <Text style={styles.modalInfoValue}>
                          {localModal.item.name}
                        </Text>
                      </View>

                      <Divider style={styles.divider} />

                      <View style={styles.modalInfoRow}>
                        <Text style={styles.modalInfoLabel}>
                          {t("common.fileSize", {
                            size: "",
                          })}
                        </Text>
                        <Text style={styles.modalInfoValue}>
                          {info ? bytes(info.size) : t("common.unknown")}
                        </Text>
                      </View>

                      <Divider style={styles.divider} />

                      <View style={styles.modalInfoRow}>
                        <Text style={styles.modalInfoLabel}>
                          {t("common.fileType", {
                            type: "",
                          })}
                        </Text>
                        <Text style={styles.modalInfoValue}>
                          {info && info.mimeType
                            ? info.mimeType
                            : t("common.unknown")}
                        </Text>
                      </View>

                      <Divider style={styles.divider} />

                      <View style={styles.modalInfoRow}>
                        <Text style={styles.modalInfoLabel}>
                          {t("common.createdAt", {
                            time: "",
                          })}
                        </Text>
                        <Text style={styles.modalInfoValue}>
                          {info
                            ? getFormattedDate(info.createdAt)
                            : t("common.unknown")}
                        </Text>
                      </View>

                      <Divider style={styles.divider} />

                      <View style={styles.modalInfoRow}>
                        <Text style={styles.modalInfoLabel}>
                          {t("common.modifiedAt", {
                            time: "",
                          })}
                        </Text>
                        <Text style={styles.modalInfoValue}>
                          {info
                            ? getFormattedDate(info.modifiedAt)
                            : t("common.unknown")}
                        </Text>
                      </View>

                      <Divider style={styles.divider} />

                      <View style={styles.modalInfoRow}>
                        <Text style={styles.modalInfoLabel}>
                          {t("common.fileExtension", {
                            ext: "",
                          })}
                        </Text>
                        <Text style={styles.modalInfoValue}>
                          {info && info.extension
                            ? info.extension
                            : t("common.unknown")}
                        </Text>
                      </View>
                    </View>
                  </View>
                )}
              </Animated.View>
            </Pressable>
          </GestureDetector>
        </GestureHandlerRootView>
      </Modal>
    </Portal>
  );
};

export default ModalComponent;
