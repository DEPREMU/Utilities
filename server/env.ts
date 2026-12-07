import dotenv from "dotenv";
import { Env } from "@types";
import { REPLACERS, ExecuteOnce, Logger, Helper } from "@common";

const logger = new Logger("Env");

dotenv.config({ path: "../.env" });

const envTranslated = ExecuteOnce.execute("env-init", undefined, () => {
  const REQUIRED_VARS: Record<keyof Env, boolean> = {
    SMTP_HOST: true,
    SMTP_PORT: true,
    SMTP_USER: true,
    SMTP_PASSWORD: true,

    DATABASE_URL: true,
    DB_ENCRYPTION_PASS: true,

    JWT_SECRET: true,
    ADMIN_EMAIL: true,
    UPLOAD_TOKEN: REPLACERS.isProduction,
    ADMIN_PASSWORD: true,

    DEEPL_TRANSLATOR_API: true,
    FIREBASE_SERVICE_ACCOUNT: true,

    IV: true,
    SECRET_KEY_TO_ENCRYPTION: true,

    REDIS_URL: true,

    WS_URL: false,
    __DEV__: false,
    API_URL: false,
    USE_HTTPS: false,
    TYPE_BUILD: false,
    BUILD_PROFILE: false,
    REDIS_PASSWORD: false,
  };

  const missing = Helper.Object.entries(REQUIRED_VARS).filter(
    ([k]) => !(k in process.env) || !process.env[k],
  );
  if (missing.find(([, required]) => required))
    throw new Error(
      `Missing environment variables: ${missing
        .filter(([, required]) => required)
        .sort((a, b) => a.length - b.length)
        .map(([k]) => `"${k}"`)
        .join(", ")}.`,
    );

  if (missing.find(([, required]) => !required)) {
    logger.warn(
      `Missing environment variables: ${missing
        .filter(([, required]) => !required)
        .sort((a, b) => a.length - b.length)
        .map(([k]) => `"${k}"`)
        .join(", ")}. Default values are used where applicable.`,
    );
  }

  const iv = process.env.IV;

  if (!iv || iv.length !== 16)
    throw new Error(
      `IV must be a valid 16-byte hex string. "${iv}" ${iv?.length}`,
    );

  const env: Env = {
    __DEV__: "",
    BUILD_PROFILE: "",

    WS_URL: process.env.WS_URL || "ws://localhost:3000/",
    API_URL: process.env.API_URL || "http://localhost:3000/api",
    USE_HTTPS: process.env.USE_HTTPS || "false",
    REDIS_URL: process.env.REDIS_URL || "redis://localhost:6379",
    TYPE_BUILD: (process.env.TYPE_BUILD as Env["TYPE_BUILD"]) || "normal",

    IV: process.env.IV as string,
    SMTP_HOST: process.env.SMTP_HOST as string,
    SMTP_PORT: process.env.SMTP_PORT as string,
    SMTP_USER: process.env.SMTP_USER as string,
    JWT_SECRET: process.env.JWT_SECRET as string,
    ADMIN_EMAIL: process.env.ADMIN_EMAIL as string,
    UPLOAD_TOKEN: process.env.UPLOAD_TOKEN as string,
    DATABASE_URL: process.env.DATABASE_URL as string,
    SMTP_PASSWORD: process.env.SMTP_PASSWORD,
    ADMIN_PASSWORD: process.env.ADMIN_PASSWORD as string,
    DB_ENCRYPTION_PASS: process.env.DB_ENCRYPTION_PASS as string,
    DEEPL_TRANSLATOR_API: process.env.DEEPL_TRANSLATOR_API as string,
    FIREBASE_SERVICE_ACCOUNT: process.env.FIREBASE_SERVICE_ACCOUNT as string,
    SECRET_KEY_TO_ENCRYPTION: process.env.SECRET_KEY_TO_ENCRYPTION as string,
  };

  const trueArray = new Set(["true", "1", "yes", "on"]);

  const envTranslated: Env<true> = {
    IV: env.IV,
    WS_URL: env.WS_URL,
    API_URL: env.API_URL,
    __DEV__: REPLACERS.isDev,
    USE_HTTPS: trueArray.has(env.USE_HTTPS),
    REDIS_URL: env.REDIS_URL,
    SMTP_HOST: env.SMTP_HOST,
    SMTP_PORT: Number(env.SMTP_PORT),
    SMTP_USER: env.SMTP_USER,
    JWT_SECRET: env.JWT_SECRET,
    TYPE_BUILD: env.TYPE_BUILD,
    ADMIN_EMAIL: env.ADMIN_EMAIL,
    UPLOAD_TOKEN: env.UPLOAD_TOKEN,
    DATABASE_URL: env.DATABASE_URL,
    SMTP_PASSWORD: env.SMTP_PASSWORD,
    BUILD_PROFILE: env.BUILD_PROFILE,
    ADMIN_PASSWORD: env.ADMIN_PASSWORD,
    DB_ENCRYPTION_PASS: env.DB_ENCRYPTION_PASS,
    DEEPL_TRANSLATOR_API: env.DEEPL_TRANSLATOR_API,
    FIREBASE_SERVICE_ACCOUNT: env.FIREBASE_SERVICE_ACCOUNT,
    SECRET_KEY_TO_ENCRYPTION: env.SECRET_KEY_TO_ENCRYPTION,
  };

  return envTranslated;
});

export const getEnvValue = <T extends keyof Env<true>>(key: T): Env<true>[T] =>
  envTranslated[key];
