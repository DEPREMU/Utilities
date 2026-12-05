import axios from "axios";
import chalk from "chalk";
import { Script } from "../common";
import { Helper } from "@commonSrc/both";
import { Logger } from "@commonSrc/serverOrElectron/logger";
import * as readline from "readline";
import { args, TYPE_ARGS } from "../arguments";
import { spawn, ChildProcess, SpawnOptions, execSync } from "child_process";

const logger = new Logger("start-electron");

const values = {
  PLATFORM: "web",
  TYPE_BUILD: "test",
  PLATFORM_PC: process.platform === "win32" ? "windows" : "linux",
  BUILD_PROFILE: "development",
} as const satisfies Partial<TYPE_ARGS>;

for (const [key, value] of Helper.Object.entries(values)) {
  process.env[key] = value;
  args.editArg(key, value as never);
}

interface ProcessState {
  expo: ChildProcess | null;
  electron: ChildProcess | null;
  frontend: ChildProcess | null;
  isRestarting: boolean;
}

const state: ProcessState = {
  expo: null,
  electron: null,
  frontend: null,
  isRestarting: false,
};

const script = new Script();

const spawnCommand = (
  command: string,
  argsList: string[],
  options: SpawnOptions,
): ChildProcess => {
  return spawn(command, argsList, {
    ...options,
    shell: script.PLATFORM.isWindows,
    stdio: options.stdio ?? ["ignore", "inherit", "inherit"],
  });
};

const killElectron = async (): Promise<void> => {
  try {
    if (!state.electron) return;

    const res = await axios.get("http://localhost:9090/close-app", {
      timeout: 5000,
    });
    if (!res.data?.success)
      logger.error(chalk.red("Failed to close Electron app"));

    state.electron = null;
  } catch {
    // Ignore errors
  }
};

const killProcess = (
  process: ChildProcess | null,
  name: string,
): Promise<void> => {
  return new Promise((resolve) => {
    if (!process || process.killed || !!process.exitCode) {
      resolve();
      return;
    }

    logger.log(chalk.red(`[Manager] Force killing ${name}...`));

    if (script.PLATFORM.isWindows && process.pid) {
      const killer = spawn("taskkill", ["/PID", `${process.pid}`, "/T", "/F"], {
        stdio: "ignore",
      });
      killer.once("close", () => resolve());
      return;
    }

    process.once("close", () => resolve());
    process.kill("SIGKILL");
  });
};

const startElectron = async (): Promise<ChildProcess> => {
  await killElectron();

  logger.log(chalk.green("[Electron] Starting electron-vite dev server..."));

  const electronEnv = { ...process.env };

  execSync("yarn electron --version", {
    cwd: script.PATHS.utilitiesForPC,
    stdio: "inherit",
  });

  const child = spawnCommand("yarn", ["electron-vite"], {
    cwd: script.PATHS.utilitiesForPC,
    env: electronEnv,
    killSignal: "SIGKILL",
  });

  child.on("close", (code) => {
    if (!state.isRestarting && !!code) {
      logger.log(chalk.red(`[Electron] Exited with code ${code}`));
    }
    child.removeAllListeners();
  });

  return child;
};

const startExpo = (): ChildProcess => {
  logger.log(chalk.green("[Expo] Starting..."));

  const expoEnv = { ...process.env };

  return spawnCommand("yarn", ["expo", "start", "-c"], {
    env: expoEnv,
    cwd: script.PATHS.app,
  });
};

const startFrontend = (): ChildProcess => {
  logger.log(chalk.green("[Frontend] Starting..."));

  const frontendEnv = { ...process.env, TYPE_BUILD: "clipboard" };

  return spawnCommand("yarn", ["run", "dev"], {
    env: frontendEnv,
    cwd: script.PATHS.frontend,
    stdio: ["ignore", "inherit", "inherit"],
  });
};

const performRestart = async () => {
  if (state.isRestarting) return;
  state.isRestarting = true;

  try {
    logger.log(chalk.yellow("[Manager] Restarting Electron..."));
    state.electron = await startElectron();
  } catch (error) {
    logger.error("Error during restart:", (error as Error).message);
  } finally {
    state.isRestarting = false;
  }
};

const performExit = async () => {
  logger.log(chalk.yellow("\n[Manager] Shutting down all processes..."));

  try {
    process.stdin.setRawMode(false);
    process.stdin.removeAllListeners();
  } catch {
    // Ignore errors here
  }

  await Promise.allSettled(
    Object.entries(state).map(([name, process]) =>
      process ? killProcess(process, name) : Promise.resolve(),
    ),
  );

  logger.log(chalk.green("[Manager] Goodbye."));
  process.exit(0);
};

const options = () => {
  logger.log(
    chalk.cyan("\n---------------------------------------------------------"),
    chalk.bold("\nKEYBOARD CONTROLS:"),
    chalk.blue("\n[r] Restart Electron (rebuilds resources)"),
    chalk.red("\n[q] Quit all processes"),
    chalk.red("\n[h] Show this message again"),
    chalk.cyan("\n---------------------------------------------------------"),
  );
};

const run = async () => {
  logger.log(
    chalk.yellow(
      `[stdin] isTTY=${process.stdin.isTTY}, isRaw=${process.stdin.isRaw}`,
    ),
  );

  if (!process.stdin.isTTY) {
    logger.error(
      chalk.red("[Manager] stdin is not a TTY; keyboard controls disabled."),
    );
    return;
  }

  state.expo = startExpo();
  state.frontend = startFrontend();
  state.electron = await startElectron();

  options();

  readline.emitKeypressEvents(process.stdin);
  process.stdin.setRawMode(true);
  process.stdin.resume();

  process.stdin.on("keypress", async (str, key) => {
    logger.log(
      chalk.magenta(`[Keyboard] ${JSON.stringify(str)} ${JSON.stringify(key)}`),
    );

    if (key.ctrl && key.name === "c") return await performExit();

    switch (key.name) {
      case "q":
        return await performExit();
      case "r":
        return await performRestart();
      case "h":
        return options();
    }
  });
};

script.onExit(performExit);

script.addStep("Copy pdf worker", async (instance) => {
  const exec = new script.Exec();

  await exec.async
    .onData((chunk) => {
      logger.log("Copy pdf worker:", chunk);
    })
    .run("yarn run copy-pdf-worker", {
      cwd: script.PATHS.root,
      signal: instance.signal,
    });
});

script.addStep("Run", run);

script.run();
