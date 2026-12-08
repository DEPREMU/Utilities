import path from "path";
import { fileURLToPath } from "url";
import {
  app,
  BrowserWindow,
  IpcMainEvent,
  IpcMainInvokeEvent,
  shell,
} from "electron";
import { Paths } from "./vars/paths";
import dataApp from "./vars/variables";
import { Logger } from "./logger";

type WindowRole = "main" | "clipboard";

const logger = new Logger("NavigationGuards");

const DEV_ORIGINS: Record<WindowRole, string> = {
  main: "http://localhost:8081",
  clipboard: "http://localhost:5173",
};

const isPathInsideDir = (targetPath: string, baseDir: string): boolean => {
  const resolvedTarget = path.resolve(targetPath);
  const resolvedBase = path.resolve(baseDir);

  const normalizedTarget =
    process.platform === "win32"
      ? resolvedTarget.toLowerCase()
      : resolvedTarget;
  const normalizedBase =
    process.platform === "win32" ? resolvedBase.toLowerCase() : resolvedBase;

  const rel = path.relative(normalizedBase, normalizedTarget);
  return (
    rel !== ".." && !rel.startsWith(`..${path.sep}`) && !path.isAbsolute(rel)
  );
};

const isTrustedWindowUrl = (rawUrl: string, role: WindowRole): boolean => {
  if (!rawUrl) return false;

  try {
    const parsed = new URL(rawUrl);

    if (!app.isPackaged) return parsed.origin === DEV_ORIGINS[role];

    if (role === "main" && parsed.protocol === "app:") {
      return parsed.hostname === "utilities";
    }

    if (parsed.protocol !== "file:") return false;

    const filePath = fileURLToPath(parsed.href);
    const allowedDir =
      role === "main" ? Paths.DIST : Paths.getPath("ASSETS", "clipboard");

    return isPathInsideDir(filePath, allowedDir);
  } catch {
    return false;
  }
};

const isExternalHttpUrl = (rawUrl: string): boolean => {
  try {
    const parsed = new URL(rawUrl);
    return parsed.protocol === "http:" || parsed.protocol === "https:";
  } catch {
    return false;
  }
};

export const attachWindowNavigationGuards = (
  win: BrowserWindow,
  role: WindowRole,
): void => {
  win.webContents.on("will-navigate", (event, url) => {
    if (isTrustedWindowUrl(url, role)) return;

    event.preventDefault();
    logger.warn(`Blocked untrusted navigation in ${role} window: ${url}`);
    if (isExternalHttpUrl(url)) shell.openExternal(url);
  });

  win.webContents.setWindowOpenHandler(({ url }) => {
    if (isExternalHttpUrl(url)) {
      void shell.openExternal(url);
    } else {
      logger.warn(`Blocked popup window in ${role} window: ${url}`);
    }
    return { action: "deny" };
  });
};

export const isAuthorizedIpcSender = (
  event: IpcMainEvent | IpcMainInvokeEvent,
  channel: string,
): boolean => {
  const senderUrl = event.senderFrame?.url;
  if (!senderUrl) return false;

  const senderWindow = BrowserWindow.fromWebContents(event.sender);
  if (!senderWindow || senderWindow.isDestroyed()) return false;

  const mainWindow = dataApp.getValue("mainWindow");
  if (mainWindow && senderWindow.id === mainWindow.id) {
    return isTrustedWindowUrl(senderUrl, "main");
  }

  const clipboardWindow = dataApp.getValue("clipboardWindow");
  if (clipboardWindow && senderWindow.id === clipboardWindow.id) {
    return (
      channel.startsWith("clipboard.") &&
      isTrustedWindowUrl(senderUrl, "clipboard")
    );
  }

  return false;
};
