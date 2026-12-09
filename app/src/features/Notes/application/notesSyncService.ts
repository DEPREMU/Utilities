import {
  NotesRepository,
  NotesSyncTransferAdapter,
} from "@screens/Notes/domain/contracts";
import { ServerFetch } from "@common";
import { NotesLastSyncRecord } from "@types";

type NotesSyncResult =
  | { status: "unauthenticated" }
  | { status: "error"; error: string }
  | { status: "synced"; syncedAt: string };

export interface NotesSyncSessionContext {
  userId: string | null;
  deviceId: string;
  isLoggedIn: boolean;
  sessionToken: string | null;
}

export interface NotesSyncService {
  syncNow(): Promise<NotesSyncResult>;
  getLastSyncedAt(): string | null;
  clearLastSyncRecord(): void;
}

export const createNotesSyncService = (params: {
  repository: NotesRepository;
  transferAdapter: NotesSyncTransferAdapter;
  getSessionContext: () => NotesSyncSessionContext;
  getLastSyncRecord: () => NotesLastSyncRecord | null;
  saveLastSyncRecord: (record: NotesLastSyncRecord) => void;
  clearLastSyncRecord: () => void;
}): NotesSyncService => {
  const {
    repository,
    transferAdapter,
    getSessionContext,
    getLastSyncRecord,
    saveLastSyncRecord,
    clearLastSyncRecord,
  } = params;

  let inflightSync: Promise<NotesSyncResult> | null = null;

  const executeSync = async (): Promise<NotesSyncResult> => {
    const { isLoggedIn, sessionToken, userId, deviceId } = getSessionContext();
    if (!isLoggedIn || !sessionToken || !userId || !deviceId) {
      return { status: "unauthenticated" };
    }

    const previousRecord = getLastSyncRecord();
    const lastSyncedAt =
      previousRecord && previousRecord.userId === userId
        ? previousRecord.timestamp
        : null;

    const pending = await repository.getPendingSyncPayload();

    const response = await ServerFetch.post(
      "/notes/sync",
      {
        body: {
          deviceId,
          lastSyncedAt,
          notes: pending.notes,
          folders: pending.folders,
        },
      },
      sessionToken,
    );

    if (!response.ok || "error" in response.data) {
      const message =
        "error" in response.data && typeof response.data.error === "string"
          ? response.data.error
          : `Sync failed (${response.status})`;
      return { status: "error", error: message };
    }

    if (response.data.missingAttachmentIds.length > 0) {
      const uploadResults = await Promise.all(
        response.data.missingAttachmentIds.map(async (attachmentId) => {
          const localAttachment =
            await repository.getAttachmentForSyncUpload(attachmentId);
          if (!localAttachment) {
            return { ok: true as const };
          }
          try {
            return await transferAdapter.uploadAttachment({
              token: sessionToken,
              attachment: localAttachment,
            });
          } catch (error) {
            return {
              ok: false as const,
              error:
                error instanceof Error
                  ? error.message
                  : "Attachment upload failed",
            };
          }
        }),
      );

      const failedUpload = uploadResults.find((item) => !item.ok);
      if (failedUpload && !failedUpload.ok) {
        return {
          status: "error",
          error: failedUpload.error || "Failed to upload note attachments",
        };
      }
    }

    await repository.markSyncCompleted(
      pending.folders.map((folder) => ({
        id: folder.id,
        updatedAt: folder.updatedAt,
      })),
      pending.notes.map((note) => ({
        id: note.id,
        updatedAt: note.updatedAt,
      })),
    );

    await repository.applyServerSyncData({
      folders: response.data.folders,
      notes: response.data.notes,
      downloadAttachment: (attachment) =>
        transferAdapter.downloadAttachment({
          token: sessionToken,
          deviceId,
          attachment,
        }),
    });

    saveLastSyncRecord({
      userId,
      timestamp: response.data.serverTime,
    });

    return {
      status: "synced",
      syncedAt: response.data.serverTime,
    };
  };

  return {
    syncNow: () => {
      if (inflightSync) return inflightSync;
      inflightSync = executeSync()
        .catch((error: unknown) => ({
          status: "error" as const,
          error: error instanceof Error ? error.message : "Sync failed",
        }))
        .finally(() => {
          inflightSync = null;
        });
      return inflightSync;
    },

    getLastSyncedAt: () => {
      const { userId } = getSessionContext();
      const record = getLastSyncRecord();
      if (!userId || !record || record.userId !== userId) return null;
      return record.timestamp;
    },

    clearLastSyncRecord,
  };
};
