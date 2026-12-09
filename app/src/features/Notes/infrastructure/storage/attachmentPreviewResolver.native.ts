import { File } from "expo-file-system";
import * as PDFLib from "pdf-lib";
import { ImageManipulator, SaveFormat } from "expo-image-manipulator";
import { extractPdfPages } from "@utils";
import { NotesAttachmentPreviewResolver } from "@screens/Notes/domain/contracts";
import { ExtractedAttachmentPreview } from "@screens/Notes/domain/models";
import { getAttachmentPreviewKind } from "@screens/Notes/domain/attachments";
import type { NotesAttachment, NotesResolvedAttachment } from "@types";

const MAX_SNIPPET_CHARS = 480;
const MAX_SNIPPET_LINES = 8;
const MAX_ANDROID_PDF_THUMB_PAGES = 8;

const formatTextSnippet = (raw: string): string => {
  const normalized = raw.replace(/\r\n/g, "\n").trim();
  if (!normalized) return "";
  const lines = normalized.split("\n").slice(0, MAX_SNIPPET_LINES);
  const joined = lines.join("\n");
  if (joined.length <= MAX_SNIPPET_CHARS) return joined;
  return `${joined.slice(0, MAX_SNIPPET_CHARS)}...`;
};

const buildDataUriFromImageFile = async (
  uri: string,
  mimeType: string | null,
): Promise<string> => {
  try {
    const context = ImageManipulator.manipulate(uri, {
      maxWidth: 1400,
      maxHeight: 1400,
    });
    const rendered = await context.renderAsync();
    const isPng = mimeType === "image/png" || mimeType === "image/webp";
    const saved = await rendered.saveAsync({
      base64: true,
      compress: 0.86,
      format: isPng ? SaveFormat.PNG : SaveFormat.JPEG,
    });
    try {
      const tempFile = new File(saved.uri);
      if (tempFile.exists) tempFile.delete();
    } catch {
      // Ignore errors
    }
    if (saved.base64) {
      const outMime = isPng ? "image/png" : "image/jpeg";
      return `data:${outMime};base64,${saved.base64}`;
    }
  } catch {
    // Ignore errors
  }

  try {
    const file = new File(uri);
    const base64 = await file.base64();
    const safeMime = mimeType?.startsWith("image/") ? mimeType : "image/jpeg";
    return `data:${safeMime};base64,${base64}`;
  } catch {
    return uri;
  }
};

const extractNativePdfPreview = async (
  uri: string,
  name: string,
): Promise<ExtractedAttachmentPreview> => {
  let pageCount: number | null;

  try {
    const bytes = await new File(uri).bytes();
    const pdfDoc = await PDFLib.PDFDocument.load(bytes, {
      ignoreEncryption: true,
    });
    pageCount = pdfDoc.getPageCount() || null;
  } catch {
    pageCount = null;
  }

  if (pageCount && pageCount > MAX_ANDROID_PDF_THUMB_PAGES) {
    return { pageCount, thumbnailUri: null };
  }

  try {
    const extracted = await extractPdfPages(uri, name);
    try {
      const firstPage = extracted.pages[0];
      if (!firstPage?.uri) return { pageCount, thumbnailUri: null };
      const thumbDataUri = await buildDataUriFromImageFile(
        firstPage.uri,
        "image/jpeg",
      );
      return {
        pageCount: pageCount ?? extracted.pages.length,
        thumbnailUri: thumbDataUri,
      };
    } finally {
      extracted.cleanup();
    }
  } catch {
    return { pageCount, thumbnailUri: null };
  }
};

export const createAttachmentPreviewResolver =
  (): NotesAttachmentPreviewResolver => {
    const previewCache = new Map<string, ExtractedAttachmentPreview>();
    const imageDataUriCache = new Map<string, string>();
    const fullTextCache = new Map<string, string>();
    const pendingPreview = new Map<
      string,
      Promise<ExtractedAttachmentPreview>
    >();

    const extract = async (
      attachment: Pick<NotesAttachment, "id" | "uri" | "name" | "mimeType">,
    ): Promise<ExtractedAttachmentPreview> => {
      const cached = previewCache.get(attachment.id);
      if (cached) return cached;

      const inflight = pendingPreview.get(attachment.id);
      if (inflight) return inflight;

      const task = (async (): Promise<ExtractedAttachmentPreview> => {
        const previewKind = getAttachmentPreviewKind(attachment);

        if (previewKind === "text") {
          try {
            const text = await new File(attachment.uri).text();
            fullTextCache.set(attachment.id, text);
            const result: ExtractedAttachmentPreview = {
              previewText: formatTextSnippet(text),
            };
            previewCache.set(attachment.id, result);
            return result;
          } catch {
            return {};
          }
        }

        if (previewKind === "pdf") {
          const pdfPreview = await extractNativePdfPreview(
            attachment.uri,
            attachment.name,
          );
          previewCache.set(attachment.id, pdfPreview);
          return pdfPreview;
        }

        return {};
      })().finally(() => {
        pendingPreview.delete(attachment.id);
      });

      pendingPreview.set(attachment.id, task);
      return task;
    };

    const resolveImageDisplayUri = async (
      attachment: NotesAttachment,
    ): Promise<string> => {
      const cached = imageDataUriCache.get(attachment.id);
      if (cached) return cached;
      const dataUri = await buildDataUriFromImageFile(
        attachment.uri,
        attachment.mimeType,
      );
      imageDataUriCache.set(attachment.id, dataUri);
      return dataUri;
    };

    return {
      extractInitialPreview: extract,

      resolveAttachmentForEditor: async (
        attachment,
      ): Promise<NotesResolvedAttachment> => {
        const previewKind = getAttachmentPreviewKind(attachment);

        if (previewKind === "image") {
          const displayUri = await resolveImageDisplayUri(attachment);
          return {
            ...attachment,
            previewKind,
            displayUri,
            thumbnailUri: null,
            previewText: null,
            pageCount: null,
          };
        }

        const preview =
          previewKind === "pdf" || previewKind === "text"
            ? await extract(attachment)
            : {};

        return {
          ...attachment,
          previewKind,
          displayUri: attachment.uri,
          thumbnailUri: preview.thumbnailUri ?? null,
          previewText: preview.previewText ?? null,
          pageCount: preview.pageCount ?? null,
        };
      },

      readFullTextContent: async (attachment) => {
        const cached = fullTextCache.get(attachment.id);
        if (typeof cached === "string") return cached;
        try {
          const text = await new File(attachment.uri).text();
          fullTextCache.set(attachment.id, text);
          return text;
        } catch {
          return null;
        }
      },

      clearCachedAttachment: (attachmentId) => {
        previewCache.delete(attachmentId);
        imageDataUriCache.delete(attachmentId);
        fullTextCache.delete(attachmentId);
      },
    };
  };
