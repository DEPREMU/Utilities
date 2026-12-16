import path from "node:path";
import { args } from "../arguments";
import { Script } from "../common";
import { Logger } from "@commonSrc/serverOrElectron";

const script = new Script();

const logger = new Logger("drizzle-orm");

if (args.ARGS["drizzle-kit"] === "generate") {
  script.addStep("Generate tables", async () => {
    const dir = new script.Directory(script.PATHS.app);

    const files = await dir.readDir(true);

    const configs = files
      .filter((f) => f.endsWith("drizzle.config.ts"))
      .map((f) => path.join(script.PATHS.app, f));

    logger.log("Config files:", configs);

    for (const config of configs) {
      const exec = new script.Exec();

      const file = new script.File(config);

      if (!(await file.exists())) {
        logger.log("Config file not found in the path:", file.path);
        continue;
      }

      await exec.async
        .onData((chunk) => {
          logger.log(chunk);
        })
        .onErrorData((chunk) => {
          logger.error(chunk);
        })
        .run(`drizzle-kit generate --config "${file.path}"`, {
          cwd: path.dirname(file.path),
          signal: script.signal,
        });
    }
  });
}

script.run();
