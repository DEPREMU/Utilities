import path from "node:path";
import { spawnSync } from "node:child_process";
import { fileURLToPath } from "node:url";

export type AndroidDockerMode =
  "compile-check" | "test-android" | "check-android";

export type DockerRunnerOptions = {
  mode: AndroidDockerMode;
  skipBuild: boolean;
  noCache: boolean;
};

const DOCKER_CONFIG: Record<
  AndroidDockerMode,
  { dockerfile: string; tag: string; commandArg: AndroidDockerMode }
> = {
  "compile-check": {
    dockerfile: "scripts/docker/Dockerfile.android-compile-check",
    tag: "utilities-android-compile-check:latest",
    commandArg: "compile-check",
  },
  "test-android": {
    dockerfile: "scripts/docker/Dockerfile.android-test",
    tag: "utilities-android-test:latest",
    commandArg: "test-android",
  },
  "check-android": {
    dockerfile: "scripts/docker/Dockerfile.android-check",
    tag: "utilities-android-check:latest",
    commandArg: "check-android",
  },
};

const parseDockerRunnerArgs = (argv: string[]): DockerRunnerOptions => {
  let mode: AndroidDockerMode = "compile-check";
  let skipBuild = false;
  let noCache = false;

  for (const arg of argv) {
    if (arg === "--skip-build") {
      skipBuild = true;
      continue;
    }

    if (arg === "--no-cache") {
      noCache = true;
      continue;
    }

    if (arg.startsWith("--mode=")) {
      const value = arg.slice("--mode=".length) as AndroidDockerMode;
      if (!(value in DOCKER_CONFIG)) {
        throw new Error(
          `Invalid --mode value: ${value}. Expected compile-check, test-android, or check-android.`,
        );
      }
      mode = value;
      continue;
    }

    if (arg === "-h" || arg === "--help") {
      // eslint-disable-next-line no-console
      console.log(
        "Usage: run-android-docker --mode=<compile-check|test-android|check-android> [--skip-build] [--no-cache]",
      );
      process.exit(0);
    }

    throw new Error(`Unknown argument: ${arg}`);
  }

  return { mode, skipBuild, noCache };
};

const ensureDockerAvailable = (): void => {
  const probe = spawnSync("docker", ["--version"], { stdio: "ignore" });
  if (probe.error || probe.status !== 0) {
    throw new Error(
      "Docker CLI is not available. Please install Docker and ensure it is in your PATH.",
    );
  }
};

const runDocker = (args: string[], cwd: string): number => {
  const result = spawnSync("docker", args, {
    cwd,
    env: process.env,
    stdio: "inherit",
  });
  if (result.error) throw result.error;
  return result.status ?? 1;
};

export const runAndroidDocker = (
  argv: string[] = process.argv.slice(2),
): number => {
  const options = parseDockerRunnerArgs(argv);
  ensureDockerAvailable();

  const currentDir = path.dirname(fileURLToPath(import.meta.url));
  const repoRoot = path.resolve(currentDir, "..", "..");
  const { dockerfile, tag, commandArg } = DOCKER_CONFIG[options.mode];

  if (!options.skipBuild) {
    const buildArgs = ["build", "-f", dockerfile, "-t", tag];
    if (options.noCache) buildArgs.push("--no-cache");
    buildArgs.push(".");

    const buildStatus = runDocker(buildArgs, repoRoot);
    if (buildStatus !== 0) return buildStatus;
  }

  const buildProfile = process.env.BUILD_PROFILE || "development";
  const runArgs = [
    "run",
    "--rm",
    "-v",
    `${repoRoot}:/utilities`,
    "-v",
    "utilities-android-node-modules:/utilities/node_modules",
    "-v",
    "utilities-android-app-node-modules:/utilities/app/node_modules",
    "-v",
    "utilities-android-gradle-cache:/root/.gradle",
    "-v",
    "utilities-android-yarn-cache:/root/.cache/yarn",
    "-e",
    `BUILD_PROFILE=${buildProfile}`,
  ];

  if (process.env.GOOGLE_SERVICES_JSON) {
    runArgs.push("-e", "GOOGLE_SERVICES_JSON");
  }

  if (
    typeof process.getuid === "function" &&
    typeof process.getgid === "function"
  ) {
    runArgs.push(
      "-e",
      `HOST_UID=${process.getuid()}`,
      "-e",
      `HOST_GID=${process.getgid()}`,
    );
  }

  runArgs.push(tag, commandArg);

  return runDocker(runArgs, repoRoot);
};

if (process.env.NODE_ENV !== "test") {
  process.exit(runAndroidDocker());
}
