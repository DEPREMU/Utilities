import fs from "fs";
import path from "path";
import { getAllPathsSync } from "../../common/serverOrElectron/fs.ts";

const { scripts: scriptsPath } = getAllPathsSync();

const tsconfigPath = path.join(scriptsPath, "tsconfig.json");
if (!fs.existsSync(tsconfigPath))
  throw new Error(`File does not exist: ${tsconfigPath}`);

export const TSX = `tsx --tsconfig ${tsconfigPath}` as const;

export const COMMANDS = {
  //? Root commands
  clean: "scripts/root-commands.ts --action=clean",
  "clean:all": "scripts/root-commands.ts --action=clean-all",
  app: "scripts/root-commands.ts --action=app",
  "type-check": "scripts/root-commands.ts --action=type-check",
  "build-web": "scripts/root-commands.ts --action=build-web",
  "app-compile-check": "scripts/root-commands.ts --action=compile-check",
  "app-test-android": "scripts/root-commands.ts --action=test-android",
  "app-check-android": "scripts/root-commands.ts --action=check-android",
  knip: "scripts/root-commands.ts --action=knip",

  //? App
  "app-prebuild-android": "scripts/app/app-prebuild.ts",
  "app-build-dev-android": "scripts/app/app-build-dev-android.ts",
  "build-dev-android-docker": "scripts/app/build-dev-android-docker.ts",
  "db-generate": "scripts/app/drizzle-orm.ts --drizzle-kit=generate",

  //? Docker
  "docker-compose": "scripts/docker-compose.ts",
  "docker-app-test": "scripts/docker/run-android-docker.ts --mode=test-android",
  "docker-app-check":
    "scripts/docker/run-android-docker.ts --mode=check-android",
  "docker-app-compile-check":
    "scripts/docker/run-android-docker.ts --mode=compile-check",

  //? Utilities for PC
  "build-app-electron": "scripts/UtilitiesForPC/build-app-electron.ts",
  "build-web-app-electron": "scripts/UtilitiesForPC/build-web-app-electron.ts",
  "build-resources-electron":
    "scripts/UtilitiesForPC/build-resources-electron.ts",
  "start-electron": "scripts/UtilitiesForPC/start-electron.ts",

  //? Frontend
  "dev-frontend": "scripts/root-commands.ts --action=dev-frontend",
  "build-frontend": "scripts/root-commands.ts --action=build-frontend",
  "build-clipboard-frontend":
    "scripts/root-commands.ts --action=build-clipboard-frontend",
  "dev-clipboard-frontend":
    "scripts/root-commands.ts --action=dev-clipboard-frontend",

  //? Other commands
  "update-assets": "scripts/update.ts",
  "build-upload-electron": "scripts/UtilitiesForPC/build-upload-electron.ts",
  "build-upload-android": "scripts/app/build-upload-android.ts",
  "build-autocomplete-dict": "scripts/app/build-autocomplete-dict.ts",
  "check-version-ci": "scripts/check-version-ci.ts",
  "pull-repo": "scripts/pull-repo.ts",
} as const;
