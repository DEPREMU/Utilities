import {
  PlatformData,
  ExtractPdfPages,
  CreatePdfFromImages,
  DeleteDirectoryPickerFolder,
} from "./platform";
import React from "react";
import { v4 } from "uuid";
import { Timers } from "@common";
import { windowModule } from "@modules";
import type { PdfImageInput } from "@types";

export enum Directories {
  NOTES = "notes",
  VAULT = ".vault",
  TEMP_ZIP = "temp_zip",
  DECRYPTED = "decrypted",
  DIRECTORY_PICKER = "DirectoryPicker",
  IMAGE_MANIPULATOR = "ImageManipulator",
}

const PDF_PAGE_SIZES = {
  "4A0": [4767.87, 6740.79],
  "2A0": [3370.39, 4767.87],
  A0: [2383.94, 3370.39],
  A1: [1683.78, 2383.94],
  A2: [1190.55, 1683.78],
  A3: [841.89, 1190.55],
  A4: [595.28, 841.89],
  A5: [419.53, 595.28],
  A6: [297.64, 419.53],
  A7: [209.76, 297.64],
  A8: [147.4, 209.76],
  A9: [104.88, 147.4],
  A10: [73.7, 104.88],
  B0: [2834.65, 4008.19],
  B1: [2004.09, 2834.65],
  B2: [1417.32, 2004.09],
  B3: [1000.63, 1417.32],
  B4: [708.66, 1000.63],
  B5: [498.9, 708.66],
  B6: [354.33, 498.9],
  B7: [249.45, 354.33],
  B8: [175.75, 249.45],
  B9: [124.72, 175.75],
  B10: [87.87, 124.72],
  C0: [2599.37, 3676.54],
  C1: [1836.85, 2599.37],
  C2: [1298.27, 1836.85],
  C3: [918.43, 1298.27],
  C4: [649.13, 918.43],
  C5: [459.21, 649.13],
  C6: [323.15, 459.21],
  C7: [229.61, 323.15],
  C8: [161.57, 229.61],
  C9: [113.39, 161.57],
  C10: [79.37, 113.39],
  RA0: [2437.8, 3458.27],
  RA1: [1729.13, 2437.8],
  RA2: [1218.9, 1729.13],
  RA3: [864.57, 1218.9],
  RA4: [609.45, 864.57],
  SRA0: [2551.18, 3628.35],
  SRA1: [1814.17, 2551.18],
  SRA2: [1275.59, 1814.17],
  SRA3: [907.09, 1275.59],
  SRA4: [637.8, 907.09],
  Executive: [521.86, 756],
  Folio: [612, 936],
  Legal: [612, 1008],
  Letter: [612, 792],
  Tabloid: [792, 1224],
} as const;

let i = 0;
export const ready = async () => {
  while (i < 3) await Timers.sleep(100);
};

const DATA_PLATFORM: PlatformData = {
  isElectron: false,
  hasBattery: false,
  version: "",
};

windowModule.system.isElectronBuild().then((result) => {
  i++;
  DATA_PLATFORM.isElectron = result;
});
windowModule.system.getNativeData("hasBattery").then((result) => {
  i++;
  if (result === "unknown") return;

  DATA_PLATFORM.hasBattery = result;
});
windowModule.system.getNativeData("version").then((result) => {
  i++;
  DATA_PLATFORM.version = result;
});

export const PDF = React.lazy(() => import("./PDF.web"));

export const getRandomUUID = () => v4();

export const PDFDoc = {
  PageSizes: PDF_PAGE_SIZES,
};

export { DATA_PLATFORM };

const getPdfDisplayBaseName = (pdfUri: string, pdfName?: string) => {
  if (pdfName?.trim()) return pdfName.replace(/\.pdf$/i, "");
  const lastSegment = pdfUri.split("/").pop() ?? "PDF";
  return decodeURIComponent(lastSegment).replace(/\.pdf$/i, "");
};

const base64ToUint8Array = (base64: string): Uint8Array => {
  const clean = base64.includes("base64,")
    ? base64.split("base64,")[1]
    : base64;
  const binary = atob(clean);
  const bytes = new Uint8Array(binary.length);
  for (let idx = 0; idx < binary.length; idx += 1) {
    bytes[idx] = binary.charCodeAt(idx);
  }
  return bytes;
};

const loadPdfBytes = async (pdfUri: string): Promise<Uint8Array> => {
  if (pdfUri.startsWith("file://") && windowModule?.pdf?.readBase64) {
    const base64 = await windowModule.pdf.readBase64(pdfUri);
    if (!base64) {
      throw new Error("Could not read local PDF file.");
    }
    return base64ToUint8Array(base64);
  }

  const response = await fetch(pdfUri);
  if (!response.ok) {
    throw new Error(`Failed to fetch PDF: ${response.status}`);
  }
  return new Uint8Array(await response.arrayBuffer());
};

const canvasToBlob = (canvas: HTMLCanvasElement): Promise<Blob> =>
  new Promise((resolve, reject) => {
    canvas.toBlob(
      (blob) => {
        if (blob) resolve(blob);
        else reject(new Error("Failed to render PDF page to image blob."));
      },
      "image/jpeg",
      0.92,
    );
  });

const blobUriToDataUrl = async (uri: string): Promise<string> => {
  if (uri.startsWith("data:")) return uri;
  const response = await fetch(uri);
  const blob = await response.blob();
  return new Promise<string>((resolve, reject) => {
    const reader = new FileReader();
    reader.onload = () => resolve(String(reader.result));
    reader.onerror = () => reject(new Error("Failed to read image blob."));
    reader.readAsDataURL(blob);
  });
};

/**
 * Extracts all pages from a PDF URI as ordered JPEG blob URLs on Web/Electron.
 *
 * @param pdfUri Source PDF URI (`blob:`, `data:`, `http:`, or `file://`).
 * @param pdfName Optional display name for extracted page labels.
 * @param onProgress Optional extraction progress callback (0..1).
 * @returns Ordered extracted page items and a cleanup callback revoking object URLs.
 */
export const extractPdfPages: ExtractPdfPages = async (
  pdfUri,
  pdfName,
  onProgress,
) => {
  const [pdfjsLib, pdfBytes] = await Promise.all([
    import("pdfjs-dist"),
    loadPdfBytes(pdfUri),
  ]);
  pdfjsLib.GlobalWorkerOptions.workerSrc = new URL(
    "pdf.worker.min.mjs",
    document.baseURI,
  ).href;

  const loadingTask = pdfjsLib.getDocument({ data: pdfBytes });
  const pdfDocument = await loadingTask.promise;

  const pages: PdfImageInput[] = [];
  const createdUrls: string[] = [];
  const baseName = getPdfDisplayBaseName(pdfUri, pdfName);
  const totalPages = pdfDocument.numPages;

  try {
    if (totalPages <= 0) {
      throw new Error("PDF contains no pages.");
    }

    for (let pageNumber = 1; pageNumber <= totalPages; pageNumber += 1) {
      const page = await pdfDocument.getPage(pageNumber);
      const baseViewport = page.getViewport({ scale: 1 });
      const maxDimension = Math.max(1, baseViewport.width, baseViewport.height);
      const scale = Math.min(2, 2048 / maxDimension);
      const viewport = page.getViewport({ scale });

      const canvas = document.createElement("canvas");
      canvas.width = Math.max(1, Math.round(viewport.width));
      canvas.height = Math.max(1, Math.round(viewport.height));

      const context = canvas.getContext("2d");
      if (!context) {
        throw new Error("Could not acquire 2D canvas context.");
      }
      context.fillStyle = "#ffffff";
      context.fillRect(0, 0, canvas.width, canvas.height);

      await page.render({
        canvas,
        canvasContext: context,
        viewport,
      }).promise;

      const blob = await canvasToBlob(canvas);
      const objectUrl = URL.createObjectURL(blob);
      createdUrls.push(objectUrl);

      pages.push({
        id: getRandomUUID(),
        uri: objectUrl,
        name: `${baseName} - ${pageNumber}`,
        sourceType: "pdf-page",
      });

      page.cleanup();
      onProgress?.(pageNumber / totalPages);
    }

    const cleanup = () => {
      createdUrls.forEach((url) => URL.revokeObjectURL(url));
    };

    return { pages, cleanup };
  } catch (error) {
    createdUrls.forEach((url) => URL.revokeObjectURL(url));
    throw error;
  } finally {
    await pdfDocument.cleanup();
    await loadingTask.destroy();
  }
};

/**
 * Generates a PDF from ordered images via Electron IPC, staging browser blob/data URIs into temp files.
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
  const tempImageUris: string[] = [];

  const cleanupTempImages = async () => {
    await Promise.allSettled(
      tempImageUris.map((uri) => windowModule.file.remove(uri)),
    );
  };

  try {
    const normalizedImages: PdfImageInput[] = await Promise.all(
      images.map(async (img) => {
        if (!img.uri.startsWith("blob:") && !img.uri.startsWith("data:")) {
          return img;
        }

        const dataUrl = await blobUriToDataUrl(img.uri);
        const { info } = await windowModule.file.copyToTemp(
          dataUrl,
          `${img.id}.jpg`,
        );

        if (info?.uri) {
          tempImageUris.push(info.uri);
          return { ...img, uri: info.uri };
        }

        return { ...img, uri: dataUrl };
      }),
    );

    const result = await windowModule.pdf.create(
      { images: normalizedImages, options },
      onProgress,
    );

    await cleanupTempImages();

    if (!result) return null;

    return {
      ...result,
      cleanup: async () => {
        await windowModule.file.remove(result.uri);
      },
    };
  } catch (error) {
    await cleanupTempImages();
    throw error;
  }
};

export const deleteDirectoryPickerFolder: DeleteDirectoryPickerFolder = () =>
  void 0;
