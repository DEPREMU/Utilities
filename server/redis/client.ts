import chalk from "chalk";
import { Redis } from "ioredis";
import { Logger } from "@common";
import { getEnvValue } from "../env";

const logger = new Logger("Redis");
let redisInstance: Redis | null = null;

/**
 * Gets or initializes the shared Redis client singleton.
 *
 * @returns {Redis} The active Redis client instance
 */
export const getRedisClient = (): Redis => {
  if (redisInstance) return redisInstance;

  const redisUrl = getEnvValue("REDIS_URL");
  if (!redisUrl) throw new Error("REDIS_URL is required");

  redisInstance = new Redis(redisUrl, {
    retryStrategy: (times) => Math.min(times * 100, 3000),
    enableReadyCheck: false,
    maxRetriesPerRequest: null,
  });

  redisInstance.on("connect", () => {
    logger.log(chalk.green("Redis connected successfully"));
  });

  redisInstance.on("error", (error) => {
    logger.error(chalk.red("Redis connection error:"), error);
  });

  return redisInstance;
};

/**
 * Closes the active Redis client connection if open.
 *
 * @returns {Promise<void>} Resolves when connection is closed
 */
export const closeRedisConnection = async (): Promise<void> => {
  if (!redisInstance) return;

  try {
    await redisInstance.quit();
  } catch {
    redisInstance.disconnect();
  } finally {
    redisInstance = null;
  }
};
