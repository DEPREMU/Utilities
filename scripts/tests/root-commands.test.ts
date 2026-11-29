import {
  it,
  jest,
  expect,
  afterAll,
  describe,
  beforeEach,
} from "@jest/globals";
import fs from "fs";
import { args } from "../arguments.ts";
import { Logger } from "@commonSrc/serverOrElectron/logger.ts";
import child_process from "child_process";
import * as rootCommands from "../root-commands.ts";

const logger = new Logger("root-commands-test");

jest.mock("child_process", () => ({
  ...(jest.requireActual("child_process") as Record<string, unknown>),
  exec: jest.fn().mockReturnValue({
    stdout: { on: jest.fn() },
    stderr: { on: jest.fn() },
    on: jest.fn((event, cb) => {
      if (event === "close") (cb as (code: number) => void)(0);
    }),
  }),
  spawn: jest.fn().mockReturnValue({
    stdout: { on: jest.fn() },
    stderr: { on: jest.fn() },
    on: jest.fn((event, cb) => {
      if (event === "close") (cb as (code: number) => void)(0);
    }),
  }),
  execSync: jest.fn(),
}));

jest.mock("fs", () => ({
  ...(jest.requireActual("fs") as Record<string, unknown>),
  promises: {
    rm: jest.fn<() => Promise<void>>().mockResolvedValue(undefined),
    stat: jest.fn<() => Promise<Partial<fs.Stats>>>().mockResolvedValue({}),
  },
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

jest.mock("prettier", () => ({
  format: jest.fn<() => Promise<string>>().mockResolvedValue(""),
}));

describe("root-commands", () => {
  beforeEach(() => {
    jest.clearAllMocks();
  });

  afterAll(() => {
    jest.restoreAllMocks();
  });

  it("should skip compile-check execution in testing mode", async () => {
    args.editArg("testing", true);
    args.editArg("action", "compile-check");
    await rootCommands.run();
    expect(child_process.spawn).not.toHaveBeenCalled();
    expect(logger.log).toHaveBeenCalledWith(
      expect.stringContaining("Testing mode: Skipping compile-check commands"),
    );
  });

  it("should skip test-android execution in testing mode", async () => {
    args.editArg("testing", true);
    args.editArg("action", "test-android");
    await rootCommands.run();
    expect(child_process.spawn).not.toHaveBeenCalled();
    expect(logger.log).toHaveBeenCalledWith(
      expect.stringContaining("Testing mode: Skipping test-android commands"),
    );
  });

  it("should skip check-android execution in testing mode", async () => {
    args.editArg("testing", true);
    args.editArg("action", "check-android");
    await rootCommands.run();
    expect(child_process.spawn).not.toHaveBeenCalled();
    expect(logger.log).toHaveBeenCalledWith(
      expect.stringContaining("Testing mode: Skipping check-android commands"),
    );
  });

  it("should skip destructive folder removal in clean action during testing mode", async () => {
    args.editArg("testing", true);
    args.editArg("action", "clean");
    await rootCommands.run();
    expect(fs.promises.rm).not.toHaveBeenCalled();
    expect(child_process.spawn).not.toHaveBeenCalledWith(
      "yarn cache clean",
      expect.anything(),
    );
  });
});
