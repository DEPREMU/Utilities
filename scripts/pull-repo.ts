import os from "node:os";
import fs from "node:fs";
import path from "node:path";
import chalk from "chalk";
import { args } from "./arguments";
import { Script } from "./common";
import { Logger } from "@commonSrc/serverOrElectron/logger";
import { execSync, spawnSync } from "node:child_process";

const script = new Script();
const logger = new Logger("pull-repo");

const GRAPHIFY_EXECUTABLE = script.PLATFORM.isWindows
  ? "graphify.exe"
  : "graphify";

export const prependToPath = (dir: string): void => {
  const env: NodeJS.ProcessEnv = process.env;

  const normalizedDir = path.normalize(dir);
  const currentPath = env.PATH ?? env.Path ?? "";
  const entries = currentPath
    .split(path.delimiter)
    .filter(Boolean)
    .map((entry) => path.normalize(entry));

  const alreadyPresent = entries.some((entry) =>
    script.PLATFORM.isWindows
      ? entry.toLowerCase() === normalizedDir.toLowerCase()
      : entry === normalizedDir,
  );

  if (alreadyPresent) return;

  const updatedPath = currentPath
    ? `${normalizedDir}${path.delimiter}${currentPath}`
    : normalizedDir;

  env.PATH = updatedPath;
  if (script.PLATFORM.isWindows && "Path" in env) {
    env.Path = updatedPath;
  }
};

export const isCommandAvailable = (
  command: string,
  commandArgs: string[] = ["--version"],
): boolean => {
  const result = spawnSync(command, commandArgs, {
    env: process.env,
    stdio: "ignore",
    shell: true,
  });
  return !result.error && result.status === 0;
};

const getCandidateGraphifyDirs = (): string[] => {
  const env: NodeJS.ProcessEnv = process.env;

  const candidates = new Set<string>();
  const home = os.homedir();

  candidates.add(path.join(home, ".local", "bin"));

  if (isCommandAvailable("uv", ["--version"])) {
    const uvBin = spawnSync("uv", ["tool", "dir", "--bin"], {
      encoding: "utf-8",
      shell: true,
      env,
    });
    if (!uvBin.error && uvBin.status === 0 && uvBin.stdout?.trim()) {
      candidates.add(uvBin.stdout.trim());
    }
  }

  if (isCommandAvailable("pipx", ["--version"])) {
    const pipxBin = spawnSync(
      "pipx",
      ["environment", "--value", "PIPX_BIN_DIR"],
      {
        encoding: "utf-8",
        shell: true,
        env,
      },
    );
    if (!pipxBin.error && pipxBin.status === 0 && pipxBin.stdout?.trim()) {
      candidates.add(pipxBin.stdout.trim());
    }
  }

  const pythonCommands = script.PLATFORM.isWindows
    ? ["python", "py", "python3"]
    : ["python3", "python"];

  for (const py of pythonCommands) {
    if (!isCommandAvailable(py, ["--version"])) continue;

    const pyDirs = spawnSync(
      py,
      [
        "-c",
        "import os, site, sysconfig; print(sysconfig.get_path('scripts') or ''); print(os.path.join(site.getuserbase(), 'Scripts' if os.name == 'nt' else 'bin'))",
      ],
      { encoding: "utf-8", shell: true, env },
    );
    if (!pyDirs.error && pyDirs.status === 0 && pyDirs.stdout) {
      for (const line of pyDirs.stdout.split(/\r?\n/)) {
        const trimmed = line.trim();
        if (trimmed) candidates.add(trimmed);
      }
    }
    break;
  }

  return Array.from(candidates);
};

export const ensureGraphifyInPath = (): boolean => {
  if (isCommandAvailable("graphify", ["--help"])) {
    return true;
  }

  for (const dir of getCandidateGraphifyDirs()) {
    const binPath = path.join(dir, GRAPHIFY_EXECUTABLE);
    if (fs.existsSync(binPath)) {
      prependToPath(dir);
      if (isCommandAvailable("graphify", ["--help"])) {
        logger.log(chalk.cyan(`Added ${dir} to PATH for graphify.`));
        return true;
      }
    }
  }

  return false;
};

const runCommand = async (
  command: string,
  label: string,
  cwd: string = script.PATHS.root,
): Promise<void> => {
  if (args.ARGS.testing) {
    logger.log(`Testing mode: Skipping "${command}"`);
    return;
  }

  const exec = new script.Exec();
  await exec.async
    .onData((chunk) => {
      logger.log(chalk.magentaBright(`${label}: `), chunk);
    })
    .onErrorData((chunk) => {
      logger.error(chalk.red(`${label} stderr: `), chunk);
    })
    .run(command, {
      env: process.env,
      cwd,
      signal: script.signal,
    });
};

export const installGraphify = async (
  isUpgrade: boolean = false,
): Promise<void> => {
  if (args.ARGS.testing) {
    logger.log(
      `Testing mode: Skipping graphify ${isUpgrade ? "upgrade" : "installation"}`,
    );
    return;
  }
  if (isCommandAvailable("uv", ["--version"])) {
    await runCommand("uv tool install --upgrade graphifyy", "uv install");
  } else if (isCommandAvailable("pipx", ["--version"])) {
    await runCommand(
      isUpgrade ? "pipx upgrade graphifyy" : "pipx install graphifyy",
      "pipx install",
    );
  } else {
    const pythonCommands = script.PLATFORM.isWindows
      ? ["python", "py", "python3"]
      : ["python3", "python"];
    const pythonCmd = pythonCommands.find((cmd) =>
      isCommandAvailable(cmd, ["--version"]),
    );

    if (!pythonCmd) {
      throw new Error(
        "Could not install graphify: neither uv, pipx, nor Python was found.",
      );
    }

    try {
      await runCommand(
        `${pythonCmd} -m pip install --upgrade graphifyy`,
        "pip install",
      );
    } catch (error) {
      if (script.PLATFORM.isWindows) throw error;
      await runCommand(
        `${pythonCmd} -m pip install --upgrade graphifyy --break-system-packages`,
        "pip install",
      );
    }
  }

  if (!ensureGraphifyInPath()) {
    throw new Error(
      "graphify was installed, but the executable could not be found in PATH.",
    );
  }
};

script.addStep("Pull current branch", async (): Promise<void> => {
  if (args.ARGS.testing) {
    logger.log("Testing mode: Skipping git pull");
    script.addValue("hasPullChanges", false);
    return;
  }

  const branch = execSync("git rev-parse --abbrev-ref HEAD", {
    cwd: script.PATHS.root,
    encoding: "utf-8",
  }).trim();

  const beforeHead = execSync("git rev-parse HEAD", {
    cwd: script.PATHS.root,
    encoding: "utf-8",
  }).trim();

  logger.log(chalk.cyan(`Pulling current branch: ${branch}`));
  await runCommand("git pull", "git pull");

  const afterHead = execSync("git rev-parse HEAD", {
    cwd: script.PATHS.root,
    encoding: "utf-8",
  }).trim();

  script.addValue("hasPullChanges", beforeHead !== afterHead);
});

script.addStep("Verify or install graphify", async () => {
  if (ensureGraphifyInPath()) {
    logger.log(
      chalk.green(
        "graphify is already installed. Updating to the latest version...",
      ),
    );
    await installGraphify(true);
    return;
  }

  let shouldInstall = Boolean(args.ARGS.yes);
  if (!shouldInstall) {
    const answer = await script.ask(
      "graphify is not installed. Do you want to install it? (y/N): ",
      0,
    );
    shouldInstall = ["y", "yes"].includes(answer.trim().toLowerCase());
  }

  if (!shouldInstall) {
    logger.log(
      chalk.yellow("graphify installation declined. Exiting pull-repo."),
    );
    await script.stop(undefined, 0);
    return;
  }

  await installGraphify(false);
});

script.addStep("Update graphify knowledge graph", async () => {
  await runCommand("graphify update .", "graphify update");
});

script.addStep("Install graphify git hooks", async () => {
  await runCommand("graphify hook install", "graphify hook install");
});

script.addStep("Run yarn clean:all", async () => {
  if (!script.getValue<boolean>("hasPullChanges")) {
    logger.log(
      chalk.yellow("No changes from git pull. Skipping yarn clean:all."),
    );
    return;
  }

  await runCommand("yarn clean:all", "yarn clean:all");
});

if (process.env.NODE_ENV !== "test") {
  script.run();
}

export { script };
