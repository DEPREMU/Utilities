import chalk from "chalk";
import { Prisma } from "@/generated/prisma";
import { prisma } from "@/database";
import { ResponseDoQuery } from "@types";
import { Logger, REPLACERS, STATUS_RESPONSE, getHandlerPost } from "@common";

const logger = new Logger("DevPost");

export const handleExecuteQuery = getHandlerPost(
  "/dev",
  "/executeQuery",
  async ({ body }, sendResponse, { req }) => {
    if (!REPLACERS.isDev) {
      sendResponse(STATUS_RESPONSE.FORBIDDEN, {
        success: false,
        error: "Not available",
      });
      return;
    }

    const userId = req.user.token.data.userId;
    if (!userId) {
      sendResponse(STATUS_RESPONSE.UNAUTHORIZED, {
        error: "Authentication required",
        success: false,
      });
      return;
    }

    const userConfig = await prisma.userConfig.findUnique({
      where: { userId },
      select: { hasAdmin: true },
    });

    if (!userConfig?.hasAdmin) {
      sendResponse(STATUS_RESPONSE.FORBIDDEN, {
        error: "Administrative privileges required",
        success: false,
      });
      return;
    }

    try {
      const { value: query, showFields = false } = body;

      try {
        const result: Record<string, unknown> = await prisma.$queryRaw(
          Prisma.raw(query),
        );
        const data: ResponseDoQuery["result"] = {
          rowCount: typeof result.rowCount === "number" ? result.rowCount : 0,
          rows: Array.isArray(result.rows) ? result.rows : [],
          command: query,
          fields:
            showFields && Array.isArray(result.fields)
              ? result.fields
              : undefined,
        };

        sendResponse(STATUS_RESPONSE.SUCCESS, {
          success: true,
          result: data,
        });
      } catch (error) {
        logger.error(chalk.red("Error executing query:"), error);
        sendResponse(STATUS_RESPONSE.INTERNAL_SERVER_ERROR, {
          success: false,
          error: `Error executing query: ${
            error instanceof Error ? error.message : String(error)
          }`,
        });
      }
    } catch (error) {
      logger.error(chalk.red("Error connecting to database:"), error);
      sendResponse(STATUS_RESPONSE.INTERNAL_SERVER_ERROR, {
        success: false,
        error: `Error connecting to database: ${
          error instanceof Error ? error.message : String(error)
        }`,
      });
    }
  },
);
