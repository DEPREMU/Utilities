import chalk from "chalk";
import { JWT } from "./variables";
import { prisma } from "@/database";
import { Request, Response, NextFunction } from "express";
import { Logger, sendResponse, STATUS_RESPONSE } from "@common";

const logger = new Logger("AuthMiddlewares");

const createAuthMiddleware =
  (requireDeviceIdMatch: boolean) =>
  async (req: Request, res: Response, next: NextFunction) => {
    const deviceId: string | undefined =
      req.body?.deviceId ?? req.params?.deviceId ?? req.query?.deviceId;

    const response: { error?: string; success: boolean } = {
      success: false,
    };

    try {
      const authHeader = req.headers?.authorization;
      if (!authHeader) {
        response.error = "Authorization header missing";
        return;
      }

      const [scheme, token] = authHeader.split(" ");
      if (scheme !== "Bearer" || !token) {
        response.error = "Invalid authorization format";
        return;
      }

      let tokenInstance: JWT;

      try {
        tokenInstance = new JWT({ token });

        if (requireDeviceIdMatch && tokenInstance.data.deviceId !== deviceId) {
          response.error = "Forbidden request";
          return;
        }
      } catch (error) {
        logger.error(chalk.red("Error verifying JWT token:"), error);
        response.error = "Invalid or expired token";
        return;
      }

      try {
        const user = await prisma.users.findUnique({
          where: {
            userId: tokenInstance.data.userId,
            userSessions: {
              some: {
                token: tokenInstance.token,
                deviceId: tokenInstance.data.deviceId,
              },
            },
          },
          select: { email: true },
        });

        if (!user) {
          response.error = "Invalid or expired token";
          return;
        }
      } catch (error) {
        logger.error(chalk.red("Error finding user: "), error);
        response.error = "Unknown error occurred during authentication";
        return;
      }

      req.user = { token: tokenInstance };
      response.success = true;
      next();
    } catch (err) {
      logger.error(chalk.red("Error in auth middleware:"), err);
      response.error = "Unknown error occurred during authentication";
    } finally {
      if (response.error || !response.success)
        sendResponse(
          res,
          response.error
            ? STATUS_RESPONSE.UNAUTHORIZED
            : STATUS_RESPONSE.SUCCESS,
          response,
        );
    }
  };

export const authMiddleware = createAuthMiddleware(true);
export const authSessionMiddleware = createAuthMiddleware(false);
