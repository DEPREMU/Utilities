import { randomUUID } from "node:crypto";
import { ServerError, ServerFetch } from "@common";
import { createTestUser, type TestUser } from "../../../utils/testHelpers";
import { describe, expect, it, beforeAll } from "@jest/globals";

let testUser: TestUser;

beforeAll(async () => {
  testUser = await createTestUser();
});

describe("POST /notes", () => {
  describe("/notes/sync", () => {
    it("should fail without authentication", async () => {
      const res = await ServerFetch.post(
        "/notes/sync",
        {
          body: {
            deviceId: "invalid-device",
            lastSyncedAt: null,
            folders: [],
            notes: [],
          },
        },
        "invalid-token",
      );
      expect(res.ok).toBe(false);
    });

    it("should sync folders, notes, and report missing attachments", async () => {
      const folderId = randomUUID();
      const noteId = randomUUID();
      const attachmentId = randomUUID();
      const now = new Date().toISOString();

      const syncRes = await ServerFetch.post(
        "/notes/sync",
        {
          body: {
            deviceId: testUser.deviceId,
            lastSyncedAt: null,
            folders: [
              {
                id: folderId,
                name: "Work",
                createdAt: now,
                updatedAt: now,
                deletedAt: null,
              },
            ],
            notes: [
              {
                id: noteId,
                title: "Synced Note",
                content: "Hello",
                folderId,
                isPinned: false,
                isHidden: false,
                createdAt: now,
                updatedAt: now,
                deletedAt: null,
                attachments: [
                  {
                    id: attachmentId,
                    noteId,
                    type: "image",
                    name: "photo.png",
                    mimeType: "image/png",
                    size: 12,
                    durationMs: null,
                    createdAt: now,
                    deletedAt: null,
                  },
                ],
              },
            ],
          },
        },
        testUser.token,
      );

      expect(syncRes.ok).toBe(true);
      if ("error" in syncRes.data) {
        throw new Error(ServerError.getMessage(syncRes.data));
      }

      expect(typeof syncRes.data.serverTime).toBe("string");
      expect(
        syncRes.data.folders.some((folder) => folder.id === folderId),
      ).toBe(true);
      expect(syncRes.data.notes.some((note) => note.id === noteId)).toBe(true);
      expect(syncRes.data.missingAttachmentIds).toContain(attachmentId);
    });
  });

  describe("/notes/attachments/upload", () => {
    it("should fail without authentication", async () => {
      const formData = new FormData();
      formData.append(
        "metadata",
        JSON.stringify({
          noteId: randomUUID(),
          attachmentId: randomUUID(),
          type: "document",
          name: "sample.txt",
          mimeType: "text/plain",
          size: 5,
          durationMs: null,
        }),
      );
      formData.append(
        "file",
        new Blob(["hello"], { type: "text/plain" }),
        "sample.txt",
      );

      const response = await fetch(
        `${ServerFetch.API_URL}/notes/attachments/upload`,
        {
          method: "POST",
          headers: {
            Authorization: "Bearer invalid-token",
          },
          body: formData,
        },
      );

      expect(response.ok).toBe(false);
    });

    it("should upload attachment binary for a synced note", async () => {
      const noteId = randomUUID();
      const attachmentId = randomUUID();
      const now = new Date().toISOString();

      const syncRes = await ServerFetch.post(
        "/notes/sync",
        {
          body: {
            deviceId: testUser.deviceId,
            lastSyncedAt: null,
            folders: [],
            notes: [
              {
                id: noteId,
                title: "Note With File",
                content: "Body",
                folderId: null,
                isPinned: false,
                isHidden: false,
                createdAt: now,
                updatedAt: now,
                deletedAt: null,
                attachments: [
                  {
                    id: attachmentId,
                    noteId,
                    type: "document",
                    name: "sample.txt",
                    mimeType: "text/plain",
                    size: 11,
                    durationMs: null,
                    createdAt: now,
                    deletedAt: null,
                  },
                ],
              },
            ],
          },
        },
        testUser.token,
      );

      expect(syncRes.ok).toBe(true);

      const formData = new FormData();
      formData.append(
        "metadata",
        JSON.stringify({
          noteId,
          attachmentId,
          type: "document",
          name: "sample.txt",
          mimeType: "text/plain",
          size: 11,
          durationMs: null,
        }),
      );
      formData.append(
        "file",
        new Blob(["hello world"], { type: "text/plain" }),
        "sample.txt",
      );

      const uploadRes = await fetch(
        `${ServerFetch.API_URL}/notes/attachments/upload`,
        {
          method: "POST",
          headers: {
            Authorization: `Bearer ${testUser.token}`,
          },
          body: formData,
        },
      );

      expect(uploadRes.ok).toBe(true);
      const uploadedJson = (await uploadRes.json()) as {
        attachment?: { id: string; noteId: string };
      };
      expect(uploadedJson.attachment?.id).toBe(attachmentId);
      expect(uploadedJson.attachment?.noteId).toBe(noteId);

      const followUpSync = await ServerFetch.post(
        "/notes/sync",
        {
          body: {
            deviceId: testUser.deviceId,
            lastSyncedAt: null,
            folders: [],
            notes: [],
          },
        },
        testUser.token,
      );

      expect(followUpSync.ok).toBe(true);
      if ("error" in followUpSync.data) {
        throw new Error(ServerError.getMessage(followUpSync.data));
      }
      expect(followUpSync.data.missingAttachmentIds).not.toContain(
        attachmentId,
      );
    });
  });
});
