import { getRouterPost } from "@common";
import { authMiddleware } from "@/routes/auth/middlewares";
import { handleAddClipboardItem } from "./handlers";

export const routerClipboardPost = getRouterPost("/clipboard", {
  "/add": {
    handler: handleAddClipboardItem,
    middlewares: [authMiddleware],
  },
});
