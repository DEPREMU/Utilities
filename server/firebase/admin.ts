import chalk from "chalk";
import { prisma } from "@/database";
import { getEnvValue } from "../env";
import { getMessaging } from "firebase-admin/messaging";
import admin, { App, cert } from "firebase-admin";
import { Logger, REPLACERS } from "@common";
import { ScreensAvailable, ChannelsId } from "@types";

const logger = new Logger("FirebaseAdmin");

let errorsThrown = 0;
let firebaseApp: App | null = null;

const initializeFirebaseAdmin = () => {
  if (firebaseApp) return firebaseApp;

  try {
    const serviceAccount = JSON.parse(getEnvValue("FIREBASE_SERVICE_ACCOUNT"));

    firebaseApp = admin.initializeApp({
      credential: cert(serviceAccount),
    });

    logger.log(chalk.green("Firebase Admin SDK initialized successfully."));
    return firebaseApp;
  } catch (error) {
    logger.error(chalk.red("Error initializing Firebase Admin SDK:"), error);
    errorsThrown++;
    throw error;
  }
};

const getFirebaseAdmin = () => {
  return firebaseApp || initializeFirebaseAdmin();
};

export const sendFCMNotification = async (
  tokens: string[],
  notification: {
    body: string;
    title: string;
    imageUrl?: string;
  },
  channelId: ChannelsId,
  data?: { screen: ScreensAvailable } & Record<string, string>,
) => {
  if (REPLACERS.isDev) return;
  if (errorsThrown >= 10) return;

  try {
    const messaging = getMessaging(getFirebaseAdmin());
    tokens = tokens.filter(
      (token) =>
        token &&
        token.trim() !== "" &&
        token.slice(0, 3).toLowerCase() !== "web",
    );
    if (tokens.length === 0) {
      logger.log(chalk.yellow("No valid tokens to send notifications."));
      return;
    }

    const imageUrl =
      typeof data?.image === "string" ? data.image : notification.imageUrl;

    const response = await messaging.sendEachForMulticast({
      data,
      notification,
      fids: tokens,
      android: { notification: { imageUrl, channelId } },
      apns: {
        payload: { aps: { sound: "default", badge: 1 } },
        fcmOptions: { imageUrl },
      },
    });

    logger.log(
      chalk.green(
        `Notifications sent: ${response.successCount}/${tokens.length}`,
      ),
    );

    if (response.failureCount > 0) {
      logger.error(chalk.red(`Failures: ${response.failureCount}`));

      const invalidTokens = response.responses
        .map((r, idx) => {
          const code = r.error?.code;
          if (!code) return;

          if (
            code === "messaging/invalid-registration-token" ||
            code === "messaging/registration-token-not-registered"
          )
            return tokens[idx];
        })
        .filter((token): token is string => !!token);

      const { count } = await prisma.pushTokens.deleteMany({
        where: { token: { in: invalidTokens } },
      });

      logger.error(
        chalk.red(`Deleted ${count}/${invalidTokens.length} tokens`),
      );
    }

    return response;
  } catch (error) {
    logger.error(chalk.red("Error sending FCM notification:"), error);
  }
};
