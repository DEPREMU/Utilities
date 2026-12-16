import fs from "fs";
import path from "path";
import { Paths } from "./paths";
import { Readable } from "stream";
import { pathToFileURL } from "url";
import { app, net, protocol, session } from "electron";
import { File, getMimeTypeFromExtension, REPLACERS } from "@common";

const DIST_ORIGIN_HOST = "utilities";

const OPTIONS = {
  secure: true,
  standard: true,
  corsEnabled: true,
  supportFetchAPI: true,
} as const;

protocol.registerSchemesAsPrivileged([
  { scheme: "app", privileges: OPTIONS },
  { scheme: "app-media", privileges: { ...OPTIONS, stream: true } },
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

  protocol.handle("app-media", async (request) => {
    try {
      const url = new URL(request.url);

      if (url.hostname !== "utilities")
        return new Response("Forbidden", { status: 403 });

      const filename = decodeURIComponent(url.pathname.replace(/^\/+/, ""));

      if (!filename || !filename.replace(/\\/g, "/").includes("decrypted/"))
        return new Response("Invalid path", { status: 400 });

      const filePath = path.join(Paths.TEMP, filename);
      const stats = await new File(filePath).stats();

      if (!stats?.isFile()) return new Response("Not found", { status: 404 });

      const totalSize = stats.size;
      const ext = path.extname(filename).replace(/^\./, "");
      const contentType =
        getMimeTypeFromExtension(ext) || "application/octet-stream";

      const rangeHeader = request.headers.get("range");
      if (rangeHeader && totalSize > 0) {
        const match = /^bytes=(\d*)-(\d*)$/i.exec(rangeHeader.trim());
        if (!match)
          return new Response("Range Not Satisfiable", {
            status: 416,
            headers: { "Content-Range": `bytes */${totalSize}` },
          });

        const [, startStr, endStr] = match;
        let start: number;
        let end: number;

        if (startStr === "" && endStr !== "") {
          const suffixLength = Number(endStr);
          start = Math.max(0, totalSize - suffixLength);
          end = totalSize - 1;
        } else {
          start = startStr ? Number(startStr) : 0;
          end = endStr
            ? Math.min(Number(endStr), totalSize - 1)
            : totalSize - 1;
        }

        if (
          Number.isNaN(start) ||
          Number.isNaN(end) ||
          start < 0 ||
          start >= totalSize ||
          end < start
        ) {
          return new Response("Range Not Satisfiable", {
            status: 416,
            headers: { "Content-Range": `bytes */${totalSize}` },
          });
        }

        const nodeStream = fs.createReadStream(filePath, { start, end });
        const webStream = Readable.toWeb(nodeStream) as ReadableStream;

        return new Response(webStream, {
          status: 206,
          headers: {
            "Content-Type": contentType,
            "Content-Range": `bytes ${start}-${end}/${totalSize}`,
            "Accept-Ranges": "bytes",
            "Content-Length": String(end - start + 1),
          },
        });
      }

      const nodeStream = fs.createReadStream(filePath);
      const webStream = Readable.toWeb(nodeStream) as ReadableStream;

      return new Response(webStream, {
        status: 200,
        headers: {
          "Content-Type": contentType,
          "Accept-Ranges": "bytes",
          "Content-Length": String(totalSize),
        },
      });
    } catch {
      return new Response("Internal server error", {
        status: 500,
      });
    }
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
