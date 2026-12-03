import path from "path";
import chalk from "chalk";
import { t } from "./translations";
import { args } from "../arguments";
import { Script } from "../common";
import { Logger } from "@commonSrc/serverOrElectron/logger";
import { externalElectron } from "@commonSrc/serverOrElectron/build";

const logger = new Logger("build-app-electron");

export const script = new Script(async (err) => {
  if (!executeCleanup) return;

  if (err) logger.error("An error occurred:", err.message);

  if (!args.ARGS.yes && !args.ARGS.testing && !args.ARGS.ci)
    await script.ask("Press enter to exit...", -1);

  if (!args.ARGS.testing)
    await new script.Directory(TEMP_FOLDER).rm({
      recursive: true,
      force: true,
    });
});

const TEMP_FOLDER = path.join(
  script.PATHS.root,
  "..",
  ".temp-utilities-for-pc-build",
);

let executeCleanup = false;

const PATHS = [
  path.join(script.PATHS.utilitiesForPC, "dist"),
  path.join(script.PATHS.utilitiesForPC, "out"),
  path.join(script.PATHS.utilitiesForPC, "assets"),
];

script.addStep("Clean previous paths", async (instance) => {
  await Promise.all(
    PATHS.map((p) =>
      p.includes("assets")
        ? Promise.resolve()
        : new instance.Directory(p).rm({ force: true, recursive: true }),
    ),
  );
});

script.addStep("Clean up temp dir", async (instance) => {
  const dir = new instance.Directory(TEMP_FOLDER);
  const res = await dir.rm({ recursive: true, force: true });

  if (!res) throw new Error(`Failed to remove temp dir: ${dir}`);

  await dir.mkdir({ recursive: true });
});

script.addStep(
  "Building electron resources",
  async (instance, abortController) => {
    if (!args.ARGS.testing) {
      const exec = new instance.Exec();

      await exec.async
        .onData((chunk) => {
          logger.log(chalk.blueBright("Building electron resources: "), chunk);
        })
        .run(
          `yarn run build-resources-electron --isWindows=${instance.PLATFORM.isWindows}`,
          {
            env: {
              ...process.env,
              NODE_ENV:
                process.env.NODE_ENV ||
                process.env.BUILD_PROFILE ||
                "production",
            },
            signal: abortController.signal,
          },
        );
    } else {
      logger.log("Testing mode: Skipping build-resources-electron");
    }
  },
);

script.addStep("Building web app", async (instance, abortController) => {
  if (!args.ARGS.testing) {
    const exec = new instance.Exec();

    await exec.async
      .onData((chunk) => {
        logger.log(chalk.blueBright("Building web app: "), chunk);
      })
      .run("yarn run build-web-app-electron", {
        env: process.env,
        signal: abortController.signal,
      });
  } else {
    logger.log("Testing mode: Skipping build-web-app-electron");
  }
});

script.addStep("Init temp folder", async (instance) => {
  await Promise.all(
    PATHS.map(async (localPath) => {
      const tempPath = path.join(TEMP_FOLDER, path.basename(localPath));

      const dir = new instance.Directory(localPath);

      if (!(await dir.exists()))
        throw new Error(`Failed to find a folder required for build: ${dir}`);
      const res = await dir.copyDir(tempPath);

      if (res instanceof Error) throw res;
    }),
  );

  executeCleanup = true;
});

script.addStep("Create dynamic package.json", async () => {
  const [main, server, utilities] = await Promise.all([
    script.getPackageJson("root"),
    script.getPackageJson("server"),
    script.getPackageJson("utilitiesForPC"),
  ]);

  const allDeps = {
    ...server.dependencies,
    ...utilities.dependencies,
    ...main.dependencies,
  };

  const set = new Set(externalElectron);

  const externalDeps = Object.keys(allDeps).filter((dep) => set.has(dep));

  const newUtilities = { ...utilities };

  externalDeps.forEach((dep) => {
    const refNewUtilities = newUtilities as {
      dependencies: Record<string, unknown>;
    };

    if (refNewUtilities.dependencies[dep]) return;

    refNewUtilities.dependencies[dep] = (allDeps as Record<string, unknown>)[
      dep
    ];
  });

  const file = new script.File(path.join(TEMP_FOLDER, "package.json"));

  const result = await file.writeFile(
    JSON.stringify(newUtilities, null, 2),
    "utf-8",
  );

  if (!result) throw new Error("Failed to create dynamic package.json");
});

script.addStep("Install dependencies", async (instance, abortController) => {
  if (!args.ARGS.testing) {
    const exec = new instance.Exec();

    await exec.async
      .onData((chunk) => {
        logger.log(chalk.blueBright("Installing dependencies: "), chunk);
      })
      .run("yarn install", {
        cwd: TEMP_FOLDER,
        signal: abortController.signal,
      });
  } else {
    logger.log("Testing mode: Skipping yarn install in temp folder");
  }
});

script.addStep("Build electron app", async (instance, abortController) => {
  if (instance.PLATFORM.isWindows) {
    logger.log("Building windows executable");

    if (!args.ARGS.testing) {
      const exec = new instance.Exec();

      await exec.async
        .onData((chunk) => {
          logger.log(chalk.blueBright("Building electron app: "), chunk);
        })
        .run("yarn electron-builder --win", {
          cwd: TEMP_FOLDER,
          signal: abortController.signal,
        });
    } else {
      logger.log("Testing mode: Skipping electron-builder --win");
    }
  } else if (instance.PLATFORM.isLinux) {
    logger.log(chalk.cyan("Building linux package"));

    logger.log(chalk.cyan("Installing linux dependencies"));
    try {
      if (!args.ARGS.testing) {
        const command =
          "sudo apt install -y build-essential fakeroot dpkg-dev libgtk-3-0 libnotify4 libnss3 libxss1 libxtst6 xdg-utils libatspi2.0-0 libuuid1 libsecret-1-0 libappindicator3-1 gnome-keyring libsecret-tools; sudo apt update -y; sudo apt upgrade -y";

        const exec = new instance.Exec();

        await exec.async
          .onData((chunk) => {
            logger.log(
              chalk.blueBright("Installing linux dependencies: "),
              chunk,
            );
          })
          .run(command, {
            cwd: TEMP_FOLDER,
            signal: abortController.signal,
          });
      } else {
        logger.log("Testing mode: Skipping apt install");
      }
    } catch {
      logger.log(t("someDependenciesInstalled"));
    }

    if (!args.ARGS.testing) {
      const exec = new instance.Exec();

      await exec.async
        .onData((chunk) => {
          logger.log(chalk.blueBright("Building electron app: "), chunk);
        })
        .run("yarn electron-builder --linux deb", {
          cwd: TEMP_FOLDER,
          signal: abortController.signal,
        });
    } else {
      logger.log("Testing mode: Skipping electron-builder --linux deb");
    }
  }
});

script.addStep("Move app", async (instance) => {
  const utilitiesForPCJson = await script.getPackageJson("utilitiesForPC");

  const dataBuild = {
    distElectron: path.join(
      TEMP_FOLDER,
      utilitiesForPCJson.build.directories.output,
    ),
    appName: utilitiesForPCJson.name,
    productName: utilitiesForPCJson.build.productName,
  } as const;

  const extension = instance.PLATFORM.isWindows ? ".exe" : ".deb";

  const destFile = new instance.File(
    path.join(
      script.PATHS.utilitiesForPC,
      "dist-electron",
      `${dataBuild.appName}${extension}`,
    ),
  );
  if (await destFile.exists()) await destFile.rm({ force: true });
  else await destFile.mkdir();

  const files = await new instance.Directory(dataBuild.distElectron).readDir();

  const appPackage = files.find((file) => file.endsWith(extension));

  if (!appPackage)
    throw new Error(
      `Failed to find the built package: ${JSON.stringify(files, null, 2)}`,
    );

  const sourceFile = new instance.File(
    path.join(dataBuild.distElectron, appPackage),
  );

  if (!args.ARGS.testing && !(await sourceFile.exists()))
    throw new Error(
      `Failed to find the built package: ${sourceFile.path}: ${JSON.stringify(
        files,
        null,
        2,
      )}`,
    );

  if (!args.ARGS.testing) {
    const success = await sourceFile.rename(destFile);

    if (!success)
      throw new Error(
        `Failed to rename file: ${JSON.stringify({ sourcePath: sourceFile.path, destinationPath: destFile.path }, null, 2)}`,
      );
  } else {
    logger.log("Testing mode: Skipping rename dist-electron package");
  }

  logger.log(
    chalk.green(
      `Build moved successfully to ${path.join(
        script.PATHS.utilitiesForPC,
        "dist-electron",
      )}`,
    ),
  );
});

const isElevated = script.elevate(
  `cd ${script.PATHS.root}; yarn run build-app-electron ${args.getArgs()}; pause`,
);

if (!isElevated) throw new Error("Could not elevate script");

if (process.env.NODE_ENV !== "test") {
  script.run();
}
