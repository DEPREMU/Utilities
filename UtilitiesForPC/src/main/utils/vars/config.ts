import path from "path";
import { Paths } from "./paths";
import { REPLACERS } from "@common";
import { pathToFileURL } from "url";
import { app, net, protocol, session } from "electron";

const DIST_ORIGIN_HOST = "utilities";

protocol.registerSchemesAsPrivileged([
  {
    scheme: "app",
    privileges: {
      secure: true,
      standard: true,
      corsEnabled: true,
      supportFetchAPI: true,
    },
  },
]);

const isInsideDist = (targetPath: string, baseDir: string): boolean => {
  const resolvedTarget = path.resolve(targetPath);
  const resolvedBase = path.resolve(baseDir);

  const normalizedTarget = REPLACERS.isWindows
    ? resolvedTarget.toLowerCase()
    : resolvedTarget;
  const normalizedBase = REPLACERS.isWindows
    ? resolvedBase.toLowerCase()
    : resolvedBase;

  const rel = path.relative(normalizedBase, normalizedTarget);
  return (
    rel !== ".." && !rel.startsWith(`..${path.sep}`) && !path.isAbsolute(rel)
  );
};

app.once("ready", () => {
  protocol.handle("app", async (request) => {
    const parsedUrl = new URL(request.url);
    if (parsedUrl.hostname !== DIST_ORIGIN_HOST)
      return new Response("Forbidden", { status: 403 });

    const relativePath =
      decodeURIComponent(parsedUrl.pathname).replace(/^\/+/, "") ||
      "index.html";
    const resolvedPath = path.resolve(Paths.DIST, relativePath);

    if (!isInsideDist(resolvedPath, Paths.DIST))
      return new Response("Forbidden", { status: 403 });

    const fileResponse = await net.fetch(pathToFileURL(resolvedPath).href);
    const headers = new Headers(fileResponse.headers);
    headers.set("Cross-Origin-Opener-Policy", "same-origin");
    headers.set("Cross-Origin-Embedder-Policy", "credentialless");

    return new Response(fileResponse.body, {
      status: fileResponse.status,
      statusText: fileResponse.statusText,
      headers,
    });
  });

  session.defaultSession.webRequest.onHeadersReceived((details, callback) => {
    const filteredHeaders: Record<string, string[]> = {};
    for (const [key, value] of Object.entries(details.responseHeaders ?? {})) {
      const lowerKey = key.toLowerCase();
      if (
        lowerKey === "cross-origin-opener-policy" ||
        lowerKey === "cross-origin-embedder-policy"
      ) {
        continue;
      }
      filteredHeaders[key] = value;
    }

    callback({
      responseHeaders: {
        ...filteredHeaders,
        "Cross-Origin-Opener-Policy": ["same-origin"],
        "Cross-Origin-Embedder-Policy": ["credentialless"],
      },
    });
  });
});
