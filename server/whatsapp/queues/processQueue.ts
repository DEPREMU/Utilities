import fs from "fs/promises";
import chalk from "chalk";
import { Logger } from "@common";
import { prisma } from "@/database";
import { getBotMessage } from "../language";
import { getRedisClient } from "../../redis/client";
import { Queue, Worker, Job } from "bullmq";
import { convertToSticker } from "@commonSrc/serverOrElectron/whatsapp/converter";
import { enqueueWhatsAppDeliveryJob } from "./deliveryQueue";
import { WhatsAppStickerProcessJobData } from "@types";
import { deleteTempFile, saveTempMedia } from "../tempMedia";

const logger = new Logger("WhatsAppProcessQueue");

const PROCESS_QUEUE_NAME = "whatsapp-sticker-process";

let processQueue: Queue<WhatsAppStickerProcessJobData> | null = null;
let processWorker: Worker<WhatsAppStickerProcessJobData> | null = null;

export interface GatewayErrorSender {
  sendTextMessage: (
    recipientId: string,
    text: string,
    quotedMessageId?: string,
  ) => Promise<boolean>;
}

let activeErrorSender: GatewayErrorSender | null = null;

export const setProcessErrorSender = (
  sender: GatewayErrorSender | null,
): void => {
  activeErrorSender = sender;
};

export const getProcessQueue = (): Queue<WhatsAppStickerProcessJobData> => {
  if (processQueue) {
    return processQueue;
  }

  const redisConnection = getRedisClient();

  processQueue = new Queue<WhatsAppStickerProcessJobData>(PROCESS_QUEUE_NAME, {
    connection: redisConnection,
    defaultJobOptions: {
      backoff: { type: "exponential", delay: 1500 },
      attempts: 2,
      removeOnFail: { age: 86400, count: 500 },
      removeOnComplete: { age: 3600, count: 200 },
    },
  });

  return processQueue;
};

export const enqueueWhatsAppProcessJob = async (
  data: WhatsAppStickerProcessJobData,
): Promise<Job<WhatsAppStickerProcessJobData>> => {
  const queue = getProcessQueue();
  const safeJobId = `process-${data.messageId.replace(/[^a-zA-Z0-9_-]/g, "_")}`;
  const job = await queue.add("process-sticker", data, { jobId: safeJobId });
  logger.log(
    chalk.cyan(
      `Sticker conversion job enqueued for ${data.senderId} (job id: ${job.id}, animated: ${data.isAnimated})`,
    ),
  );
  return job;
};

const processStickerJob = async (
  job: Job<WhatsAppStickerProcessJobData>,
): Promise<void> => {
  const {
    lang,
    jobId,
    options,
    senderId,
    isLinked,
    messageId,
    enqueuedAt,
    isAnimated,
    tempInputPath,
  } = job.data;

  const isFinalAttempt = job.attemptsMade + 1 >= (job.opts.attempts ?? 1);

  let inputBuffer: Buffer;
  try {
    inputBuffer = await fs.readFile(tempInputPath);
  } catch (error) {
    logger.error(
      chalk.red(`Failed to read input media at ${tempInputPath}:`),
      error,
    );
    if (isFinalAttempt) await deleteTempFile(tempInputPath);

    throw error;
  }

  let tempStickerPath: string | null = null;

  try {
    const finalWebp = await convertToSticker(inputBuffer, {
      isAnimated,
      emojis: options.emojis,
      quality: options.quality,
      packName: options.packName,
      authorName: options.authorName,
    });

    tempStickerPath = await saveTempMedia(finalWebp, "webp");

    await enqueueWhatsAppDeliveryJob({
      lang,
      jobId,
      isLinked,
      messageId,
      isAnimated,
      enqueuedAt,
      tempStickerPath,
      recipientId: senderId,
      processingDurationMs: Date.now() - enqueuedAt,
    });

    await deleteTempFile(tempInputPath);
  } catch (error) {
    logger.error(
      chalk.red(`Sticker conversion failed for ${senderId} (job: ${jobId}):`),
      error,
    );

    if (tempStickerPath) await deleteTempFile(tempStickerPath);

    if (isFinalAttempt) {
      await deleteTempFile(tempInputPath);

      try {
        await prisma.whatsAppJobAudit.create({
          data: {
            senderId,
            isLinked,
            isAnimated,
            status: "FAILED",
            errorCode: "CONVERSION_FAILED",
            durationMs: Date.now() - enqueuedAt,
          },
        });
      } catch (auditError) {
        logger.error("Failed to record WhatsApp job audit:", auditError);
      }

      if (activeErrorSender) {
        const errorMessage = getBotMessage("processingError", lang);
        try {
          await activeErrorSender.sendTextMessage(
            senderId,
            errorMessage,
            messageId,
          );
        } catch (notifyError) {
          logger.error(
            "Failed to send error notification to sender:",
            notifyError,
          );
        }
      }
    }

    throw error;
  }
};

export const startProcessWorker = (
  errorSender?: GatewayErrorSender,
): Worker<WhatsAppStickerProcessJobData> => {
  if (errorSender) setProcessErrorSender(errorSender);

  if (processWorker) return processWorker;

  const redisConnection = getRedisClient();

  processWorker = new Worker<WhatsAppStickerProcessJobData>(
    PROCESS_QUEUE_NAME,
    processStickerJob,
    {
      connection: redisConnection,
      concurrency: 3,
    },
  );

  processWorker.on("failed", (job, error) => {
    logger.error(
      chalk.red(
        `Process job ${job?.id} failed permanently for sender ${job?.data?.senderId}:`,
      ),
      error,
    );
  });

  logger.log(
    chalk.blue(
      "BullMQ WhatsApp Sticker Process Worker initialized (concurrency: 3)",
    ),
  );
  return processWorker;
};

export const closeProcessWorker = async (): Promise<void> => {
  if (!processWorker) return;

  await processWorker.close();
  processWorker = null;
};

export const closeProcessQueue = async (): Promise<void> => {
  if (!processQueue) return;

  await processQueue.close();
  processQueue = null;
};
