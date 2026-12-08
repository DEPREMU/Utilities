import { createDefaultPreset } from "ts-jest";

const tsJestTransformCfg = createDefaultPreset({
  tsconfig: "<rootDir>/tests/tsconfig.json",
}).transform;

/** @type {import("jest").Config} **/
export default {
  testEnvironment: "node",
  testMatch: ["<rootDir>/tests/**/*.test.ts"],
  transform: {
    ...tsJestTransformCfg,
  },
  moduleNameMapper: {
    "^@types$": "<rootDir>/../types/index.d.ts",
    "^@common$": "<rootDir>/../common/both/index.ts",
    "^@commonSrc/(.*)$": "<rootDir>/../common/$1",
    "^@appSrc/(.*)$": "<rootDir>/$1",
    "^@screens/(.*)$": "<rootDir>/src/features/$1",
    "^@/utils/TOP_LEVEL$": "<rootDir>/tests/__mocks__/TOP_LEVEL.js",
    "^@/(.*)$": "<rootDir>/src/$1",
    "^@refs$": "<rootDir>/src/app/refs/",
    "^@utils$": "<rootDir>/src/utils/",
    "^@modules$": "<rootDir>/src/utils/modules/",
    "^@hooks/(.*)$": "<rootDir>/src/hooks/$1",
    "^@assets/(.*)$": "<rootDir>/src/assets/$1",
    "^@context/(.*)$": "<rootDir>/src/context/$1",
    "^@navigation/(.*)$": "<rootDir>/src/app/navigation/$1",
    "^@components/(.*)$": "<rootDir>/src/common/components/$1",
    "^@REPLACERS$": "<rootDir>/../common/both/REPLACERS/REPLACERS.server.ts",
  },
};
