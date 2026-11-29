import {
  spawn,
  spawnSync,
  type ChildProcess,
  type SpawnOptions,
  type SpawnSyncOptions,
} from "node:child_process";

export type DockerComposeInvocation = {
  command: string;
  prefixArgs: string[];
};

const isCommandAvailable = (command: string, args: string[]): boolean => {
  const result = spawnSync(command, args, { stdio: "ignore" });
  return !result.error && result.status === 0;
};

/**
 * Resolves the available Docker Compose CLI, preferring `docker-compose` and
 * falling back to `docker compose`.
 */
export const resolveDockerComposeCommand = (): DockerComposeInvocation => {
  if (isCommandAvailable("docker-compose", ["version"])) {
    return { command: "docker-compose", prefixArgs: [] };
  }

  if (isCommandAvailable("docker", ["compose", "version"])) {
    return { command: "docker", prefixArgs: ["compose"] };
  }

  throw new Error(
    "Neither 'docker-compose' nor 'docker compose' is available. Please install Docker with Compose support.",
  );
};

export const spawnDockerCompose = (
  composeArgs: string[],
  options?: SpawnOptions,
): ChildProcess => {
  const { command, prefixArgs } = resolveDockerComposeCommand();
  return spawn(command, [...prefixArgs, ...composeArgs], options ?? {});
};

export const runDockerComposeSync = (
  composeArgs: string[],
  options?: SpawnSyncOptions,
): number => {
  const { command, prefixArgs } = resolveDockerComposeCommand();
  const result = spawnSync(command, [...prefixArgs, ...composeArgs], {
    stdio: "inherit",
    ...options,
  });

  if (result.error) throw result.error;
  return result.status ?? 1;
};

const run = (): number => {
  const composeArgs = process.argv.slice(2);
  if (composeArgs.length === 0) {
    // eslint-disable-next-line no-console
    console.error("Usage: docker-compose <compose args...>");
    return 1;
  }

  return runDockerComposeSync(composeArgs, {
    cwd: process.cwd(),
    env: process.env,
  });
};

if (process.env.NODE_ENV !== "test") {
  process.exit(run());
}
