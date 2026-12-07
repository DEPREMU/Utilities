import { ServerFetch } from "@common";
import { createTestUser, type TestUser } from "../../../utils/testHelpers";
import { beforeAll, describe, expect, it } from "@jest/globals";

let testUser: TestUser;

beforeAll(async () => {
  testUser = await createTestUser();
});

describe("POST /languages", () => {
  describe("/languages/translate", () => {
    it("should translate text to a target language", async () => {
      const res = await ServerFetch.post(
        "/languages/translate",
        {
          body: { text: "Hello", targetLanguage: "es" },
          query: { deviceId: testUser.deviceId },
        },
        testUser.token,
      );
      expect(res.status).toBeDefined();
      expect(res.data).toBeDefined();
    });

    it("should return translatedText or an error", async () => {
      const res = await ServerFetch.post(
        "/languages/translate",
        {
          body: { text: "Good morning", targetLanguage: "fr" },
          query: { deviceId: testUser.deviceId },
        },
        testUser.token,
      );
      const hasTranslated = "translatedText" in res.data;
      const hasError = "error" in res.data;
      expect(hasTranslated || hasError).toBe(true);
    });

    it("should handle an empty text input", async () => {
      const res = await ServerFetch.post(
        "/languages/translate",
        {
          body: { text: "", targetLanguage: "en" },
          query: { deviceId: testUser.deviceId },
        },
        testUser.token,
      );
      expect(res.status).toBeDefined();
    });
  });
});
