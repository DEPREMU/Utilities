import { getRouterGet } from "@common";
import { authMiddleware } from "@/routes/auth/middlewares";
import { handleDownloadNoteAttachment } from "./handlers";

export const routerNotesGet = getRouterGet("/notes", {
  "/attachments/:attachmentId": {
    handler: handleDownloadNoteAttachment,
    middlewares: [authMiddleware],
  },
});
