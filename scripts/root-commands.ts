import path from "path";
import chalk from "chalk";
import { args } from "./arguments";
import { Script } from "./common";
import { Helper } from "@commonSrc/both";
import { Logger } from "@commonSrc/serverOrElectron/logger";
import { execSync } from "child_process";
import { formatFolder } from "./format-folder";

const script = new Script();
const logger = new Logger("root-commands");

const runGradleTask = async (tasks: string[]): Promise<void> => {
  const envGradle: NodeJS.ProcessEnv = {
    ...process.env,
    BUILD_PROFILE: process.env.BUILD_PROFILE || "development",
  };

  if (!args.ARGS["skip-prebuild-android"]) {
    const prebuildExec = new script.Exec();
    await prebuildExec.async
      .onData((chunk) => {
        logger.log(chalk.magentaBright("Yarn app-prebuild-android: "), chunk);
      })
      .onErrorData((chunk) => {
        logger.error(chalk.red("Yarn app-prebuild-android stderr: "), chunk);
      })
      .run("yarn run app-prebuild-android", {
        env: envGradle,
        cwd: script.PATHS.root,
        signal: script.signal,
      });
  }

  const gradlew = script.PLATFORM.isWindows ? "gradlew.bat" : "./gradlew";
  const gradleExec = new script.Exec();
  await gradleExec.async
    .onData((chunk) => {
      logger.log(chalk.magentaBright("Gradle: "), chunk);
    })
    .onErrorData((chunk) => {
      logger.error(chalk.red("Gradle stderr: "), chunk);
    })
    .run(`${gradlew} ${tasks.join(" ")} --no-daemon --console=plain`, {
      env: envGradle,
      cwd: path.join(script.PATHS.app, "android"),
      signal: script.signal,
    });
};

export const run = async () => {
  const action = args.ARGS.action;
  if (!action) {
    throw new Error(
      "No action specified. Use --action=<action> or -h for help.",
    );
  }

  logger.log(`Running root action: ${action}`);

  switch (action) {
    case "compile-check":
      if (!args.ARGS.testing) {
        await runGradleTask([":app:compileDebugKotlin"]);
      } else {
        logger.log("Testing mode: Skipping compile-check commands");
      }
      break;
    case "test-android":
      if (!args.ARGS.testing) {
        await runGradleTask([":app:testDebugUnitTest"]);
      } else {
        logger.log("Testing mode: Skipping test-android commands");
      }
      break;
    case "check-android":
      if (!args.ARGS.testing) {
        await runGradleTask([
          ":app:compileDebugKotlin",
          ":app:testDebugUnitTest",
        ]);
      } else {
        logger.log("Testing mode: Skipping check-android commands");
      }
      break;
    case "clean":
      await clean();
      break;
    case "clean-all":
      await clean();
      await installAll();
      break;
    case "format-all":
      await formatAll();
      break;
    case "app":
      if (!args.ARGS.testing) {
        const exec = new script.Exec();

        await exec.async
          .onData((chunk) => {
            logger.log(chalk.magentaBright("Yarn expo start: "), chunk);
          })
          .run("yarn expo start -c", {
            env: process.env,
            cwd: script.PATHS.app,
            signal: script.signal,
          });
      } else {
        logger.log("Testing mode: Skipping yarn expo start");
      }
      break;
    case "type-check":
      if (!args.ARGS.testing) {
        const exec = new script.Exec();

        await exec.async
          .onData((chunk) => {
            logger.log(chalk.magentaBright("Type-check: "), chunk);
          })
          .run("yarn run type-check", {
            env: process.env,
            cwd: script.PATHS.app,
            signal: script.signal,
          });
      } else {
        logger.log("Testing mode: Skipping yarn run type-check");
      }
      break;
    case "build-web": {
      const envWeb = {
        ...process.env,
        PLATFORM: "web",
        BUILD_PROFILE: process.env.BUILD_PROFILE || "production",
      };
      if (!args.ARGS.testing) {
        const exec = new script.Exec();

        await exec.async
          .onData((chunk) => {
            logger.log(chalk.magentaBright("Yarn build web: "), chunk);
          })
          .run(
            `yarn expo export -c -p web ${envWeb.BUILD_PROFILE === "production" ? "" : "--dev --no-minify"}`,
            { env: envWeb, cwd: script.PATHS.app, signal: script.signal },
          );
      } else {
        logger.log("Testing mode: Skipping yarn expo export");
      }
      break;
    }
    case "dev-frontend":
    case "dev-clipboard-frontend": {
      if (!args.ARGS.testing) {
        const envWeb = {
          ...process.env,
          TYPE_BUILD:
            action === "dev-clipboard-frontend" ? "clipboard" : "test",
          BUILD_PROFILE: "development",
        };

        const exec = new script.Exec();

        await exec.async
          .onData((chunk) => {
            logger.log(chalk.magentaBright("Yarn dev: "), chunk);
          })
          .run("yarn run dev", {
            env: envWeb,
            cwd: script.PATHS.frontend,
            signal: script.signal,
          });
      } else {
        logger.log("Testing mode: Skipping yarn run dev");
      }
      break;
    }
    case "build-frontend":
    case "build-clipboard-frontend": {
      if (!args.ARGS.testing) {
        const envWeb = {
          ...process.env,
          TYPE_BUILD:
            action === "build-clipboard-frontend" ? "clipboard" : "normal",
          BUILD_PROFILE: process.env.BUILD_PROFILE || "production",
        };
        const exec = new script.Exec();

        await exec.async
          .onData((chunk) => {
            logger.log(chalk.magentaBright("Yarn build: "), chunk);
          })
          .run("yarn run build", {
            env: envWeb,
            cwd: script.PATHS.frontend,
            signal: script.signal,
          });
      } else {
        logger.log("Testing mode: Skipping yarn run build");
      }
      break;
    }
    case "knip":
      {
        if (!args.ARGS.testing) {
          const envKnip = {
            ...process.env,
            PLATFORM: "android",
            TYPE_BUILD: "normal",
            BUILD_PROFILE: process.env.BUILD_PROFILE || "production",
          };

          execSync("yarn knip", {
            env: envKnip,
            cwd: script.PATHS.root,
            stdio: "inherit",
            encoding: "utf-8",
          });
        } else {
          logger.log("Testing mode: Skipping yarn run build");
        }
      }
      break;
    default:
      throw new Error(`Unknown action: ${action}`);
  }
};

const clean = async () => {
  const dirs = [
    "dist",
    "build",
    ".expo",
    "android",
    "yarn.lock",
    "node_modules",
    "dist-electron",
  ];

  const pathsToClean = Object.values(script.PATHS).flatMap((p) =>
    dirs.map((d) => path.join(p, d)),
  );

  logger.log("Cleaning paths...");
  await Helper.Arrays.forEachQueue(3, pathsToClean, async (p) => {
    const dir = new script.Directory(p);
    if (!(await dir.exists())) return;

    // eslint-disable-next-line no-console
    console.log(`Removing ${p}`);
    if (!args.ARGS.testing) {
      await dir.rm({ recursive: true, force: true });
    } else {
      // eslint-disable-next-line no-console
      console.log("Testing mode: Skipping folder removal");
    }
  });

  // eslint-disable-next-line no-console
  console.log("Cleaning yarn cache in app...");
  try {
    if (!args.ARGS.testing) {
      const exec = new script.Exec();

      await exec.async
        .onData((chunk) => {
          // eslint-disable-next-line no-console
          console.log(chalk.magentaBright("Yarn cache clean:"), chunk);
        })
        .run("yarn cache clean", {
          cwd: script.PATHS.root,
          signal: script.signal,
        });
    } else {
      // eslint-disable-next-line no-console
      console.log("Testing mode: Skipping yarn cache clean");
    }
  } catch (e) {
    // eslint-disable-next-line no-console
    console.warn(
      "Failed to clean yarn cache in app, continuing...",
      e instanceof Error ? e.message : e,
    );
  }
};

const installAll = async () => {
  // eslint-disable-next-line no-console
  console.log(`Installing dependencies in ${script.PATHS.root} using yarn...`);

  if (!args.ARGS.testing) {
    const exec = new script.Exec();

    await exec.async
      .onData((chunk) => {
        // eslint-disable-next-line no-console
        console.log(chalk.magentaBright("Yarn install:"), chunk);
      })
      .run("yarn install", {
        cwd: script.PATHS.root,
        signal: script.signal,
      });
  } else {
    // eslint-disable-next-line no-console
    console.log("Testing mode: Skipping yarn install");
  }
};

const formatAll = async () => {
  await formatFolder(script.PATHS.root);
};

if (process.env.NODE_ENV !== "test") {
  run();
}
