import { randomUUID } from "node:crypto";
import { ServerFetch } from "@common";
import { createTestUser, type TestUser } from "../../../utils/testHelpers";
import { describe, expect, it, beforeAll } from "@jest/globals";

let testUser: TestUser;

beforeAll(async () => {
  testUser = await createTestUser();
});

describe("GET /notes", () => {
  describe("/notes/attachments/:attachmentId", () => {
    it("should fail without authentication", async () => {
      const res = await ServerFetch.get(
        "/notes/attachments/:attachmentId",
        {
          params: { attachmentId: randomUUID() },
          query: { deviceId: "invalid-device" },
        },
        "invalid-token",
      );
      expect(res.ok).toBe(false);
    });

    it("should fail for an invalid attachment id format", async () => {
      const res = await ServerFetch.get(
        "/notes/attachments/:attachmentId",
        {
          params: { attachmentId: "not-a-uuid" },
          query: { deviceId: testUser.deviceId },
        },
        testUser.token,
      );
      expect(res.ok).toBe(false);
    });

    it("should return not found for a nonexistent attachment id", async () => {
      const res = await ServerFetch.get(
        "/notes/attachments/:attachmentId",
        {
          params: { attachmentId: randomUUID() },
          query: { deviceId: testUser.deviceId },
        },
        testUser.token,
      );
      expect(res.ok).toBe(false);
    });

    it("should download a synced and uploaded attachment", async () => {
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
                title: "Downloadable Attachment Note",
                content: "Content",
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
                    name: "download.txt",
                    mimeType: "text/plain",
                    size: 13,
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
          name: "download.txt",
          mimeType: "text/plain",
          size: 13,
          durationMs: null,
        }),
      );
      formData.append(
        "file",
        new Blob(["notes payload"], { type: "text/plain" }),
        "download.txt",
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

      const url = `${ServerFetch.API_URL}/notes/attachments/${attachmentId}?deviceId=${encodeURIComponent(testUser.deviceId)}`;
      const downloadRes = await fetch(url, {
        headers: {
          Authorization: `Bearer ${testUser.token}`,
        },
      });

      expect(downloadRes.ok).toBe(true);
      const downloadedText = await downloadRes.text();
      expect(downloadedText).toBe("notes payload");
    });
  });
});
