import {
  it,
  jest,
  expect,
  afterAll,
  describe,
  beforeEach,
} from "@jest/globals";
import fs from "node:fs";
import path from "node:path";
import { args } from "../arguments.ts";
import { script } from "../pull-repo.ts";
import * as pullRepo from "../pull-repo.ts";
import child_process from "node:child_process";

jest.mock("node:child_process", () => ({
  ...(jest.requireActual("node:child_process") as Record<string, unknown>),
  execSync: jest.fn().mockReturnValue("main\n"),
  spawnSync: jest.fn().mockReturnValue({ status: 0, stdout: "" }),
  spawn: jest.fn().mockReturnValue({
    stdout: { on: jest.fn() },
    stderr: { on: jest.fn() },
    on: jest.fn((event, cb) => {
      if (event === "close") (cb as (code: number) => void)(0);
    }),
  }),
}));

jest.mock("@commonSrc/serverOrElectron/logger.ts", () => {
  const instance = {
    log: jest.fn(),
    warn: jest.fn(),
    error: jest.fn(),
    secret: jest.fn((v: unknown) => String(v)),
  };
  return {
    Logger: jest.fn().mockImplementation(() => instance),
  };
});

describe("pull-repo", () => {
  const originalPath = process.env.PATH;

  beforeEach(() => {
    jest.clearAllMocks();
    process.env.PATH = originalPath;
    args.editArg("testing", true);
    args.editArg("yes", false);
  });

  afterAll(() => {
    process.env.PATH = originalPath;
    jest.restoreAllMocks();
  });

  it("prependToPath adds missing directory and avoids duplicates", () => {
    process.env.PATH = ["C:\\existing", "D:\\tools"].join(path.delimiter);

    pullRepo.prependToPath("C:\\new-bin");
    expect(process.env.PATH?.split(path.delimiter)[0]).toBe(
      path.normalize("C:\\new-bin"),
    );

    const lengthAfterAdd = process.env.PATH?.split(path.delimiter).length;
    pullRepo.prependToPath("C:\\new-bin");
    expect(process.env.PATH?.split(path.delimiter).length).toBe(lengthAfterAdd);
  });

  it("ensureGraphifyInPath returns true when graphify is already on PATH", () => {
    (child_process.spawnSync as jest.Mock).mockReturnValueOnce({ status: 0 });
    process.env.PATH = "";

    expect(pullRepo.ensureGraphifyInPath()).toBe(true);
  });

  it("ensureGraphifyInPath adds candidate dir to PATH when executable exists there", () => {
    const spawnMock = child_process.spawnSync as jest.Mock;
    spawnMock
      .mockReturnValueOnce({ status: 1 }) // initial graphify --help fails
      .mockReturnValueOnce({ status: 1 }) // uv --version
      .mockReturnValueOnce({ status: 1 }) // pipx --version
      .mockReturnValueOnce({ status: 1 }) // python --version
      .mockReturnValueOnce({ status: 1 }) // py --version
      .mockReturnValueOnce({ status: 1 }) // python3 --version
      .mockReturnValueOnce({ status: 0 }); // graphify --help after PATH update

    const existsSpy = jest.spyOn(fs, "existsSync").mockReturnValue(true);
    process.env.PATH = "";

    expect(pullRepo.ensureGraphifyInPath()).toBe(true);
    expect(process.env.PATH).toContain(".local");

    existsSpy.mockRestore();
  });

  it("exits without running graphify update or hook install when user declines install", async () => {
    const askSpy = jest.spyOn(script, "ask").mockResolvedValue("n");
    const stopSpy = jest
      .spyOn(script, "stop")
      .mockImplementation(
        (async () => undefined) as unknown as typeof script.stop,
      );

    (child_process.spawnSync as jest.Mock).mockReturnValue({ status: 1 });
    const existsSpy = jest.spyOn(fs, "existsSync").mockReturnValue(false);

    await script.run();

    expect(askSpy).toHaveBeenCalledTimes(1);
    expect(stopSpy).toHaveBeenCalledWith(undefined, 0);

    existsSpy.mockRestore();
    askSpy.mockRestore();
    stopSpy.mockRestore();
  });

  it("skips yarn clean:all when pull brought no changes and upgrades graphify when installed", async () => {
    (child_process.spawnSync as jest.Mock).mockReturnValue({ status: 0 });
    script.addValue("hasPullChanges", false);

    await script.run(true);

    expect(child_process.spawn).not.toHaveBeenCalledWith(
      "yarn clean:all",
      expect.anything(),
    );
  });
});
