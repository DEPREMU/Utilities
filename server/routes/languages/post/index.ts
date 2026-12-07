import { getRouterPost } from "@common";
import { handleTranslate } from "./handlers";
import { authSessionMiddleware } from "@/routes/auth/middlewares";

export const routerLanguagesPost = getRouterPost("/languages", {
  "/translate": {
    handler: handleTranslate,
    middlewares: [authSessionMiddleware],
  },
});
