import dataApp from "./vars/variables";
import { Logger } from "./logger";
import { exec, execFile } from "node:child_process";
import { app, powerMonitor } from "electron";
import { gracefullyShutdown } from "./server";
import { ExecuteOnce, Timers } from "@common";

const logger = new Logger("Main");

powerMonitor.on("resume", () => {
  dataApp.setValue("wasSleeping", true);
});

powerMonitor.on("unlock-screen", () => {
  if (!dataApp.getValue("wasSleeping")) return;

  logger.warn("Restarting whole Electron app due to screen unlock...");
  app.relaunch();
  void gracefullyShutdown.shutdown();
});

ExecuteOnce.execute("Elevate permissions", undefined, (): void => {
  if (dataApp.getValue("isWindows")) return;

  const getSafeElevationArgs = (): string[] => {
    const SAFE_ELEVATION_FLAG_REGEX = /^--[a-zA-Z0-9_-]+(=[a-zA-Z0-9._:/-]+)?$/;
    const BLOCKED_ELEVATION_FLAG_PREFIXES = [
      "--inspect",
      "--remote-debugging",
      "--js-flags",
      "--gpu-launcher",
      "--utility-cmd-prefix",
      "--renderer-cmd-prefix",
      "--ppapi-flash-path",
    ];

    return process.argv.slice(1).filter((arg) => {
      if (!SAFE_ELEVATION_FLAG_REGEX.test(arg)) return false;
      return !BLOCKED_ELEVATION_FLAG_PREFIXES.some((blocked) =>
        arg.startsWith(blocked),
      );
    });
  };

  exec("sudo -n true", (error) => {
    if (!error) {
      dataApp.setValue("hasSudo", true);
      return;
    }

    logger.warn(
      "User does not have sudo privileges or sudo session has expired.",
    );

    const safeArgs = getSafeElevationArgs();
    const pkexecArgs = ["/opt/UtilitiesForPC/utilities-for-pc", ...safeArgs];

    logger.log(`Elevating privileges... pkexec ${pkexecArgs.join(" ")}`);

    execFile("pkexec", pkexecArgs, (e) => {
      Timers.setTimeout(() => {
        void gracefullyShutdown.shutdown();
      }, 1000);

      if (!e) {
        dataApp.setValue("hasSudo", true);

        return;
      }
      logger.error(
        "Failed to elevate privileges (or user cancelled):",
        e.message,
      );
    });
  });
  logger.log("Privilegios de administrador verificados.");
});

export * from "./vars";
export * from "./expose";
export * from "./logger";
export * from "./server";
export * from "./storage";
export * from "./nativeData";
export * from "./translations";
export * from "./notifications";

export default dataApp;
