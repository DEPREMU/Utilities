import {
  ResponseAuth,
  UsersWebSocketQR,
  LoginWithQRMobile,
  MessageWebSocketQRLogin,
} from "@types";
import chalk from "chalk";
import QRCode from "qrcode";
import { prisma } from "@/database";
import { getStorageData, JWT } from "@/routes/auth/variables";
import { Helper, Logger, Timers } from "@common";
import WebSocket, { WebSocketServer } from "ws";

const logger = new Logger("WebSocketQRLogin");
const usersActive: UsersWebSocketQR = {};

const getQRCode = async (json: LoginWithQRMobile): Promise<string> => {
  try {
    const qrCodeDataURL = await QRCode.toDataURL(JSON.stringify(json));

    return qrCodeDataURL;
  } catch (error) {
    logger.error(chalk.red("Error generating QR code:"), error);
    return "";
  }
};

const sendMessage = async (
  ws: WebSocket,
  message: MessageWebSocketQRLogin<"sentByServer">,
) => {
  if (ws.readyState !== WebSocket.OPEN) return;

  ws.send(JSON.stringify(message));
};

const handleLoginWithQR = async (
  messageByApp: LoginWithQRMobile,
  wsMobile: WebSocket,
) => {
  const messageToMobile: MessageWebSocketQRLogin<"sentByServer"> = {
    type: "status",
    status: "authenticated-web",
  };

  try {
    const { deviceId: deviceIdWeb, token: tokenMobile } = messageByApp;

    const jwt = new JWT({ token: tokenMobile });
    const decoded = jwt.data;

    const tempUser = await prisma.users.findUnique({
      where: {
        userId: decoded.userId,
        userSessions: {
          some: { token: tokenMobile, deviceId: decoded.deviceId },
        },
      },
      select: { email: true },
    });
    if (!tempUser) {
      sendMessage(wsMobile, {
        type: "status",
        status: "error",
      });
      return;
    }

    const wsWeb: WebSocket | undefined = usersActive[deviceIdWeb]?.ws;

    if (wsWeb?.readyState !== WebSocket.OPEN) {
      messageToMobile.status = "error";
      sendMessage(wsMobile, messageToMobile);
      return;
    }
    sendMessage(wsWeb, {
      type: "status",
      status: "authenticating",
    });

    if (!deviceIdWeb) {
      messageToMobile.status = "error";
      sendMessage(wsMobile, messageToMobile);
      return;
    }

    const token = new JWT({
      content: {
        email: decoded.email,
        userId: decoded.userId,
        deviceId: deviceIdWeb,
        notificationToken: "mobile-" + deviceIdWeb,
      },
    });
    const tokenStr = token.token;

    const [user] = await Promise.all([
      prisma.users.findUnique({ where: { userId: decoded.userId } }),
      token.uploadToken(),
    ]);

    const storageValues = await getStorageData(
      decoded.userId,
      messageByApp.rememberMe,
      tokenStr,
    );

    if (!storageValues || !user) {
      messageToMobile.status = "error";
      sendMessage(wsMobile, messageToMobile);
      return;
    }

    const userSafe = Helper.Object.changeType(user, {
      password: "undefined",
      createdAt: "string",
      updatedAt: "string",
    });

    const responseAuth: ResponseAuth<"login"> = {
      storageValues,
      user: userSafe,
      token: tokenStr,
      success: true,
    };

    if (wsWeb && wsWeb.readyState === WebSocket.OPEN) {
      sendMessage(wsWeb, {
        type: "status",
        status: "authenticated",
        response: responseAuth,
      });
      sendMessage(wsMobile, messageToMobile);
      return;
    }

    messageToMobile.status = "error";
    sendMessage(wsMobile, messageToMobile);
    return;
  } catch (error) {
    logger.error(chalk.red("Error handling QR login:"), error);
    messageToMobile.status = "error";
    sendMessage(wsMobile, messageToMobile);
  }
};

const sendQrCode = async (
  rememberMe: MessageWebSocketQRLogin<"sentByApp">["rememberMe"],
  deviceId: string,
  ws: WebSocket,
) => {
  const qrCodeURL = await getQRCode({
    type: "scanned",
    token: "",
    deviceId,
    rememberMe: !!rememberMe,
  });

  usersActive[deviceId].qrCode.dataURL = qrCodeURL;

  sendMessage(ws, {
    type: "qr-code",
    dataURL: qrCodeURL,
  });
};

export const initWebSocketLoginQRCode = () => {
  const ws = new WebSocketServer({ noServer: true });

  ws.on("connection", (socket) => {
    let deviceId: string = "";

    socket.on("message", async (message) => {
      try {
        const msg = message.toString();
        const parsedMsg =
          Helper.JSON.parse<MessageWebSocketQRLogin<"sentByApp">>(msg);

        if (!parsedMsg.type) return;

        switch (parsedMsg.type) {
          case "scanned":
            handleLoginWithQR(parsedMsg, socket);
            break;
          case "init-web":
          case "init-mobile":
            {
              logger.log(
                chalk.blue("New WebSocket connection for QR login"),
                logger.secret(parsedMsg.deviceId),
              );
              deviceId = parsedMsg.deviceId;
              if (usersActive[deviceId]) {
                const user = usersActive[deviceId];

                if (user.ws !== socket) {
                  if (user.ws.readyState === WebSocket.OPEN)
                    user.ws.close(1000, "New connection.");
                }

                if (user.qrCode.timeoutId)
                  Timers.clearTimeout(user.qrCode.timeoutId);
              }
              usersActive[deviceId] = {
                ws: socket,
                qrCode: { dataURL: "", timeoutId: null },
              };

              if (parsedMsg.type === "init-web")
                sendQrCode(parsedMsg.rememberMe, deviceId, socket);
            }
            break;
          case "remember-me":
            if (!deviceId) return;
            sendQrCode(parsedMsg.rememberMe, deviceId, socket);
            break;
          default:
            break;
        }
      } catch (error) {
        logger.error(chalk.red("Error processing WebSocket message:"), error);
        socket.close();
      }
    });

    socket.on("close", () => {
      socket.removeAllListeners();

      if (!deviceId) return;

      logger.log(
        chalk.blue("WebSocket connection closed for deviceId:"),
        logger.secret(deviceId),
      );
      const timeoutId = usersActive[deviceId]?.qrCode.timeoutId;
      if (timeoutId) Timers.clearTimeout(timeoutId);

      delete usersActive[deviceId];
    });
  });

  return ws;
};
