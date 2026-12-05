import {
  PDF,
  Logger,
  memoDeep,
  URI_EXTENSION,
  extractPdfPages,
  sanitizeFileName,
} from "@utils";
import { View } from "react-native";
import { REPLACERS } from "@common";
import { modalRef } from "@refs";
import ButtonComponent from "@components/Button/screens";
import { usePDFStore } from "../services/zustand";
import { useLanguage } from "@context/LanguageContext";
import { useStylesPDF } from "@screens/PDF/styles/useStylesPDF";
import * as ExpoFileSystem from "expo-file-system";
import * as DocumentPicker from "expo-document-picker";
import { Button, Divider, ProgressBar } from "react-native-paper";
import React, { useCallback, useEffect, useRef, useState } from "react";

const logger = new Logger("PDFViewer");

const Viewer: React.FC = () => {
  const { t } = useLanguage();
  const { styles } = useStylesPDF();

  const uri = usePDFStore((s) => s.pdfUri);
  const setUriState = usePDFStore((s) => s.setPdfUri);
  const setConverterPages = usePDFStore((s) => s.setConverterPages);
  const setActiveTabIndex = usePDFStore((s) => s.setActiveTabIndex);
  const appendConverterPages = usePDFStore((s) => s.appendConverterPages);
  const registerCleanupCallback = usePDFStore((s) => s.registerCleanupCallback);

  const [pdfName, setPdfName] = useState<string | null>(null);
  const [extracting, setExtracting] = useState<boolean>(false);
  const [extractProgress, setExtractProgress] = useState<number>(0);

  const isExtractingRef = useRef<boolean>(false);

  const displayPdfName = React.useMemo(() => {
    if (pdfName) return pdfName;
    if (!uri) return "PDF";
    const lastSegment = uri.split("/").pop() ?? "PDF";
    return decodeURIComponent(lastSegment).replace(/\.pdf$/i, "") || "PDF";
  }, [uri, pdfName]);

  const handlePressButton = useCallback(async () => {
    if (uri) {
      setUriState("");
      setPdfName(null);
      try {
        new ExpoFileSystem.File(uri).delete();
      } catch {
        // Ignore errors
      }
    } else {
      const pick = await DocumentPicker.getDocumentAsync({
        type: "application/pdf",
        multiple: false,
      });
      if (pick.canceled) return;

      const asset = pick.assets[0];
      setPdfName(asset.name || null);
      setUriState(asset.uri);
    }
  }, [uri, setUriState]);

  const handlePressEdit = useCallback(async () => {
    if (!uri || isExtractingRef.current) return;

    isExtractingRef.current = true;
    setExtracting(true);
    setExtractProgress(0);

    try {
      const { pages, cleanup } = await extractPdfPages(
        uri,
        displayPdfName,
        (progress) => setExtractProgress(progress),
      );

      if (!pages.length) {
        await cleanup();
        modalRef.openSnackBar?.(
          t("pdf.extractError", { name: displayPdfName }),
        );
        return;
      }

      const existingPages = usePDFStore.getState().converterPages;
      if (!existingPages.length) {
        registerCleanupCallback(cleanup);
        setConverterPages(pages);
        setActiveTabIndex(1);
        return;
      }

      modalRef.openModal?.(
        t("pdf.replaceOrAppendTitle"),
        t("pdf.replaceOrAppendMessage"),
        <>
          <ButtonComponent
            label={t("labels.cancel")}
            handlePress={() => {
              modalRef.closeModal?.();
              void cleanup();
            }}
          />
          <ButtonComponent
            label={t("pdf.appendPages")}
            handlePress={() => {
              modalRef.closeModal?.();
              registerCleanupCallback(cleanup);
              appendConverterPages(pages);
              setActiveTabIndex(1);
            }}
          />
          <ButtonComponent
            label={t("pdf.replacePages")}
            handlePress={() => {
              modalRef.closeModal?.();
              void usePDFStore
                .getState()
                .runAllCleanups()
                .then(() => {
                  registerCleanupCallback(cleanup);
                  setConverterPages(pages);
                  setActiveTabIndex(1);
                });
            }}
          />
        </>,
      );
    } catch (error) {
      logger.error("Error extracting PDF pages for editing:", error);
      modalRef.openSnackBar?.(t("pdf.extractError", { name: displayPdfName }));
    } finally {
      isExtractingRef.current = false;
      setExtracting(false);
      setExtractProgress(0);
    }
  }, [
    t,
    uri,
    displayPdfName,
    setActiveTabIndex,
    setConverterPages,
    appendConverterPages,
    registerCleanupCallback,
  ]);

  useEffect(() => {
    if (REPLACERS.isWeb) return;

    if (!uri || (!uri.startsWith("file://") && !uri.startsWith("content://")))
      return;
    const filename = uri.split("/").pop();
    if (!filename) {
      logger.error("Failed to extract filename from URI:", uri);
      return;
    }

    const encodedUri = encodeURI(uri);

    const outputPath = new ExpoFileSystem.Directory(
      ExpoFileSystem.Paths.cache,
      sanitizeFileName(filename),
    );
    const cacheFile = new ExpoFileSystem.File(outputPath);
    const copiedFile = new ExpoFileSystem.File(encodedUri);
    cacheFile.copy(copiedFile);

    if (cacheFile.info()?.exists) {
      const cacheFilePath = URI_EXTENSION + outputPath;

      setUriState(cacheFilePath);
    }

    return () => {
      try {
        cacheFile.delete();
      } catch {
        // Ignore errors
      }
    };
  }, [uri, setUriState]);

  return (
    <View style={styles.container}>
      <View style={styles.viewerActions}>
        <Button
          mode="contained"
          onPress={handlePressButton}
          disabled={extracting}
          style={styles.viewerActionButton}
        >
          {t(uri ? "pdf.close" : "pdf.open")}
        </Button>

        {!!uri && (
          <Button
            mode="contained-tonal"
            onPress={handlePressEdit}
            disabled={extracting}
            loading={extracting}
            style={styles.viewerActionButton}
          >
            {t("common.edit")}
          </Button>
        )}
      </View>

      {extracting && (
        <ProgressBar style={styles.viewerProgress} progress={extractProgress} />
      )}

      <Divider style={styles.divider} />

      {!!uri && (
        <PDF
          enableAntialiasing
          enableDoubleTapZoom
          style={styles.pdf}
          source={{ uri: uri || "" }}
          maxScale={20}
          minScale={0.5}
          fitPolicy={2}
        />
      )}
    </View>
  );
};

export default memoDeep(Viewer);
