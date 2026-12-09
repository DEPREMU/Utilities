import { getRouterPerRoute } from "@common";
import { routerNotesGet } from "./get";
import { routerNotesPost } from "./post";

export const ROUTER_NOTES = getRouterPerRoute("/notes", {
  GET: routerNotesGet,
  POST: routerNotesPost,
});
