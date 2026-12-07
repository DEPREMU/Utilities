import {
  checkRateLimit,
  clearLinkAttempts,
  checkLinkAttemptLimit,
  recordFailedLinkAttempt,
} from "./rateLimiter";
import chalk from "chalk";
import crypto from "crypto";
import { Logger } from "@common";
import { prisma } from "@/database";
import { WhatsAppLinkTokenResult } from "@types";

const logger = new Logger("WhatsAppLinkManager");

const TOKEN_EXPIRATION_SECONDS = 600;

/**
 * Generates an active 10-character linking code for a user account.
 *
 * @param userId - Unique identifier of the user account
 * @returns Promise resolving to WhatsAppLinkTokenResult
 */
export const generateLinkToken = async (
  userId: string,
): Promise<WhatsAppLinkTokenResult> => {
  const existingLink = await prisma.whatsAppAccountLink.findFirst({
    where: { userId },
  });

  if (existingLink) {
    throw new Error("User already has an active linked WhatsApp phone number.");
  }

  await prisma.whatsAppLinkToken.deleteMany({
    where: { userId, usedAt: null },
  });

  const code = crypto.randomBytes(5).toString("hex").toUpperCase();
  const expiresAt = new Date(Date.now() + TOKEN_EXPIRATION_SECONDS * 1000);

  await prisma.whatsAppLinkToken.create({
    data: { code, userId, expiresAt },
  });

  logger.log(chalk.cyan(`Generated WhatsApp link code for user ${userId}`));

  return {
    code,
    expiresAt: expiresAt.toISOString(),
    expiresInSeconds: TOKEN_EXPIRATION_SECONDS,
    instructions: {
      en: `Send '/link ${code}' to the Utilities WhatsApp bot to link your account.`,
      es: `Envía '/link ${code}' al bot de WhatsApp de Utilities para vincular tu cuenta.`,
    },
  };
};

/**
 * Redeems an unexpired linking token and associates the WhatsApp phone with the user.
 *
 * @param code - Linking code supplied by the user
 * @param whatsappId - WhatsApp contact identifier
 * @param phoneNumber - Formatted telephone number
 * @returns Promise resolving to redemption outcome
 */
export const redeemLinkToken = async (
  code: string,
  whatsappId: string,
  phoneNumber: string,
): Promise<{ success: boolean; userId?: string; error?: string }> => {
  const normalizedCode = code.trim().toUpperCase();

  if (
    !(await checkRateLimit(whatsappId)) ||
    !(await checkLinkAttemptLimit(whatsappId))
  ) {
    return { success: false, error: "too_many_requests" };
  }

  const now = new Date();
  const token = await prisma.whatsAppLinkToken.findFirst({
    where: {
      code: normalizedCode,
      usedAt: null,
      expiresAt: { gt: now },
    },
  });

  if (!token) {
    await recordFailedLinkAttempt(whatsappId);
    return { success: false, error: "invalid_or_expired" };
  }

  const redeemed = await prisma.$transaction(async (tx) => {
    const claimResult = await tx.whatsAppLinkToken.updateMany({
      data: { usedAt: new Date() },
      where: {
        id: token.id,
        usedAt: null,
        expiresAt: { gt: new Date() },
      },
    });

    if (claimResult.count !== 1) return false;

    const userId = token.userId;
    const verifiedAt = new Date();

    await tx.whatsAppAccountLink.upsert({
      where: { whatsappId },
      update: { userId, verifiedAt, phoneNumber },
      create: { userId, whatsappId, verifiedAt, phoneNumber },
    });

    return true;
  });

  if (!redeemed) {
    await recordFailedLinkAttempt(whatsappId);
    return { success: false, error: "invalid_or_expired" };
  }

  await clearLinkAttempts(whatsappId);

  logger.log(
    chalk.green(
      `Linked WhatsApp contact ${logger.secret(whatsappId)} to user ${logger.secret(token.userId)}`,
    ),
  );

  import("./quotaMiddleware")
    .then(({ notifyUserQuotaUpdate }) => {
      notifyUserQuotaUpdate(token.userId);
    })
    .catch(() => {});

  return { success: true, userId: token.userId };
};

/**
 * Permanently removes all linked WhatsApp records for a given user.
 *
 * @param userId - Unique identifier of the user
 * @returns Promise resolving to true if any link was removed
 */
export const unlinkWhatsAppAccount = async (
  userId: string,
): Promise<boolean> => {
  const result = await prisma.whatsAppAccountLink.deleteMany({
    where: { userId },
  });
  logger.log(
    chalk.yellow(
      `Unlinked WhatsApp accounts for user ${userId} (deleted: ${result.count})`,
    ),
  );

  import("./quotaMiddleware")
    .then(({ notifyUserQuotaUpdate }) => {
      notifyUserQuotaUpdate(userId);
    })
    .catch(() => {});

  return result.count > 0;
};

/**
 * Retrieves the account link for a specific WhatsApp JID.
 *
 * @param whatsappId - WhatsApp identifier
 * @returns Promise resolving to link record or null
 */
export const getLinkedAccountByWhatsAppId = async (whatsappId: string) => {
  return await prisma.whatsAppAccountLink.findUnique({
    where: { whatsappId },
  });
};

/**
 * Retrieves the account link for a specific application user ID.
 *
 * @param userId - Application user ID
 * @returns Promise resolving to link record or null
 */
export const getLinkedAccountByUserId = async (userId: string) => {
  return await prisma.whatsAppAccountLink.findFirst({
    where: { userId },
  });
};
