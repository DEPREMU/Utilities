import {
  File,
  Logger,
  RequestError,
  getHandlerGet,
  STATUS_RESPONSE,
} from "@common";
import path from "path";
import { config } from "@/config";
import { prisma } from "@/database";

const logger = new Logger("NotesGet");

const isInsideBaseDir = (targetPath: string, baseDir: string): boolean => {
  const resolvedTarget = path.resolve(targetPath);
  const resolvedBase = path.resolve(baseDir);
  const relative = path.relative(resolvedBase, resolvedTarget);
  return (
    relative !== "" &&
    relative !== ".." &&
    !relative.startsWith(`..${path.sep}`) &&
    !path.isAbsolute(relative)
  );
};

export const handleDownloadNoteAttachment = getHandlerGet(
  "/notes",
  "/attachments/:attachmentId",
  async ({ params }, _sendResponse, { req, res }) => {
    const attachmentId = params.attachmentId;

    const userId = req.user.token.data.userId;
    const source = await prisma.noteSource.findFirst({
      where: {
        id: attachmentId,
        note: { userId, deletedAt: null },
        deletedAt: null,
      },
    });

    if (!source || !source.uri) {
      throw new RequestError(
        STATUS_RESPONSE.NOT_FOUND,
        "Attachment not found on server",
      );
    }

    const notesDir = path.resolve(config.getRoutes("NOTES_DIR"));
    const filePath = path.resolve(notesDir, source.uri);

    if (!isInsideBaseDir(filePath, notesDir)) {
      throw new RequestError(
        STATUS_RESPONSE.BAD_REQUEST,
        "Invalid attachment path",
      );
    }

    const file = new File(filePath);
    const stats = await file.stats();
    if (!stats || !stats.isFile()) {
      throw new RequestError(
        STATUS_RESPONSE.NOT_FOUND,
        "Attachment file missing on server",
      );
    }

    const safeName = (source.name || "attachment").replace(/["\r\n]/g, "_");
    res.setHeader(
      "Content-Type",
      source.mimeType || "application/octet-stream",
    );
    res.setHeader(
      "Content-Disposition",
      `inline; filename="${safeName}"; filename*=UTF-8''${encodeURIComponent(safeName)}`,
    );

    res.sendFile(filePath, (err) => {
      if (!err) return;
      logger.error("Error streaming note attachment:", err);
    });
  },
);
