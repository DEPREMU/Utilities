import {
  handleGetStreamers,
  handleGetStreamerById,
  handleGetStreamersPage,
  handleGetStreamersByUserId,
} from "./handlers";
import { getRouterGet } from "@common";
import { authMiddleware } from "@/routes/auth/middlewares";

export const routerStreamersGet = getRouterGet("/streamers", {
  "/": { handler: handleGetStreamers, middlewares: [authMiddleware] },
  "/page{/:lastId}": {
    handler: handleGetStreamersPage,
    middlewares: [authMiddleware],
  },
  "/streamer/:streamerId": {
    handler: handleGetStreamerById,
    middlewares: [authMiddleware],
  },
  "/:userId{/:streamerId}": {
    handler: handleGetStreamersByUserId,
    middlewares: [authMiddleware],
  },
});
