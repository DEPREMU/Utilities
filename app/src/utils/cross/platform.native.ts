import PDF from "react-native-pdf";
import { Image } from "react-native";
import { Logger } from "../TOP_LEVEL";
import * as PDFLib from "pdf-lib";
import { randomUUID } from "react-native-quick-crypto";
import * as ExpoFileSystem from "expo-file-system";
import type { PdfImageInput } from "@types";
import { NativeFunctionsModule } from "@modules";
import { ImageManipulator, SaveFormat } from "expo-image-manipulator";
import { Timers, optimizePdfForTargetSize } from "@common";
import { CreatePdfFromImages, ExtractPdfPages, PlatformData } from "./platform";

export enum Directories {
  NOTES = "notes",
  VAULT = ".vault",
  TEMP_ZIP = "temp_zip",
  DECRYPTED = "decrypted",
  DIRECTORY_PICKER = "DirectoryPicker",
  IMAGE_MANIPULATOR = "ImageManipulator",
}

const logger = new Logger("CrossPlatformNative");

export const ready = async () => {};

export const DATA_PLATFORM: PlatformData = {
  version: "",
  hasBattery: true,
  isElectron: false,
};

export const deleteDirectoryPickerFolder = () => {
  Timers.setTimeout(() => {
    try {
      new ExpoFileSystem.Directory(
        ExpoFileSystem.Paths.cache,
        Directories.DIRECTORY_PICKER,
      ).delete();
    } catch {
      // Ignore errors
    }
  }, 1000);
};

export const deleteDirectoryImageManipulatorFolder = () => {
  Timers.setTimeout(() => {
    try {
      new ExpoFileSystem.Directory(
        ExpoFileSystem.Paths.cache,
        Directories.IMAGE_MANIPULATOR,
      ).delete();
    } catch {
      // Ignore errors
    }
  }, 1000);
};

export { PDF };

export const getRandomUUID = () => randomUUID();

export const PDFDoc = PDFLib;

const getPdfDisplayBaseName = (pdfUri: string, pdfName?: string) => {
  if (pdfName?.trim()) return pdfName.replace(/\.pdf$/i, "");
  const lastSegment = pdfUri.split("/").pop() ?? "PDF";
  return decodeURIComponent(lastSegment).replace(/\.pdf$/i, "");
};

/**
 * Extracts all pages from a local PDF URI as ordered JPEG image inputs on Android.
 *
 * @param pdfUri Source PDF URI (`file://` or `content://`).
 * @param pdfName Optional display name for extracted page labels.
 * @param onProgress Optional extraction progress callback (0..1).
 * @returns Ordered extracted page items and a cleanup callback for temporary page images.
 */
export const extractPdfPages: ExtractPdfPages = async (
  pdfUri,
  pdfName,
  onProgress,
) => {
  const unsubscribe = NativeFunctionsModule.subscribeToProgressPdfExtract(
    (progress, eventUri) => {
      if (eventUri === pdfUri) {
        onProgress?.(Math.max(0, Math.min(1, progress / 100)));
      }
    },
  );

  try {
    const pageUris = await NativeFunctionsModule.extractPdfPages(pdfUri);
    const baseName = getPdfDisplayBaseName(pdfUri, pdfName);

    const pages: PdfImageInput[] = pageUris.map((uri, index) => ({
      id: getRandomUUID(),
      uri,
      name: `${baseName} - ${index + 1}`,
      sourceType: "pdf-page",
    }));

    const firstUri = pageUris[0];
    const parentDirUri = firstUri
      ? firstUri.slice(0, firstUri.lastIndexOf("/"))
      : "";

    const cleanup = () => {
      if (!parentDirUri) return;
      try {
        new ExpoFileSystem.Directory(parentDirUri).delete();
      } catch {
        // Ignore cleanup failures
      }
    };

    onProgress?.(1);
    return { pages, cleanup };
  } finally {
    unsubscribe();
  }
};

type MeasuredImage = {
  item: PdfImageInput;
  width: number;
  height: number;
};

const resolveImagePageDimensions = (
  measured: MeasuredImage,
  options: Parameters<CreatePdfFromImages>[1],
): [number, number] => {
  if (options.sizePdf === "CUSTOM") {
    return [
      Math.max(1, options.customSize.width),
      Math.max(1, options.customSize.height),
    ];
  }
  if (options.sizePdf !== "GET_FROM_IMAGE") {
    const namedSize =
      PDFDoc.PageSizes[options.sizePdf as keyof typeof PDFDoc.PageSizes];
    if (namedSize) return [namedSize[0], namedSize[1]];
  }
  return [Math.max(1, measured.width), Math.max(1, measured.height)];
};

const measureImages = async (
  images: PdfImageInput[],
): Promise<MeasuredImage[]> => {
  const measured: MeasuredImage[] = [];
  for (const item of images) {
    if (!item.uri) continue;
    try {
      const dimensions = await Image.getSize(item.uri);
      measured.push({
        item,
        width: Math.max(1, dimensions.width),
        height: Math.max(1, dimensions.height),
      });
    } catch (error) {
      logger.error("PDF", "error measuring image dimensions", error);
    }
  }
  return measured;
};

/**
 * Generates a PDF from ordered images with adaptive JPEG quality and resolution compression.
 *
 * @param images Ordered image/page entries.
 * @param options Output filename, paper size, and optional max size in MB.
 * @param onProgress Optional overall progress callback (0..1).
 * @returns Generated PDF metadata, size status, and cleanup callback.
 */
export const createPdfFromImages: CreatePdfFromImages = async (
  images,
  options,
  onProgress,
) => {
  if (!images.length) return null;

  const measuredImages = await measureImages(images);
  if (!measuredImages.length) return null;

  const { maxSizePdf, filename } = options;

  const optimizationResult = await optimizePdfForTargetSize<Uint8Array>(
    maxSizePdf,
    async (quality, scale, onAttemptProgress) => {
      const doc = await PDFDoc.PDFDocument.create();
      const total = measuredImages.length;

      for (let idx = 0; idx < total; idx += 1) {
        const entry = measuredImages[idx];
        onAttemptProgress((idx + 0.5) / total);

        const pageSize = resolveImagePageDimensions(entry, options);
        const [pageWidth, pageHeight] = pageSize;

        const baseWidth =
          options.sizePdf === "GET_FROM_IMAGE"
            ? entry.width
            : Math.max(pageWidth, Math.min(entry.width, pageWidth * 2));
        const baseHeight =
          options.sizePdf === "GET_FROM_IMAGE"
            ? entry.height
            : Math.max(pageHeight, Math.min(entry.height, pageHeight * 2));

        const targetWidth = Math.max(120, Math.round(baseWidth * scale));
        const targetHeight = Math.max(120, Math.round(baseHeight * scale));

        const manipulatedImage = ImageManipulator.manipulate(entry.item.uri, {
          maxWidth: targetWidth,
          maxHeight: targetHeight,
        });
        manipulatedImage.resize({
          width: targetWidth,
          height: targetHeight,
        });

        const renderedImage = await manipulatedImage.renderAsync();
        const savedImage = await renderedImage.saveAsync({
          compress: quality,
          format: SaveFormat.JPEG,
        });

        const tempImageFile = new ExpoFileSystem.File(savedImage.uri);
        try {
          const imageBytes = await tempImageFile.bytes();
          const newPage = doc.addPage(pageSize);
          const embeddedImage = await doc.embedJpg(imageBytes);
          newPage.drawImage(embeddedImage, {
            x: 0,
            y: 0,
            width: pageWidth,
            height: pageHeight,
          });
        } finally {
          try {
            tempImageFile.delete();
          } catch {
            // Ignore temp file deletion error
          }
        }

        onAttemptProgress((idx + 1) / total);
      }

      const pdfBytes = await doc.save();
      return {
        payload: pdfBytes,
        sizeBytes: pdfBytes.length,
      };
    },
    onProgress,
  );

  if (!optimizationResult) return null;

  const fileName = filename.endsWith(".pdf") ? filename : `${filename}.pdf`;
  const file = new ExpoFileSystem.File(ExpoFileSystem.Paths.cache, fileName);
  file.write(optimizationResult.payload);

  return {
    uri: file.uri,
    fileName,
    exceededMaxSize: optimizationResult.exceededMaxSize,
    actualSizeBytes: optimizationResult.actualSizeBytes,
    targetSizeBytes: optimizationResult.targetSizeBytes,
    cleanup: async () => {
      deleteDirectoryPickerFolder();
      deleteDirectoryImageManipulatorFolder();
      try {
        file.delete();
      } catch {
        // Ignore temp PDF deletion error
      }
    },
  };
};
