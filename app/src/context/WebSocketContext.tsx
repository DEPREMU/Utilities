import {
  ReconnectingWebSocket,
  OptionsReconnectingWS,
} from "@/utils/reconnecting-websocket";
import React, {
  useRef,
  useMemo,
  useEffect,
  useCallback,
  createContext,
} from "react";
import {
  URLS,
  tTyped,
  Helper,
  Logger,
  REPLACERS,
  deviceInfo,
  sessionManager,
  whatsAppEvents,
  EventsDeviceInfo,
  storageManagement,
  notificationsManager,
} from "@utils";
import { modalRef } from "@refs";
import { useLanguage } from "@context/LanguageContext";
import { useUserContext } from "./UserContext";
import { WebSocketMessage } from "@types";

const logger = new Logger("WebSocketContext");

const handleInitSuccessWebSocket = () => {
  const { userData } = sessionManager.getSessionData();
  modalRef.openSnackBar?.(
    tTyped("user.welcomeUser", {
      user: userData?.name || tTyped("user.dearUser"),
    }),
    3000,
    {
      label: tTyped("common.close"),
    },
  );
  logger.log("WebSocket initialized successfully.");
};

interface WebSocketContextType {
  sendMessage: typeof ReconnectingWebSocket.prototype.send;
}

interface WebSocketProviderProps {
  children: React.ReactNode;
}

const WebSocketContext = createContext<WebSocketContextType | undefined>(
  undefined,
);

const OPTIONS_RECONNECT_WS: OptionsReconnectingWS = {
  pingPong: {
    expectedMessage: JSON.stringify({ type: "ping" }),
    expectedResponse: JSON.stringify({ type: "pong" }),
  },
  messagesAfterOpen: [
    () => {
      const language = storageManagement.get("LANGUAGE");
      const deviceId = storageManagement.get("DEVICE_ID");
      const { userData, sessionToken } = sessionManager.getSessionData();

      const msg: WebSocketMessage<"sentByApp"> = {
        type: "init",
        token: sessionToken || "",
        userId: userData?.userId || "",
        deviceId,
        language,
      };
      return JSON.stringify(msg);
    },
  ],
  startClosed: true,
};

export const WebSocketProvider: React.FC<WebSocketProviderProps> = ({
  children,
}) => {
  const { language } = useLanguage();
  const { isLoggedIn } = useUserContext();

  const socketRef = useRef<ReconnectingWebSocket>(null as never);

  const sendMessage = useCallback<typeof socketRef.current.send>(
    async (...args) => {
      const currentSocket = socketRef.current;

      currentSocket.send(...args);
    },
    [],
  );

  useEffect(() => {
    socketRef.current = new ReconnectingWebSocket(
      URLS.ws,
      OPTIONS_RECONNECT_WS,
    );

    const isBackgroundListener = deviceInfo.addEventListener(
      EventsDeviceInfo.isBackgroundChange,
      (isBackground) => {
        if (REPLACERS.isWeb) return;

        socketRef.current.shouldReconnect =
          !isBackground &&
          deviceInfo.hasInternet &&
          sessionManager.getSessionData().isLoggedIn;
      },
    );
    const sessionListener = sessionManager.addEventListener("login", (err) => {
      if (err) return;

      socketRef.current.reconnect();
    });

    socketRef.current.onOpen = async () => {
      logger.log("WebSocket connection opened successfully");
    };

    socketRef.current.onMessage = async (event) => {
      try {
        const parsedMessage: WebSocketMessage<"sentByServer"> | null =
          Helper.JSON.parseData(event.data.toString());
        if (!parsedMessage) return;
        logger.log("Message from server:", parsedMessage);

        if (!parsedMessage.type) {
          logger.error("Received message without type:", parsedMessage);
          return;
        }

        switch (parsedMessage.type) {
          case "init-success":
            handleInitSuccessWebSocket();
            break;
          case "not-user-id":
            logger.error("No user ID provided:", parsedMessage.message);
            break;
          case "notification":
            await notificationsManager.sendNotification(
              parsedMessage.notification,
            );
            break;
          case "ping":
            sendMessage(JSON.stringify({ type: "pong" }));
            break;
          case "whatsapp-quota-update":
            whatsAppEvents.emitQuotaUpdate({
              resetAt: parsedMessage.resetAt,
              isLinked: parsedMessage.isLinked,
              dailyQuota: parsedMessage.dailyQuota,
              consumedToday: parsedMessage.consumedToday,
              resetInSeconds: 0,
              remainingToday: parsedMessage.remainingToday,
              linkedPhoneNumber: parsedMessage.linkedPhoneNumber,
            });
            break;
          default:
            logger.log("Unknown message type:", parsedMessage);
            break;
        }
      } catch (error) {
        logger.error("Error processing WebSocket message:", error);
      }
    };

    socketRef.current.onError = (error) => {
      logger.error("WebSocket error:", error.message);
    };

    socketRef.current.onClose = (event) => {
      logger.log("WebSocket connection closed:", event.reason, event.code);
    };

    const socket = socketRef.current;

    return () => {
      socket.close();
      sessionListener.remove();
      isBackgroundListener.remove();
    };
  }, [sendMessage]);

  useEffect(() => {
    if (!socketRef.current.isConnected) return;

    sendMessage(
      JSON.stringify({
        type: "language-change",
        language,
      }),
    );
  }, [language, sendMessage]);

  useEffect(() => {
    socketRef.current.shouldReconnect = isLoggedIn;
  }, [isLoggedIn]);

  const value = useMemo<WebSocketContextType>(
    () => ({
      sendMessage,
    }),
    [sendMessage],
  );

  return (
    <WebSocketContext.Provider value={value}>
      {children}
    </WebSocketContext.Provider>
  );
};

/*
export const useWebSocket = () => {
  const context = useContext(WebSocketContext);
  if (!context) {
    throw new Error("useWebSocket must be used within a WebSocketProvider");
  }
  return context;
};
*/
