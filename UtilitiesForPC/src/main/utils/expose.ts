import { Logger } from "./logger";
import { pdfIpcHandlers } from "../ipc/pdf";
import { fileIpcHandlers } from "../ipc/file";
import { IpcHandlerEntry } from "../ipc/types";
import { vaultIpcHandlers } from "../ipc/vault";
import { systemIpcHandlers } from "../ipc/system";
import { storageIpcHandlers } from "../ipc/storage";
import { networkIpcHandlers } from "../ipc/network";
import { whatsappIpcHandlers } from "../ipc/whatsapp";
import { clipboardIpcHandlers } from "../ipc/clipboard";
import { isAuthorizedIpcSender } from "./navigationGuards";
import { notificationIpcHandlers } from "../ipc/notification";
import { ipcMain, IpcMainEvent, IpcMainInvokeEvent } from "electron";

const logger = new Logger("IPC-Expose");

const allIpcHandlers = {
  ...pdfIpcHandlers,
  ...fileIpcHandlers,
  ...vaultIpcHandlers,
  ...systemIpcHandlers,
  ...storageIpcHandlers,
  ...networkIpcHandlers,
  ...whatsappIpcHandlers,
  ...clipboardIpcHandlers,
  ...notificationIpcHandlers,
};

Object.entries(allIpcHandlers).forEach(([channel, handler]) => {
  const entry = handler as unknown as IpcHandlerEntry;
  if (entry.type === "handle") {
    const fn = entry.func as unknown as (
      e: IpcMainInvokeEvent,
      ...a: unknown[]
    ) => Promise<unknown> | unknown;

    ipcMain.handle(channel, async (event: IpcMainInvokeEvent, ...args) => {
      if (!isAuthorizedIpcSender(event, channel)) {
        logger.warn(
          `Rejected unauthorized IPC handle "${channel}" from ${event.senderFrame?.url ?? "unknown"}`,
        );
        throw new Error("Unauthorized IPC sender");
      }
      return await fn(event, ...args);
    });
  } else if (entry.type === "on") {
    const fn = entry.func as unknown as (
      e: IpcMainEvent,
      ...a: unknown[]
    ) => void;

    ipcMain.on(channel, (event: IpcMainEvent, ...args) => {
      if (!isAuthorizedIpcSender(event, channel)) {
        logger.warn(
          `Rejected unauthorized IPC send "${channel}" from ${event.senderFrame?.url ?? "unknown"}`,
        );
        return;
      }
      fn(event, ...args);
    });
  }
});
