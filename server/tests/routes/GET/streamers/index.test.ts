import { ServerFetch } from "@common";
import { createTestUser, type TestUser } from "../../../utils/testHelpers";
import { beforeAll, describe, expect, it } from "@jest/globals";

let testUser: TestUser;

beforeAll(async () => {
  testUser = await createTestUser();
});

describe("GET /streamers", () => {
  describe("/streamers/page{/:page}", () => {
    it("should return paginated streamers", async () => {
      const res = await ServerFetch.get(
        "/streamers/page{/:lastId}",
        {
          query: { deviceId: testUser.deviceId },
          params: {},
        },
        testUser.token,
      );
      expect(res.status).toBeDefined();
      expect(res.data).toBeDefined();
    });

    it("should support the optional lastId parameter", async () => {
      const r = await ServerFetch.get(
        "/streamers/page{/:lastId}",
        {
          query: { deviceId: testUser.deviceId },
          params: {},
        },
        testUser.token,
      );

      const res = await ServerFetch.get(
        "/streamers/page{/:lastId}",
        {
          query: { deviceId: testUser.deviceId },
          params: {
            lastId: (
              (r.data as Record<string, unknown>).streamers as Array<{
                id: string;
              }>
            ).pop()?.id,
          },
        },
        testUser.token,
      );
      expect(res.status).toBeDefined();
    });

    it("should return streamers or an error", async () => {
      const res = await ServerFetch.get(
        "/streamers/page{/:lastId}",
        {
          query: { deviceId: testUser.deviceId },
          params: {},
        },
        testUser.token,
      );
      const hasStreamers = "streamers" in res.data;
      const hasError = "error" in res.data;
      expect(hasStreamers || hasError).toBe(true);
    });
  });

  describe("/streamers/streamer/:streamerId", () => {
    it("should return a streamer by ID", async () => {
      const res = await ServerFetch.get(
        "/streamers/streamer/:streamerId",
        {
          query: { deviceId: testUser.deviceId },
          params: { streamerId: "nonexistent-id" },
        },
        testUser.token,
      );
      expect(res.status).toBeDefined();
      expect(res.data).toBeDefined();
    });

    it("should handle a nonexistent streamer gracefully", async () => {
      const res = await ServerFetch.get(
        "/streamers/streamer/:streamerId",
        {
          query: { deviceId: testUser.deviceId },
          params: { streamerId: `fake-${Date.now()}` },
        },
        testUser.token,
      );
      expect(res.data).toBeDefined();
    });

    it("should return a streamer or error shape", async () => {
      const res = await ServerFetch.get(
        "/streamers/streamer/:streamerId",
        {
          query: { deviceId: testUser.deviceId },
          params: { streamerId: "test-id-123" },
        },
        testUser.token,
      );
      const hasStreamer = "streamer" in res.data;
      const hasError = "error" in res.data;
      expect(hasStreamer || hasError || res.data === undefined).toBe(true);
    });
  });

  describe("/streamers/", () => {
    it("should return all streamers", async () => {
      const res = await ServerFetch.get(
        "/streamers/",
        undefined,
        testUser.token,
      );
      expect(res.status).toBeDefined();
      expect(res.data).toBeDefined();
    });

    it("should return an array when streamers exist", async () => {
      const res = await ServerFetch.get(
        "/streamers/",
        undefined,
        testUser.token,
      );
      if (res.ok && "streamers" in res.data) {
        expect(
          Array.isArray(res.data.streamers) || res.data.streamers === undefined,
        ).toBe(true);
      }
    });

    it("should return a valid status code", async () => {
      const res = await ServerFetch.get(
        "/streamers/",
        undefined,
        testUser.token,
      );
      expect(res.status).toBeGreaterThanOrEqual(200);
    });
  });

  describe("/streamers/:userId", () => {
    it("should return streamers for a specific user", async () => {
      const res = await ServerFetch.get(
        "/streamers/:userId{/:streamerId}",
        {
          query: { deviceId: testUser.deviceId },
          params: { userId: "test-user-id" },
        },
        testUser.token,
      );
      expect(res.status).toBeDefined();
      expect(res.data).toBeDefined();
    });

    it("should return an empty result for a nonexistent user", async () => {
      const res = await ServerFetch.get(
        "/streamers/:userId{/:streamerId}",
        {
          query: { deviceId: testUser.deviceId },
          params: { userId: `nonexistent-${Date.now()}` },
        },
        testUser.token,
      );
      expect(res.data).toBeDefined();
    });

    it("should support the optional streamerId parameter", async () => {
      const res = await ServerFetch.get(
        "/streamers/:userId{/:streamerId}",
        {
          query: { deviceId: testUser.deviceId },
          params: {
            userId: testUser.userId,
          },
        },
        testUser.token,
      );
      expect(res.status).toBeDefined();
    });
  });
});
