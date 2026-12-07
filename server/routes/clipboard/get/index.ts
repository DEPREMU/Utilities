import { getRouterGet } from "@common";
import { authMiddleware } from "@/routes/auth/middlewares";
import { handleGetClipboard } from "./handlers";

export const routerClipboardGet = getRouterGet("/clipboard", {
  "/:deviceId{/:lastId}": {
    handler: handleGetClipboard,
    middlewares: [authMiddleware],
  },
});
