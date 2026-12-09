import { NotesAttachmentPreviewResolver } from "@screens/Notes/domain/contracts";
import { ExtractedAttachmentPreview } from "@screens/Notes/domain/models";
import { getAttachmentPreviewKind } from "@screens/Notes/domain/attachments";
import type { NotesAttachment, NotesResolvedAttachment } from "@types";

const MAX_SNIPPET_CHARS = 480;
const MAX_SNIPPET_LINES = 8;

const formatTextSnippet = (raw: string): string => {
  const normalized = raw.replace(/\r\n/g, "\n").trim();
  if (!normalized) return "";
  const lines = normalized.split("\n").slice(0, MAX_SNIPPET_LINES);
  const joined = lines.join("\n");
  if (joined.length <= MAX_SNIPPET_CHARS) return joined;
  return `${joined.slice(0, MAX_SNIPPET_CHARS)}...`;
};

const fetchBytes = async (uri: string): Promise<Uint8Array> => {
  const response = await fetch(uri);
  if (!response.ok) {
    throw new Error(`Failed to fetch attachment bytes (${response.status}).`);
  }
  return new Uint8Array(await response.arrayBuffer());
};

const extractWebPdfPreview = async (
  uri: string,
): Promise<ExtractedAttachmentPreview> => {
  try {
    const [pdfjsLib, pdfBytes] = await Promise.all([
      import("pdfjs-dist"),
      fetchBytes(uri),
    ]);
    pdfjsLib.GlobalWorkerOptions.workerSrc = new URL(
      "pdf.worker.min.mjs",
      document.baseURI,
    ).href;

    const loadingTask = pdfjsLib.getDocument({ data: pdfBytes });
    const pdfDocument = await loadingTask.promise;

    try {
      const pageCount = pdfDocument.numPages || null;
      if (!pageCount || pageCount <= 0) {
        return { pageCount: null, thumbnailUri: null };
      }

      const firstPage = await pdfDocument.getPage(1);
      const baseViewport = firstPage.getViewport({ scale: 1 });
      const scale = Math.min(1.5, 420 / Math.max(1, baseViewport.width));
      const viewport = firstPage.getViewport({ scale });

      const canvas = document.createElement("canvas");
      canvas.width = Math.max(1, Math.round(viewport.width));
      canvas.height = Math.max(1, Math.round(viewport.height));

      const context = canvas.getContext("2d");
      if (!context) {
        firstPage.cleanup();
        return { pageCount, thumbnailUri: null };
      }

      context.fillStyle = "#ffffff";
      context.fillRect(0, 0, canvas.width, canvas.height);

      await firstPage.render({
        canvas,
        canvasContext: context,
        viewport,
      }).promise;

      const thumbnailUri = canvas.toDataURL("image/jpeg", 0.78);
      firstPage.cleanup();

      return { pageCount, thumbnailUri };
    } finally {
      await pdfDocument.cleanup();
      await loadingTask.destroy();
    }
  } catch {
    return { pageCount: null, thumbnailUri: null };
  }
};

export const createAttachmentPreviewResolver =
  (): NotesAttachmentPreviewResolver => {
    const previewCache = new Map<string, ExtractedAttachmentPreview>();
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
            const response = await fetch(attachment.uri);
            if (response.ok) {
              const text = await response.text();
              fullTextCache.set(attachment.id, text);
              const result: ExtractedAttachmentPreview = {
                previewText: formatTextSnippet(text),
              };
              previewCache.set(attachment.id, result);
              return result;
            }
          } catch {
            // Ignore errors
          }
          return {};
        }

        if (previewKind === "pdf") {
          const pdfPreview = await extractWebPdfPreview(attachment.uri);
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

    return {
      extractInitialPreview: extract,

      resolveAttachmentForEditor: async (
        attachment,
      ): Promise<NotesResolvedAttachment> => {
        const previewKind = getAttachmentPreviewKind(attachment);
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
          const response = await fetch(attachment.uri);
          if (!response.ok) return null;
          const text = await response.text();
          fullTextCache.set(attachment.id, text);
          return text;
        } catch {
          return null;
        }
      },

      clearCachedAttachment: (attachmentId) => {
        previewCache.delete(attachmentId);
        fullTextCache.delete(attachmentId);
      },
    };
  };
