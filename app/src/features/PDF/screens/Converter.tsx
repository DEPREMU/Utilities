import {
  DragEndParams,
  SortableGridRenderItem,
} from "react-native-sortables/dist/typescript/types";
import {
  View,
  Image,
  Pressable,
  ScrollView,
  GestureResponderEvent,
} from "react-native";
import {
  Logger,
  PDFDoc,
  memoDeep,
  getRandomUUID,
  extractPdfPages,
  createPdfFromImages,
} from "@utils";
import {
  Menu,
  Text,
  Button,
  Divider,
  TextInput,
  IconButton,
  ProgressBar,
  ActivityIndicator,
} from "react-native-paper";
import Sortable from "react-native-sortables";
import { modalRef } from "@refs";
import { shareAsync } from "expo-sharing";
import ButtonComponent from "@components/Button/screens";
import { useLanguage } from "@context/LanguageContext";
import { usePDFStore } from "@screens/PDF/services/zustand";
import PagePreviewModal from "@screens/PDF/components/PagePreviewModal";
import { useStylesPDF } from "@screens/PDF/styles/useStylesPDF";
import * as DirectoryPicker from "expo-document-picker";
import { Timers, REPLACERS } from "@common";
import { GestureHandlerRootView } from "react-native-gesture-handler";
import Animated, { useAnimatedRef } from "react-native-reanimated";
import { PdfCreateResult, PdfImageInput } from "@types";
import React, { useRef, useState, useCallback, useMemo } from "react";

const logger = new Logger("FeaturesPDFConverter");

type PaperSizes = keyof typeof PDFDoc.PageSizes | "CUSTOM" | "GET_FROM_IMAGE";

const PAPER_SIZES: PaperSizes[] = [
  ...(Object.keys(PDFDoc.PageSizes) as PaperSizes[]),
  "CUSTOM",
  "GET_FROM_IMAGE",
];

type PdfResultWithCleanup = PdfCreateResult & {
  cleanup: () => Promise<void> | void;
};

const PDFConverter: React.FC = () => {
  const { t } = useLanguage();
  const { styles, colors } = useStylesPDF();

  const images = usePDFStore((s) => s.converterPages);
  const setConverterPages = usePDFStore((s) => s.setConverterPages);
  const removeConverterPage = usePDFStore((s) => s.removeConverterPage);
  const clearConverterPages = usePDFStore((s) => s.clearConverterPages);
  const appendConverterPages = usePDFStore((s) => s.appendConverterPages);
  const registerCleanupCallback = usePDFStore((s) => s.registerCleanupCallback);

  const [sizePdf, setSizePdf] = useState<PaperSizes>("GET_FROM_IMAGE");
  const [progress, setProgress] = useState<number>(0);
  const [maxSizeText, setMaxSizeText] = useState<string>("");
  const [customSize, setCustomSize] = useState({ width: 612, height: 792 });

  const [anchor, setAnchor] = useState({ x: 0, y: 0 });
  const [filename, setFilename] = useState<string>(`PDF-${Date.now()}`);
  const [converting, setConverting] = useState<boolean>(false);
  const [previewPage, setPreviewPage] = useState<PdfImageInput | null>(null);
  const [extractingPdfs, setExtractingPdfs] = useState<boolean>(false);
  const [isSelectingSize, setIsSelectingSize] = useState<boolean>(false);

  const scrollableRef = useAnimatedRef<Animated.ScrollView>();

  const maxSizePdf = useMemo(() => {
    const parsed = Number(maxSizeText);
    return Number.isFinite(parsed) && parsed > 0 ? parsed : -1;
  }, [maxSizeText]);

  const paperSizesRendered = useMemo(
    () =>
      PAPER_SIZES.map((size) => {
        let title: string = size;
        if (size === "CUSTOM") title = t("pdf.customSize");
        else if (size === "GET_FROM_IMAGE")
          title = t("pdf.getSizeFromImageFiles");

        return (
          <Menu.Item
            key={size}
            title={title}
            onPress={() => {
              setSizePdf(size);
              setIsSelectingSize(false);
            }}
          />
        );
      }),
    [t],
  );

  const handleChangeOrder = useCallback(
    (params: DragEndParams) => {
      const to = params.toIndex;
      const from = params.fromIndex;

      setConverterPages((prev) => {
        const newImages = [...prev];

        const movedItem = newImages.splice(from, 1)[0];
        if (!movedItem) return prev;

        newImages.splice(to, 0, movedItem);

        return newImages;
      });
    },
    [setConverterPages],
  );

  const onPressSelectSizeRef = useRef((event: GestureResponderEvent) => {
    setIsSelectingSize((prev) => !prev);
    const { pageX, pageY } = event.nativeEvent;
    setAnchor({ x: pageX, y: pageY });
  });

  const handlePressSelectImages = useCallback(async () => {
    const picked = await DirectoryPicker.getDocumentAsync({
      type: "image/*",
      multiple: true,
    });

    if (picked.canceled) return;

    appendConverterPages(
      picked.assets.map((img) => ({
        id: getRandomUUID(),
        uri: img.uri,
        name: img.name,
        sourceType: "image",
      })),
    );
  }, [appendConverterPages]);

  const handlePressAddPdfs = useCallback(async () => {
    const picked = await DirectoryPicker.getDocumentAsync({
      type: "application/pdf",
      multiple: true,
    });

    if (picked.canceled || !picked.assets.length) return;

    setExtractingPdfs(true);
    setProgress(0);

    try {
      const totalFiles = picked.assets.length;
      for (let i = 0; i < totalFiles; i += 1) {
        const asset = picked.assets[i];
        try {
          const { pages, cleanup } = await extractPdfPages(
            asset.uri,
            asset.name,
            (fileProgress) => {
              setProgress((i + fileProgress) / totalFiles);
            },
          );

          if (pages.length) {
            registerCleanupCallback(cleanup);
            appendConverterPages(pages);
          } else {
            await cleanup();
            modalRef.openSnackBar?.(
              t("pdf.extractError", { name: asset.name }),
            );
          }
        } catch (error) {
          logger.error("Error extracting added PDF pages:", error);
          modalRef.openSnackBar?.(t("pdf.extractError", { name: asset.name }));
        }
      }
    } finally {
      setProgress(0);
      setExtractingPdfs(false);
    }
  }, [appendConverterPages, registerCleanupCallback, t]);

  const handleChangeMaxSize = useCallback((text: string) => {
    const normalized = text.replace(",", ".");
    if (normalized === "" || /^\d*\.?\d*$/.test(normalized)) {
      setMaxSizeText(normalized);
    }
  }, []);

  const confirmDeletePage = useCallback(
    (item: PdfImageInput) => {
      modalRef.openModal?.(
        t("pdf.deletePageTitle"),
        t("pdf.deletePageMessage"),
        <>
          <ButtonComponent
            label={t("labels.cancel")}
            handlePress={() => {
              modalRef.closeModal?.();
            }}
          />
          <ButtonComponent
            label={t("common.delete")}
            handlePress={() => {
              modalRef.closeModal?.();
              removeConverterPage(item.id);
            }}
          />
        </>,
      );
    },
    [removeConverterPage, t],
  );

  const deliverPdfResult = useCallback(async (result: PdfResultWithCleanup) => {
    try {
      if (REPLACERS.isWeb) {
        const link = document.createElement("a");
        link.href = result.uri;
        link.download = result.fileName;
        document.body.appendChild(link);
        link.click();
        Timers.setTimeout(() => {
          document.body.removeChild(link);
          void result.cleanup();
        }, 60 * 1000);
      } else {
        await shareAsync(result.uri, { mimeType: "application/pdf" });
        await result.cleanup();
      }
    } catch (error) {
      logger.error("error delivering PDF", (error as Error).message);
      await result.cleanup();
    }
  }, []);

  const handlePressConvertToPdf = useCallback(async () => {
    try {
      if (!images.length) return;
      setConverting(true);
      const result = await createPdfFromImages(
        images,
        {
          sizePdf,
          customSize,
          maxSizePdf,
          filename,
        },
        (value) => setProgress(value),
      );

      if (!result) return;

      if (result.exceededMaxSize && maxSizePdf > 0) {
        const targetLabel = Number(maxSizePdf.toFixed(2)).toString();
        const actualLabel = (
          (result.actualSizeBytes ?? 0) /
          (1024 * 1024)
        ).toFixed(2);
        let handled = false;

        modalRef.openModal?.(
          t("pdf.maxSizeExceededTitle"),
          t("pdf.maxSizeExceededMessage", {
            target: targetLabel,
            actual: actualLabel,
          }),
          <>
            <ButtonComponent
              label={t("labels.cancel")}
              handlePress={() => {
                handled = true;
                modalRef.closeModal?.();
                void result.cleanup();
              }}
            />
            <ButtonComponent
              label={t("pdf.saveAnyway")}
              handlePress={() => {
                handled = true;
                modalRef.closeModal?.();
                void deliverPdfResult(result);
              }}
            />
          </>,
          () => {
            if (!handled) {
              void result.cleanup();
            }
          },
        );
        return;
      }

      await deliverPdfResult(result);
    } catch (error) {
      logger.error("error converting to PDF", (error as Error).message);
    } finally {
      setProgress(0);
      setConverting(false);
    }
  }, [t, customSize, deliverPdfResult, filename, images, maxSizePdf, sizePdf]);

  const handleImmediateDeleteFromModal = useCallback(
    (page: PdfImageInput) => {
      removeConverterPage(page.id);
    },
    [removeConverterPage],
  );

  const renderItem = useCallback<SortableGridRenderItem<PdfImageInput>>(
    ({ item }) => {
      const handleError = () => {
        removeConverterPage(item.id);
      };

      return (
        <View style={styles.thumbnailWrapper}>
          <Pressable onPress={() => setPreviewPage(item)}>
            <Image
              source={{ uri: item.uri }}
              style={styles.image}
              resizeMode="cover"
              onError={handleError}
            />
            <Text numberOfLines={2} style={styles.thumbnailLabel}>
              {item.name}
            </Text>
          </Pressable>

          <IconButton
            size={16}
            icon="close"
            style={styles.thumbnailCloseButton}
            onPress={(event) => {
              event.stopPropagation();
              confirmDeletePage(item);
            }}
            iconColor={colors.error}
          />
        </View>
      );
    },
    [colors.error, confirmDeletePage, removeConverterPage, styles],
  );

  const isBusy = converting || extractingPdfs;

  return (
    <View style={styles.container}>
      {isSelectingSize && (
        <Menu
          visible
          anchor={anchor}
          onDismiss={() => setIsSelectingSize(false)}
        >
          <ScrollView style={styles.scrollView}>
            {paperSizesRendered}
          </ScrollView>
        </Menu>
      )}

      <Button
        mode="outlined"
        onPress={onPressSelectSizeRef.current}
        style={styles.menuAnchor}
      >
        {t(`pdf.selectCurrentPaperSize`, {
          size:
            sizePdf === "CUSTOM"
              ? t("pdf.customSize")
              : sizePdf === "GET_FROM_IMAGE"
                ? t("pdf.getSizeFromImageFiles")
                : sizePdf,
        })}
      </Button>

      {sizePdf === "CUSTOM" && (
        <>
          <TextInput
            value={String(customSize.width)}
            style={styles.textInput}
            label={t("pdf.customWidth", { width: String(customSize.width) })}
            onChangeText={(text) =>
              !isNaN(Number(text)) &&
              setCustomSize((prev) => ({ ...prev, width: Number(text) }))
            }
            keyboardType="numeric"
          />
          <TextInput
            value={String(customSize.height)}
            style={styles.textInput}
            label={t("pdf.customHeight", { height: String(customSize.height) })}
            onChangeText={(text) =>
              !isNaN(Number(text)) &&
              setCustomSize((prev) => ({ ...prev, height: Number(text) }))
            }
            keyboardType="numeric"
          />
        </>
      )}

      <Divider style={styles.divider} />

      <TextInput
        value={filename}
        style={styles.textInput}
        label={t("common.fileName", { name: filename })}
        onChangeText={setFilename}
      />

      <TextInput
        value={maxSizeText}
        style={styles.textInput}
        label={t("pdf.maxPdfSizeInMB", {
          size: maxSizePdf === -1 ? t("common.unlimited") : String(maxSizePdf),
        })}
        onChangeText={handleChangeMaxSize}
        keyboardType="numeric"
      />

      <View style={styles.pickerButtonsRow}>
        <Button
          mode="contained"
          onPress={handlePressSelectImages}
          disabled={isBusy}
          style={styles.pickerButton}
        >
          {t("pdf.selectImagesToConvert")}
        </Button>

        <Button
          mode="contained-tonal"
          onPress={handlePressAddPdfs}
          disabled={isBusy}
          loading={extractingPdfs}
          style={styles.pickerButton}
        >
          {t("pdf.addPdfs")}
        </Button>
      </View>

      {isBusy && <ProgressBar style={styles.divider} progress={progress} />}

      <Divider style={styles.divider} />

      <GestureHandlerRootView>
        <Animated.ScrollView
          ref={scrollableRef}
          contentContainerStyle={styles.listContainer}
          style={styles.list}
        >
          <Sortable.Grid
            autoScrollEnabled
            data={images}
            rowGap={50}
            columns={3}
            columnGap={10}
            renderItem={renderItem}
            keyExtractor={(item) => item.id}
            scrollableRef={scrollableRef}
            onActiveItemDropped={handleChangeOrder}
          />
        </Animated.ScrollView>
      </GestureHandlerRootView>

      <View style={styles.buttonsContainer}>
        <Button
          mode="outlined"
          onPress={() => {
            void clearConverterPages();
          }}
          style={styles.button}
          disabled={!images.length || isBusy}
        >
          {t("common.deleteAll")}
        </Button>

        <Button
          mode="contained"
          style={styles.button}
          onPress={handlePressConvertToPdf}
          disabled={!images.length || isBusy}
        >
          {!converting ? (
            t("pdf.convertToPdf")
          ) : (
            <ActivityIndicator
              size="small"
              color={colors.background}
              animating
            />
          )}
        </Button>
      </View>

      <PagePreviewModal
        page={previewPage}
        onClose={() => setPreviewPage(null)}
        onDelete={handleImmediateDeleteFromModal}
      />
    </View>
  );
};

export default memoDeep(PDFConverter);
