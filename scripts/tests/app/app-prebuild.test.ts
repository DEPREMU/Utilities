import {
  it,
  jest,
  expect,
  describe,
  afterAll,
  beforeEach,
} from "@jest/globals";
import fs from "fs";
import { args } from "../../arguments.ts";
import { script } from "../../app/app-prebuild.ts";
import child_process from "child_process";

jest.mock("child_process", () => ({
  ...(jest.requireActual("child_process") as Record<string, unknown>),
  execSync: jest.fn(),
  spawn: jest.fn().mockReturnValue({
    stdout: { on: jest.fn() },
    stderr: { on: jest.fn() },
    on: jest.fn((event, cb) => {
      if (event === "close") (cb as (code: number) => void)(0);
    }),
  }),
}));

jest.mock("fs", () => ({
  ...(jest.requireActual("fs") as Record<string, unknown>),
  existsSync: jest.fn().mockReturnValue(true),
  readFileSync: jest
    .fn<(path: string) => string>()
    .mockImplementation((path: string) => {
      if (path.includes("gradle.properties"))
        return "org.gradle.jvmargs=-Xmx2048m";
      if (path.includes("values-es") && path.includes("strings.xml"))
        return '<resources><string name="app_name">Utilidades ES</string></resources>';
      if (path.includes("values") && path.includes("strings.xml"))
        return '<resources><string name="app_name">Utilities EN</string></resources>';
      if (path.includes("strings.xml"))
        return '<resources>\n<en><string name="k">Test</string></en>\n<es><string name="k">Prueba</string></es>\n</resources>';
      if (path.includes("build.gradle"))
        return "android {\n}\npackagingOptions { }\ndependencies { }";
      if (path.includes("MainApplication.kt"))
        return "package com.example\nPackageList(this).packages.apply { }";
      if (path.includes("package.json")) return '{"version": "1.0.0"}';
      if (path.includes("modules.json")) return "[]";
      if (path.includes("AndroidManifest.xml"))
        return '<manifest><application></application><activity android:name="MainActivity"></activity></manifest>';
      return "";
    }),
  writeFileSync: jest.fn(),
  mkdirSync: jest.fn(),
  rmSync: jest.fn(),
  copyFileSync: jest.fn(),
  readdirSync: jest.fn().mockReturnValue([]),
  promises: {
    access: jest.fn<() => Promise<unknown>>().mockResolvedValue(undefined),
    readFile: jest
      .fn<(path: string) => Promise<string>>()
      .mockImplementation(async (path: string) => {
        if (path.includes("gradle.properties"))
          return "org.gradle.jvmargs=-Xmx2048m";
        if (path.includes("values-es") && path.includes("strings.xml"))
          return '<resources><string name="app_name">Utilidades ES</string></resources>';
        if (path.includes("values") && path.includes("strings.xml"))
          return '<resources><string name="app_name">Utilities EN</string></resources>';
        if (path.includes("strings.xml"))
          return '<resources>\n<en><string name="k">Test</string></en>\n<es><string name="k">Prueba</string></es>\n</resources>';
        if (path.includes("build.gradle"))
          return "android {\n}\npackagingOptions { }\ndependencies { }";
        if (path.includes("MainApplication.kt"))
          return "package com.example\nPackageList(this).packages.apply { }";
        if (path.includes("package.json")) return '{"version": "1.0.0"}';
        if (path.includes("modules.json")) return "[]";
        if (path.includes("AndroidManifest.xml"))
          return '<manifest><application></application><activity android:name="MainActivity"></activity></manifest>';
        return "";
      }),
    writeFile: jest.fn<() => Promise<unknown>>().mockResolvedValue(undefined),
    mkdir: jest.fn<() => Promise<unknown>>().mockResolvedValue(undefined),
    rm: jest.fn<() => Promise<unknown>>().mockResolvedValue(undefined),
    copyFile: jest.fn<() => Promise<unknown>>().mockResolvedValue(undefined),
    readdir: jest.fn<() => Promise<unknown>>().mockResolvedValue([]),
    stat: jest.fn<() => Promise<unknown>>().mockResolvedValue({}),
  },
}));

describe("app-prebuild script", () => {
  beforeEach(() => {
    jest.clearAllMocks();
  });

  afterAll(() => {
    jest.restoreAllMocks();
  });

  it("should attempt file modifications and prebuild in normal mode", async () => {
    args.editArg("testing", false);
    await script.run();

    expect(child_process.spawn).toHaveBeenCalledWith(
      expect.stringContaining("yarn expo prebuild"),
      expect.anything(),
    );
    expect(fs.promises.writeFile).toHaveBeenCalled();
    const writtenBuildGradleContents = (
      fs.promises.writeFile as jest.MockedFunction<typeof fs.promises.writeFile>
    ).mock.calls
      .filter((call) => String(call[0]).includes("build.gradle"))
      .map((call) => String(call[1]))
      .join("\n");
    const writtenAppBuildGradleContents = (
      fs.promises.writeFile as jest.MockedFunction<typeof fs.promises.writeFile>
    ).mock.calls
      .filter((call) =>
        String(call[0])
          .replaceAll("\\", "/")
          .endsWith("android/app/build.gradle"),
      )
      .map((call) => String(call[1]))
      .join("\n");
    expect(writtenBuildGradleContents).toContain(
      "org.robolectric:robolectric:4.14.1",
    );
    expect(writtenBuildGradleContents).toContain(
      "org.jetbrains.kotlinx:kotlinx-coroutines-test:1.7.3",
    );
    expect(writtenBuildGradleContents).toContain("androidx.test:core:1.6.1");
    expect(writtenBuildGradleContents).toContain(
      "androidx.autofill:autofill:1.3.0",
    );
    expect(writtenBuildGradleContents).toContain(
      "androidx.core:core-ktx:1.18.0",
    );
    expect(writtenBuildGradleContents).toContain(
      "androidx.customview:customview:1.1.0",
    );
    expect(writtenBuildGradleContents).toContain(
      "com.google.ai.edge.litert:litert:1.0.1",
    );
    expect(writtenBuildGradleContents).toContain(
      "androidx.profileinstaller:profileinstaller:1.4.1",
    );
    expect(writtenAppBuildGradleContents).not.toContain(
      "androidTestImplementation",
    );
    expect(writtenAppBuildGradleContents).not.toContain(
      "testInstrumentationRunner",
    );
    expect(writtenBuildGradleContents).toContain('noCompress += ["dict"]');
    expect(writtenBuildGradleContents).toContain('noCompress += ["tflite"]');
    expect(writtenBuildGradleContents).toContain(
      "unitTests.includeAndroidResources = true",
    );

    const writtenCalls = (
      fs.promises.writeFile as jest.MockedFunction<typeof fs.promises.writeFile>
    ).mock.calls;
    const writtenManifest = writtenCalls
      .filter((call) => String(call[0]).endsWith("AndroidManifest.xml"))
      .map((call) => String(call[1]))
      .join("\n");
    const writtenEsStrings = writtenCalls
      .filter((call) =>
        String(call[0]).replaceAll("\\", "/").endsWith("values-es/strings.xml"),
      )
      .map((call) => String(call[1]))
      .join("\n");
    expect(writtenManifest).toContain('android:scheme="utilities"');
    expect(writtenEsStrings).toContain("Utilidades ES");
    expect(writtenEsStrings).toContain("Prueba");
    expect(writtenEsStrings).not.toContain("Utilities EN");

    expect(fs.promises.rm).toHaveBeenCalled();
  });

  it("should skip destructive operations in testing mode", async () => {
    args.editArg("testing", true);
    await script.run();

    expect(child_process.execSync).not.toHaveBeenCalledWith(
      expect.stringContaining("yarn expo prebuild"),
      expect.anything(),
    );
    expect(fs.promises.writeFile).not.toHaveBeenCalled();
    expect(fs.promises.rm).not.toHaveBeenCalled();
  });

  it("keeps manifest, MainApplication, build.gradle, and strings.xml merges idempotent across repeated runs", async () => {
    args.editArg("testing", false);
    const expectedPkg = script.appConfig.android?.package ?? "com.utilities";
    const virtualFiles = new Map<string, string>();
    const seedFiles = () => {
      virtualFiles.set(
        "android/app/src/main/AndroidManifest.xml",
        '<manifest><application></application><activity android:name="MainActivity"></activity></manifest>',
      );
      virtualFiles.set(
        "MainApplication.kt",
        `package ${expectedPkg}\nPackageList(this).packages.apply { }`,
      );
      virtualFiles.set(
        "build.gradle",
        "android {\n}\npackagingOptions { }\ndependencies { }",
      );
      virtualFiles.set(
        "values/strings.xml",
        '<resources><string name="app_name">Utilities EN</string></resources>',
      );
      virtualFiles.set(
        "values-es/strings.xml",
        '<resources><string name="app_name">Utilidades ES</string></resources>',
      );
    };
    seedFiles();

    const resolveVirtualKey = (filePath: string): string | null => {
      const normalized = filePath.replaceAll("\\", "/");
      if (
        normalized.endsWith("AndroidManifest.xml") &&
        !normalized.includes("benchmark")
      ) {
        return "android/app/src/main/AndroidManifest.xml";
      }
      if (normalized.endsWith("MainApplication.kt"))
        return "MainApplication.kt";
      if (normalized.endsWith("android/app/build.gradle"))
        return "build.gradle";
      if (normalized.endsWith("values-es/strings.xml"))
        return "values-es/strings.xml";
      if (normalized.endsWith("values/strings.xml"))
        return "values/strings.xml";
      return null;
    };

    const readImpl = (filePath: string): string => {
      const key = resolveVirtualKey(filePath);
      if (key && virtualFiles.has(key)) {
        return virtualFiles.get(key) as string;
      }
      const normalized = filePath.replaceAll("\\", "/");
      if (normalized.includes("gradle.properties"))
        return "org.gradle.jvmargs=-Xmx2048m";
      if (normalized.includes("native/strings.xml")) {
        return '<resources>\n<en><string name="k">Test</string></en>\n<es><string name="k">Prueba</string></es>\n</resources>';
      }
      if (normalized.includes("package.json")) return '{"version": "1.0.0"}';
      if (normalized.includes("modules.json")) return "[]";
      return "";
    };

    const writeImpl = async (p: unknown, data: unknown) => {
      const key = resolveVirtualKey(String(p));
      if (key) {
        virtualFiles.set(key, String(data));
      }
    };

    try {
      const runIsolatedPrebuild = async () => {
        await jest.isolateModulesAsync(async () => {
          // eslint-disable-next-line @typescript-eslint/no-require-imports
          const isolatedFs = require("fs") as typeof fs;
          (isolatedFs.readFileSync as jest.Mock).mockImplementation(
            (p: unknown) => readImpl(String(p)),
          );
          (isolatedFs.promises.readFile as jest.Mock).mockImplementation(
            async (p: unknown) => readImpl(String(p)),
          );
          (isolatedFs.promises.writeFile as jest.Mock).mockImplementation(
            writeImpl,
          );
          // eslint-disable-next-line @typescript-eslint/no-require-imports
          const { args: freshArgs } = require("../../arguments.ts") as {
            args: typeof args;
          };
          freshArgs.editArg("testing", false);

          const { script: freshScript } =
            // eslint-disable-next-line @typescript-eslint/no-require-imports
            require("../../app/app-prebuild.ts") as {
              script: typeof script;
            };
          await freshScript.run();
        });
      };

      await runIsolatedPrebuild();
      await runIsolatedPrebuild();

      const manifestAfter =
        virtualFiles.get("android/app/src/main/AndroidManifest.xml") ?? "";
      const mainAppAfter = virtualFiles.get("MainApplication.kt") ?? "";
      const esStringsAfter = virtualFiles.get("values-es/strings.xml") ?? "";
      const enStringsAfter = virtualFiles.get("values/strings.xml") ?? "";
      const gradleAfter = virtualFiles.get("build.gradle") ?? "";

      expect(
        manifestAfter.match(/android:scheme="utilities"/g)?.length ?? 0,
      ).toBe(1);
      expect(
        manifestAfter.match(/android:mimeType="application\/pdf"/g)?.length ??
          0,
      ).toBe(2);
      expect(
        mainAppAfter.match(/add\(KeyboardPackage\(\)\)/g)?.length ?? 0,
      ).toBe(1);
      const importMatches =
        mainAppAfter.split(`import ${expectedPkg}.keyboard.KeyboardPackage`)
          .length - 1;
      expect(importMatches).toBe(1);
      expect(esStringsAfter.match(/name="[^"]+"/g)?.length ?? 0).toBe(2);
      expect(enStringsAfter.match(/name="[^"]+"/g)?.length ?? 0).toBe(2);
      expect(esStringsAfter.match(/name="k"/g)?.length ?? 0).toBe(1);
      expect(enStringsAfter.match(/name="k"/g)?.length ?? 0).toBe(1);
      expect(
        gradleAfter.match(/lib\/arm64-v8a\/libcrypto\.so/g)?.length ?? 0,
      ).toBe(1);
    } finally {
      jest.restoreAllMocks();
    }
  });
});
