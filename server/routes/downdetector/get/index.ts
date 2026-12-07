import { getRouterGet } from "@common";
import { authMiddleware } from "@/routes/auth/middlewares";
import { handleGetDownDetector } from "./handlers";

export const routerDownDetectorGet = getRouterGet("/down-detector", {
  "/:deviceId{/:lastId}": {
    handler: handleGetDownDetector,
    middlewares: [authMiddleware],
  },
});
