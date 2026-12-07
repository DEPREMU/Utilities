import { Logger } from "@/utils/TOP_LEVEL";
import { ServerError, ServerFetch } from "@common";

const logger = new Logger("FunctionsTranslator");

export const translate = async (
  text: string,
  targetLanguage: string,
): Promise<string> => {
  if (!text || !targetLanguage) return `Error: ${text}`;

  try {
    const [{ sessionManager }, { storageManagement }] = await Promise.all([
      import("@/utils/services/session"),
      import("@/utils/services/storage"),
    ]);

    const { sessionToken } = sessionManager.getSessionData();
    if (!sessionToken) return "Error: Session not found";

    const res = await ServerFetch.post(
      "/languages/translate",
      {
        body: { text, targetLanguage },
        query: { deviceId: storageManagement.get("DEVICE_ID") },
      },
      sessionToken,
    );

    if ("error" in res.data) {
      const errMsg = ServerError.getMessage(res.data);

      logger.error(`Error while translating: ${errMsg}`);
      return `Error: ${errMsg}`;
    }

    return res.data?.translatedText || "No translation available";
  } catch (error) {
    return `Error: ${error}`;
  }
};
