import {
  spawnDockerCompose,
  runDockerComposeSync,
  resolveDockerComposeCommand,
} from "../docker-compose";
import {
  it,
  jest,
  expect,
  afterAll,
  describe,
  beforeEach,
} from "@jest/globals";
import childProcess from "node:child_process";

jest.mock("node:child_process", () => ({
  ...(jest.requireActual("node:child_process") as Record<string, unknown>),
  spawnSync: jest.fn(),
  spawn: jest.fn(),
}));

describe("dockerCompose helper", () => {
  const spawnSyncMock = childProcess.spawnSync as unknown as jest.Mock;
  const spawnMock = childProcess.spawn as unknown as jest.Mock;

  beforeEach(() => {
    jest.clearAllMocks();
  });

  afterAll(() => {
    jest.restoreAllMocks();
  });

  it("prefers docker-compose when available", () => {
    spawnSyncMock.mockReturnValueOnce({ status: 0 });

    const invocation = resolveDockerComposeCommand();

    expect(invocation).toEqual({ command: "docker-compose", prefixArgs: [] });
    expect(spawnSyncMock).toHaveBeenCalledTimes(1);
    expect(spawnSyncMock).toHaveBeenCalledWith("docker-compose", ["version"], {
      stdio: "ignore",
    });
  });

  it("falls back to docker compose when docker-compose is unavailable", () => {
    spawnSyncMock
      .mockReturnValueOnce({
        status: null,
        error: new Error("ENOENT"),
      })
      .mockReturnValueOnce({ status: 0 });

    const invocation = resolveDockerComposeCommand();

    expect(invocation).toEqual({ command: "docker", prefixArgs: ["compose"] });
    expect(spawnSyncMock).toHaveBeenNthCalledWith(
      1,
      "docker-compose",
      ["version"],
      { stdio: "ignore" },
    );
    expect(spawnSyncMock).toHaveBeenNthCalledWith(
      2,
      "docker",
      ["compose", "version"],
      { stdio: "ignore" },
    );
  });

  it("throws a clear error when neither docker-compose nor docker compose is available", () => {
    spawnSyncMock
      .mockReturnValueOnce({ status: 1 })
      .mockReturnValueOnce({ status: 1 });

    expect(() => resolveDockerComposeCommand()).toThrow(
      "Neither 'docker-compose' nor 'docker compose' is available.",
    );
  });

  it("spawns resolved command with compose args", () => {
    spawnSyncMock
      .mockReturnValueOnce({ status: 1 })
      .mockReturnValueOnce({ status: 0 });
    const fakeChild = { pid: 123 };
    spawnMock.mockReturnValueOnce(fakeChild);

    const child = spawnDockerCompose(["up", "-d"]);

    expect(child).toBe(fakeChild);
    expect(spawnMock).toHaveBeenCalledWith(
      "docker",
      ["compose", "up", "-d"],
      {},
    );
  });

  it("runs resolved command synchronously and returns exit status", () => {
    spawnSyncMock
      .mockReturnValueOnce({ status: 0 })
      .mockReturnValueOnce({ status: 0 });

    const status = runDockerComposeSync(["ps"]);

    expect(status).toBe(0);
    expect(spawnSyncMock).toHaveBeenNthCalledWith(2, "docker-compose", ["ps"], {
      stdio: "inherit",
    });
  });
});
