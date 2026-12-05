import {
  File,
  Directory,
  URI_EXTENSION,
  optimizePdfForTargetSize,
} from "@common";
import fs from "node:fs";
import path from "path";
import sharp from "sharp";
import { Paths } from "./vars";
import { Logger } from "./logger";
import PDFDocument from "pdfkit";
import type { PdfCreateRequest, PdfCreateResult, PdfImageInput } from "@types";

const logger = new Logger("PDF");

const getFilePathFromUri = (uri: string) => {
  if (!uri) return "";
  if (uri.startsWith(URI_EXTENSION)) return uri.replace(URI_EXTENSION, "");
  if (uri.startsWith(URI_EXTENSION.slice(0, -1)))
    return uri.replace(URI_EXTENSION.slice(0, -1), "");
  return uri;
};

const getPdfFileName = (fileName: string) =>
  fileName.toLowerCase().endsWith(".pdf") ? fileName : `${fileName}.pdf`;

/**
 * Reads a local PDF file URI and returns its base64-encoded bytes.
 *
 * @param uri Local file path or `file://` URI.
 * @returns Base64 string or `null` if the file cannot be read.
 */
export const readPdfBase64 = async (uri: string): Promise<string | null> => {
  try {
    const filePath = getFilePathFromUri(uri);
    if (!filePath) return null;

    const buffer = await fs.promises.readFile(filePath);
    return buffer.toString("base64");
  } catch (error) {
    logger.error("Error reading PDF file:", error);
    return null;
  }
};

const resolveImageSource = (uri: string): string | Buffer | null => {
  if (!uri) return null;
  if (uri.startsWith("data:")) {
    const commaIdx = uri.indexOf(",");
    if (commaIdx === -1) return null;
    return Buffer.from(uri.slice(commaIdx + 1), "base64");
  }
  const filePath = getFilePathFromUri(uri);
  return filePath || null;
};

type PreparedImage = {
  item: PdfImageInput;
  source: string | Buffer;
  width: number;
  height: number;
};

const prepareImages = async (
  images: PdfImageInput[],
): Promise<PreparedImage[]> => {
  const prepared: PreparedImage[] = [];

  for (const item of images) {
    try {
      const source = resolveImageSource(item.uri);
      if (!source) continue;

      if (typeof source === "string") {
        const exists = await new File(source).exists();
        if (!exists) continue;
      }

      const metadata = await sharp(source).metadata();
      const width = metadata.width ?? 0;
      const height = metadata.height ?? 0;
      if (!width || !height) continue;

      prepared.push({ item, source, width, height });
    } catch (error) {
      logger.error("Error reading image metadata for PDF:", error);
    }
  }

  return prepared;
};

const resolvePageSize = (
  entry: PreparedImage,
  options: PdfCreateRequest["options"],
): [number, number] | string => {
  if (options.sizePdf === "CUSTOM") {
    return [
      Math.max(1, options.customSize.width),
      Math.max(1, options.customSize.height),
    ];
  }
  if (options.sizePdf === "GET_FROM_IMAGE") {
    return [entry.width, entry.height];
  }
  return options.sizePdf;
};

/**
 * Creates a PDF from ordered images with adaptive JPEG quality and resolution compression.
 *
 * @param request Image entries and PDF export options.
 * @param onProgress Optional overall progress callback (0..1).
 * @returns Generated PDF URI, filename, and size optimization metadata.
 */
export const createPDFWithImages = async (
  request: PdfCreateRequest,
  onProgress?: (progress: number) => void,
): Promise<PdfCreateResult | null> => {
  const { images, options } = request;
  const fileName = getPdfFileName(options.filename);

  const outputDir = path.join(Paths.TEMP, "pdf");
  const dir = new Directory(outputDir);
  await dir.mkdir({ recursive: true });
  const outputPath = path.join(outputDir, fileName);

  const preparedImages = await prepareImages(images);
  if (!preparedImages.length) return null;

  const optimizationResult = await optimizePdfForTargetSize<Buffer>(
    options.maxSizePdf,
    async (quality, scale, onAttemptProgress) => {
      const doc = new PDFDocument({ autoFirstPage: false });
      const chunks: Buffer[] = [];

      const pdfBufferPromise = new Promise<Buffer>((resolve, reject) => {
        doc.on("data", (chunk: Buffer) => chunks.push(chunk));
        doc.on("end", () => resolve(Buffer.concat(chunks)));
        doc.on("error", (err: Error) => reject(err));
      });

      const jpegQuality = Math.max(1, Math.min(100, Math.round(quality * 100)));
      const total = preparedImages.length;

      for (let idx = 0; idx < total; idx += 1) {
        const entry = preparedImages[idx];
        onAttemptProgress((idx + 0.5) / total);

        const sizeSpec = resolvePageSize(entry, options);
        doc.addPage({
          size: sizeSpec as string | [number, number],
        });

        const pageWidth = doc.page.width;
        const pageHeight = doc.page.height;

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

        const resizedImage = await sharp(entry.source)
          .flatten({ background: "#ffffff" })
          .resize(targetWidth, targetHeight, { fit: "fill" })
          .jpeg({ quality: jpegQuality })
          .toBuffer();

        doc.image(resizedImage, 0, 0, {
          width: pageWidth,
          height: pageHeight,
        });

        onAttemptProgress((idx + 1) / total);
      }

      doc.end();
      const pdfBuffer = await pdfBufferPromise;

      return {
        payload: pdfBuffer,
        sizeBytes: pdfBuffer.length,
      };
    },
    onProgress,
  );

  if (!optimizationResult) return null;

  const createdFile = await dir.createFile(
    fileName,
    optimizationResult.payload,
  );
  if (createdFile instanceof Error) {
    throw createdFile;
  }

  return {
    uri: `${URI_EXTENSION}${outputPath}`,
    fileName,
    exceededMaxSize: optimizationResult.exceededMaxSize,
    actualSizeBytes: optimizationResult.actualSizeBytes,
    targetSizeBytes: optimizationResult.targetSizeBytes,
  };
};
