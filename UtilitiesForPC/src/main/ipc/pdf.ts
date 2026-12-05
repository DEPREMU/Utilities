import { Logger } from "../utils/logger";
import { IpcHandlersRecord } from "./types";
import { createPDFWithImages, readPdfBase64 } from "../utils/pdf";

const logger = new Logger("IPC-PDF");

export const pdfIpcHandlers: IpcHandlersRecord<
  "pdf.create" | "pdf.readBase64"
> = {
  "pdf.create": {
    type: "handle",
    func: async (event, request) => {
      try {
        logger.log(
          `Received pdf.create request with ${request?.images?.length || 0} images`,
        );
        const result = await createPDFWithImages(request, (progress) => {
          event.sender.send("create-pdf-progress", progress);
        });
        return result;
      } catch (error) {
        logger.error("Error creating PDF:", error);
        return null;
      }
    },
  },
  "pdf.readBase64": {
    type: "handle",
    func: async (_event, uri) => {
      try {
        return await readPdfBase64(uri);
      } catch (error) {
        logger.error("Error reading PDF base64:", error);
        return null;
      }
    },
  },
};
