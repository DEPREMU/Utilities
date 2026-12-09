import {
  authMiddleware,
  authSessionMiddleware,
} from "@/routes/auth/middlewares";
import { getRouterPost } from "@common";
import { handleSyncNotes, handleUploadNoteAttachment } from "./handlers";

export const routerNotesPost = getRouterPost("/notes", {
  "/sync": {
    handler: handleSyncNotes,
    middlewares: [authMiddleware],
  },
  "/attachments/upload": {
    handler: handleUploadNoteAttachment,
    middlewares: [authSessionMiddleware],
  },
});
