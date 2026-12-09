import {
  NotesAttachmentType,
  NotesSyncNotePayload,
  NotesSyncFolderPayload,
  NotesSyncAttachmentMeta,
} from "@types";
import {
  File,
  Logger,
  Directory,
  getHandlerPost,
  STATUS_RESPONSE,
} from "@common";
import path from "path";
import Busboy from "busboy";
import { config } from "@/config";
import { prisma } from "@/database";
import { pipeline } from "node:stream/promises";
import { randomUUID } from "node:crypto";
import { SourceType } from "@/generated/prisma";

const logger = new Logger("NotesPost");

const MAX_ATTACHMENT_SIZE = 100 * 1024 * 1024;
const UUID_REGEX =
  /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;

const VALID_SOURCE_TYPES = new Set<SourceType>([
  "image",
  "video",
  "audio",
  "document",
  "other",
]);

type UploadAttachmentMetadata = {
  name: string;
  size: number | null;
  type: NotesAttachmentType;
  notes: [];
  noteId: string;
  mimeType: string | null;
  durationMs?: number | null;
  attachmentId: string;
};

const normalizeSourceType = (value: unknown): SourceType =>
  typeof value === "string" && VALID_SOURCE_TYPES.has(value as SourceType)
    ? (value as SourceType)
    : "other";

const parseIsoDate = (raw: unknown, fallback: Date): Date => {
  if (typeof raw !== "string") return fallback;
  const parsed = new Date(raw);
  return Number.isNaN(parsed.getTime()) ? fallback : parsed;
};

const sanitizeFileName = (name: string): string =>
  (name || "file").replace(/[^a-zA-Z0-9._-]/g, "_").slice(0, 120);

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

const toSyncAttachmentMeta = (row: {
  id: string;
  type: SourceType;
  name: string | null;
  size: number | null;
  noteId: string;
  mimeType: string | null;
  createdAt: Date;
  deletedAt: Date | null;
  durationMs: number | null;
}): NotesSyncAttachmentMeta => ({
  id: row.id,
  type: row.type,
  size: row.size,
  name: row.name || "attachment",
  noteId: row.noteId,
  mimeType: row.mimeType,
  createdAt: row.createdAt.toISOString(),
  deletedAt: row.deletedAt ? row.deletedAt.toISOString() : null,
  durationMs: row.durationMs,
});

export const handleSyncNotes = getHandlerPost(
  "/notes",
  "/sync",
  async ({ body }, sendResponse, { req }) => {
    const userId = req.user.token.data.userId;
    const now = new Date();
    const incomingFolders = Array.isArray(body.folders) ? body.folders : [];
    const incomingNotes = Array.isArray(body.notes) ? body.notes : [];
    const parsedLastSync =
      typeof body.lastSyncedAt === "string" && body.lastSyncedAt
        ? parseIsoDate(body.lastSyncedAt, new Date(0))
        : null;

    const obsoleteFilesToRemove: string[] = [];

    const txResult = await prisma.$transaction(async (tx) => {
      const ownedFolderIds = new Set(
        (
          await tx.noteFolder.findMany({
            where: { userId },
            select: { id: true },
          })
        ).map((item) => item.id),
      );

      for (const folder of incomingFolders) {
        if (!UUID_REGEX.test(folder.id)) continue;

        const createdAt = parseIsoDate(folder.createdAt, now);
        const updatedAt = parseIsoDate(folder.updatedAt, now);
        const deletedAt = folder.deletedAt
          ? parseIsoDate(folder.deletedAt, updatedAt)
          : null;

        const existing = await tx.noteFolder.findUnique({
          where: { id: folder.id },
          select: { userId: true, updatedAt: true },
        });

        if (existing && existing.userId !== userId) continue;

        if (!existing) {
          await tx.noteFolder.create({
            data: {
              id: folder.id,
              userId,
              name: folder.name.trim() || "Folder",
              createdAt,
              updatedAt,
              deletedAt,
            },
          });
          ownedFolderIds.add(folder.id);
        } else if (updatedAt.getTime() >= existing.updatedAt.getTime()) {
          await tx.noteFolder.update({
            where: { id: folder.id },
            data: {
              name: folder.name.trim() || "Folder",
              updatedAt,
              deletedAt,
            },
          });
        }
      }

      for (const note of incomingNotes) {
        if (!UUID_REGEX.test(note.id)) continue;

        const createdAt = parseIsoDate(note.createdAt, now);
        const updatedAt = parseIsoDate(note.updatedAt, now);
        const deletedAt = note.deletedAt
          ? parseIsoDate(note.deletedAt, updatedAt)
          : null;
        const safeFolderId =
          note.folderId &&
          UUID_REGEX.test(note.folderId) &&
          ownedFolderIds.has(note.folderId)
            ? note.folderId
            : null;

        const existing = await tx.notes.findUnique({
          where: { id: note.id },
          select: {
            userId: true,
            updatedAt: true,
            deletedAt: true,
            sources: {
              select: { id: true, uri: true, deletedAt: true },
            },
          },
        });

        if (existing && existing.userId !== userId) continue;

        const isNoteAccepted =
          !existing || updatedAt.getTime() >= existing.updatedAt.getTime();

        if (!existing) {
          await tx.notes.create({
            data: {
              id: note.id,
              userId,
              title: note.title || "Untitled",
              content: note.content || "",
              folderId: safeFolderId,
              isPinned: Boolean(note.isPinned),
              isHidden: Boolean(note.isHidden),
              createdAt,
              updatedAt,
              deletedAt,
            },
          });
        } else if (isNoteAccepted) {
          await tx.notes.update({
            where: { id: note.id },
            data: {
              title: note.title || "Untitled",
              content: note.content || "",
              folderId: safeFolderId,
              isPinned: Boolean(note.isPinned),
              isHidden: Boolean(note.isHidden),
              updatedAt,
              deletedAt,
            },
          });
        }

        const incomingAttachments = Array.isArray(note.attachments)
          ? note.attachments
          : [];

        if (!isNoteAccepted) {
          if (!existing.deletedAt && !deletedAt) {
            for (const att of incomingAttachments) {
              if (!UUID_REGEX.test(att.id) || att.deletedAt) continue;
              const attCreatedAt = parseIsoDate(att.createdAt, now);
              if (attCreatedAt.getTime() < existing.updatedAt.getTime()) {
                continue;
              }
              const existingSource = await tx.noteSource.findUnique({
                where: { id: att.id },
                select: { id: true },
              });
              if (existingSource) continue;
              await tx.noteSource.create({
                data: {
                  id: att.id,
                  noteId: note.id,
                  uri: "",
                  type: normalizeSourceType(att.type),
                  name: att.name,
                  mimeType: att.mimeType,
                  size: typeof att.size === "number" ? att.size : null,
                  durationMs:
                    typeof att.durationMs === "number" ? att.durationMs : null,
                  createdAt: attCreatedAt,
                  deletedAt: null,
                },
              });
            }
          }
          continue;
        }

        const activeIncomingIds = new Set<string>();

        for (const att of incomingAttachments) {
          if (!UUID_REGEX.test(att.id)) continue;
          if (!att.deletedAt) activeIncomingIds.add(att.id);

          const attCreatedAt = parseIsoDate(att.createdAt, now);
          const attDeletedAt =
            deletedAt ??
            (att.deletedAt ? parseIsoDate(att.deletedAt, now) : null);

          const existingSource = await tx.noteSource.findUnique({
            where: { id: att.id },
            select: { id: true, noteId: true, uri: true },
          });

          if (existingSource && existingSource.noteId !== note.id) continue;

          if (!existingSource) {
            await tx.noteSource.create({
              data: {
                id: att.id,
                noteId: note.id,
                uri: "",
                type: normalizeSourceType(att.type),
                name: att.name,
                mimeType: att.mimeType,
                size: typeof att.size === "number" ? att.size : null,
                durationMs:
                  typeof att.durationMs === "number" ? att.durationMs : null,
                createdAt: attCreatedAt,
                deletedAt: attDeletedAt,
              },
            });
          } else {
            await tx.noteSource.update({
              where: { id: att.id },
              data: {
                type: normalizeSourceType(att.type),
                name: att.name,
                mimeType: att.mimeType,
                size: typeof att.size === "number" ? att.size : null,
                durationMs:
                  typeof att.durationMs === "number" ? att.durationMs : null,
                deletedAt: attDeletedAt,
              },
            });
            if (attDeletedAt && existingSource.uri) {
              obsoleteFilesToRemove.push(existingSource.uri);
            }
          }
        }

        if (existing) {
          for (const prevSource of existing.sources) {
            if (
              !prevSource.deletedAt &&
              (deletedAt || !activeIncomingIds.has(prevSource.id))
            ) {
              await tx.noteSource.update({
                where: { id: prevSource.id },
                data: { deletedAt: deletedAt ?? now },
              });
              if (prevSource.uri) obsoleteFilesToRemove.push(prevSource.uri);
            }
          }
        }
      }

      const [serverFolders, serverNotes, activeSources] = await Promise.all([
        tx.noteFolder.findMany({
          where: parsedLastSync
            ? { userId, updatedAt: { gt: parsedLastSync } }
            : { userId, deletedAt: null },
          orderBy: { updatedAt: "asc" },
        }),
        tx.notes.findMany({
          where: parsedLastSync
            ? { userId, updatedAt: { gt: parsedLastSync } }
            : { userId, deletedAt: null },
          include: {
            sources: {
              where: { deletedAt: null },
              orderBy: { createdAt: "asc" },
            },
          },
          orderBy: { updatedAt: "asc" },
        }),
        tx.noteSource.findMany({
          where: {
            deletedAt: null,
            note: { userId, deletedAt: null },
          },
          select: { id: true, uri: true },
        }),
      ]);

      return { serverFolders, serverNotes, activeSources };
    });

    const notesDir = path.resolve(config.getRoutes("NOTES_DIR"));

    if (obsoleteFilesToRemove.length > 0) {
      await Promise.allSettled(
        obsoleteFilesToRemove.map(async (relUri) => {
          const target = path.resolve(notesDir, relUri);
          if (!isInsideBaseDir(target, notesDir)) return;
          await new File(target).rm({ force: true });
        }),
      );
    }

    const missingAttachmentIds: string[] = [];
    for (const source of txResult.activeSources) {
      if (!source.uri) {
        missingAttachmentIds.push(source.id);
        continue;
      }
      const target = path.resolve(notesDir, source.uri);
      if (!isInsideBaseDir(target, notesDir)) {
        missingAttachmentIds.push(source.id);
        continue;
      }
      const stats = await new File(target).stats();
      if (!stats || !stats.isFile()) {
        missingAttachmentIds.push(source.id);
      }
    }

    const foldersPayload: NotesSyncFolderPayload[] = txResult.serverFolders.map(
      (folder) => ({
        id: folder.id,
        name: folder.name,
        createdAt: folder.createdAt.toISOString(),
        updatedAt: folder.updatedAt.toISOString(),
        deletedAt: folder.deletedAt ? folder.deletedAt.toISOString() : null,
      }),
    );

    const notesPayload: NotesSyncNotePayload[] = txResult.serverNotes.map(
      (note) => ({
        id: note.id,
        title: note.title,
        content: note.content,
        folderId: note.folderId,
        isPinned: note.isPinned,
        isHidden: note.isHidden,
        createdAt: note.createdAt.toISOString(),
        updatedAt: note.updatedAt.toISOString(),
        deletedAt: note.deletedAt ? note.deletedAt.toISOString() : null,
        attachments: note.sources.map(toSyncAttachmentMeta),
      }),
    );

    sendResponse(STATUS_RESPONSE.SUCCESS, {
      serverTime: now.toISOString(),
      folders: foldersPayload,
      notes: notesPayload,
      missingAttachmentIds,
    });
  },
);

export const handleUploadNoteAttachment = getHandlerPost(
  "/notes",
  "/attachments/upload",
  async (_, sendResponse, { req }) => {
    const userId = req.user.token.data.userId;
    const notesDir = path.resolve(config.getRoutes("NOTES_DIR"));

    let metadata: UploadAttachmentMetadata | null = null;
    let responseSent = false;
    let clientAborted = false;
    let fileTooLarge = false;
    let receivedFileCount = 0;
    let uploadError: unknown = null;

    const uploads: Promise<void>[] = [];
    const tempFiles = new Set<File>();
    const controller = new AbortController();

    const respond: typeof sendResponse = (...args): void => {
      if (responseSent || clientAborted) return;
      responseSent = true;
      sendResponse(...args);
    };

    const respondError = (status: STATUS_RESPONSE, error: string): void => {
      respond(status, {
        error,
        timestamp: Date.now(),
      });
    };

    const cleanupTempFiles = async (): Promise<void> => {
      if (tempFiles.size === 0) return;
      const files = [...tempFiles];
      tempFiles.clear();
      await Promise.allSettled(files.map((file) => file.rm({ force: true })));
    };

    const abortRequest = async (): Promise<void> => {
      if (clientAborted) return;
      clientAborted = true;
      try {
        controller.abort();
      } catch {
        // Ignore errors
      }
      await cleanupTempFiles();
    };

    req.once("aborted", () => {
      void abortRequest();
    });
    req.once("error", (error) => {
      logger.error("Attachment upload request error:", error);
      void abortRequest();
    });

    try {
      await new Directory(notesDir).mkdir({ recursive: true });

      const busboy = Busboy({
        headers: req.headers,
        limits: {
          fileSize: MAX_ATTACHMENT_SIZE,
          files: 1,
          fields: 10,
        },
      });

      busboy.on("field", (fieldName, value) => {
        if (fieldName !== "metadata") return;
        try {
          const parsed = JSON.parse(value) as UploadAttachmentMetadata;
          if (
            parsed &&
            typeof parsed === "object" &&
            UUID_REGEX.test(parsed.noteId) &&
            UUID_REGEX.test(parsed.attachmentId)
          ) {
            metadata = parsed;
          }
        } catch {
          metadata = null;
        }
      });

      busboy.on("file", (_, file) => {
        receivedFileCount++;
        file.on("limit", () => {
          fileTooLarge = true;
        });

        const tempFile = new File(
          path.join(notesDir, `.upload-${randomUUID()}.tmp`),
        );
        tempFiles.add(tempFile);

        try {
          const writeStream = tempFile.createStream.write();
          const uploadPromise = pipeline(file, writeStream, {
            signal: controller.signal,
          });
          uploads.push(uploadPromise);
          void uploadPromise.catch((error) => {
            uploadError ??= error;
          });
        } catch (error) {
          uploadError ??= error;
          file.resume();
        }
      });

      busboy.once("error", (error) => {
        uploadError ??= error;
        try {
          controller.abort();
        } catch {
          // Ignore errors
        }
      });

      busboy.once("finish", async () => {
        if (clientAborted || responseSent) return;

        try {
          const results = await Promise.allSettled(uploads);
          if (clientAborted || responseSent) return;

          const rejected = results.find((item) => item.status === "rejected");
          if (uploadError || rejected?.status === "rejected") {
            logger.error("Attachment stream upload error:", uploadError);
            await cleanupTempFiles();
            respondError(
              STATUS_RESPONSE.INTERNAL_SERVER_ERROR,
              "Error uploading attachment",
            );
            return;
          }

          if (fileTooLarge) {
            logger.warn("Attachment exceeded 100 MB limit");
            await cleanupTempFiles();
            respondError(
              STATUS_RESPONSE.BAD_REQUEST,
              "Attachment exceeds 100 MB",
            );
            return;
          }

          if (!metadata || receivedFileCount !== 1) {
            logger.warn(
              "Invalid attachment upload payload",
              Boolean(metadata),
              receivedFileCount,
            );
            await cleanupTempFiles();
            respondError(
              STATUS_RESPONSE.BAD_REQUEST,
              "Invalid attachment metadata or file count",
            );
            return;
          }

          const noteRecord = await prisma.notes.findFirst({
            where: { id: metadata.noteId, userId },
            select: { id: true },
          });

          if (!noteRecord) {
            logger.warn(
              "Target note not found for attachment upload",
              metadata.noteId,
            );
            await cleanupTempFiles();
            respondError(STATUS_RESPONSE.NOT_FOUND, "Target note not found");
            return;
          }

          const tempFile = [...tempFiles][0];
          if (!tempFile) {
            respondError(STATUS_RESPONSE.BAD_REQUEST, "Missing uploaded file");
            return;
          }

          const safeName = sanitizeFileName(metadata.name);
          const relativePath = path.posix.join(
            userId,
            metadata.noteId,
            `${metadata.attachmentId}-${safeName}`,
          );
          const finalPath = path.resolve(notesDir, relativePath);

          if (!isInsideBaseDir(finalPath, notesDir)) {
            await cleanupTempFiles();
            respondError(
              STATUS_RESPONSE.BAD_REQUEST,
              "Invalid attachment path",
            );
            return;
          }

          await new Directory(path.dirname(finalPath)).mkdir({
            recursive: true,
          });
          const moved = await tempFile.rename(finalPath);
          if (moved instanceof Error) {
            throw moved;
          }
          tempFiles.delete(tempFile);

          const savedStats = await moved.stats();
          const finalSize =
            typeof metadata.size === "number"
              ? metadata.size
              : (savedStats?.size ?? null);

          const meta = metadata;
          const upserted = await prisma.$transaction(async (tx) => {
            const source = await tx.noteSource.upsert({
              where: { id: meta.attachmentId },
              create: {
                id: meta.attachmentId,
                noteId: meta.noteId,
                uri: relativePath,
                type: normalizeSourceType(meta.type),
                name: meta.name,
                mimeType: meta.mimeType,
                size: finalSize,
                durationMs:
                  typeof meta.durationMs === "number" ? meta.durationMs : null,
              },
              update: {
                uri: relativePath,
                type: normalizeSourceType(meta.type),
                name: meta.name,
                mimeType: meta.mimeType,
                size: finalSize,
                durationMs:
                  typeof meta.durationMs === "number" ? meta.durationMs : null,
                deletedAt: null,
              },
            });

            await tx.notes.update({
              where: { id: meta.noteId },
              data: { updatedAt: new Date() },
            });

            return source;
          });

          respond(STATUS_RESPONSE.SUCCESS, {
            attachment: toSyncAttachmentMeta(upserted),
          });
        } catch (error) {
          logger.error("Error finalizing note attachment upload:", error);
          await cleanupTempFiles();
          respondError(
            STATUS_RESPONSE.INTERNAL_SERVER_ERROR,
            "Failed to save note attachment",
          );
        }
      });

      req.pipe(busboy);
    } catch (error) {
      logger.error("Error setting up note attachment upload:", error);
      await cleanupTempFiles();
      respondError(
        STATUS_RESPONSE.INTERNAL_SERVER_ERROR,
        "Failed to process upload",
      );
    }
  },
);
