import { getRouterPost } from "@common";
import { authSessionMiddleware } from "@/routes/auth/middlewares";
import { handleExecuteQuery } from "./handlers";

export const routerDevPost = getRouterPost("/dev", {
  "/executeQuery": {
    handler: handleExecuteQuery,
    middlewares: [authSessionMiddleware],
  },
});
