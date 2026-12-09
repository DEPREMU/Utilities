import React, {
  useRef,
  useMemo,
  useState,
  useEffect,
  createContext,
} from "react";
import {
  Logger,
  navigation,
  Validations,
  sessionManager,
  saveStorageData,
  forgotPasswordWithEmail as authForgotPassword,
} from "@utils";
import { ResponseAuth } from "@types";
import { useNotesStore } from "@screens/Notes/services/zustand";

const logger = new Logger("UserContext");

type DataRef = {
  isLoggedIn: boolean;
  loginWithQR: (response: ResponseAuth<"login">) => Promise<void>;
  forgotPassword: (
    email: string,
    callback?: (success: boolean, error?: string) => void,
  ) => Promise<void>;
};

interface UserContextType {
  dataRef: React.RefObject<DataRef>;
  loggingIn: boolean;
  isLoggedIn: boolean;
  setLoggingIn: React.Dispatch<React.SetStateAction<boolean>>;
}

interface UserProviderProps {
  children: React.ReactNode;
}

const UserContext = createContext<UserContextType | undefined>(undefined);

export const UserProvider: React.FC<UserProviderProps> = ({ children }) => {
  const [loggingIn, setLoggingIn] = useState<boolean>(
    sessionManager.getSessionData().isLoggingIn,
  );
  const [isLoggedIn, setIsLoggedIn] = useState<boolean>(
    sessionManager.getSessionData().isLoggedIn,
  );

  const dataRef = useRef<DataRef>({
    isLoggedIn,

    loginWithQR: async (response) => {
      if (!response.success || !response.user || !response.token) {
        logger.error("Invalid QR login response");
        return;
      }
      logger.log("Logging in user with QR successfully:", response.user.email);

      setIsLoggedIn(true);
      await saveStorageData(response.storageValues);
      logger.log("User logged in with QR successfully:", response.user.email);
      navigation.replace("Home");
      void sessionManager.refreshSession();
    },
    forgotPassword: async (
      email: string,
      callback?: (success: boolean, error?: string) => void,
    ) => {
      if (!Validations.isValidEmail(email)) {
        callback?.(false, "Invalid email format");
        return;
      }

      try {
        setLoggingIn(true);
        const { success, error } = await authForgotPassword(email);

        if (!success || error) {
          logger.error("Forgot password error:", error);
          callback?.(false, error);
          return;
        }

        callback?.(true);
      } catch (error) {
        logger.error("Unexpected forgot password error:", error);
        callback?.(false, error as string);
      } finally {
        setLoggingIn(false);
      }
    },
  });

  useEffect(() => {
    const checkInitialSession = async () => {
      const { isLoggedIn: loggedIn } = sessionManager.getSessionData();
      setIsLoggedIn(loggedIn);
      if (loggedIn) useNotesStore.getState().handleSessionLogin();
      else useNotesStore.getState().handleSessionLogout();
    };

    checkInitialSession();

    const sessionRefreshedListener = sessionManager.addEventListener(
      "sessionRefreshed",
      (err) => {
        setLoggingIn(false);
        if (err) {
          setIsLoggedIn(false);
          useNotesStore.getState().handleSessionLogout();
          return;
        }

        const { isLoggedIn: refreshedLoggedIn } =
          sessionManager.getSessionData();
        setIsLoggedIn(refreshedLoggedIn);
        if (refreshedLoggedIn) useNotesStore.getState().handleSessionLogin();
        else useNotesStore.getState().handleSessionLogout();
      },
    );

    const logoutListener = sessionManager.addEventListener("logout", () => {
      setIsLoggedIn(false);
      useNotesStore.getState().handleSessionLogout();
    });

    const refreshingSessionListener = sessionManager.addEventListener(
      "refreshingSession",
      () => {
        setLoggingIn(true);
      },
    );

    const loginListener = sessionManager.addEventListener("login", (err) => {
      if (err) return;

      const loggedIn = sessionManager.getSessionData().isLoggedIn;
      setIsLoggedIn(loggedIn);

      if (loggedIn) useNotesStore.getState().handleSessionLogin();
    });

    return () => {
      loginListener.remove();
      logoutListener.remove();
      sessionRefreshedListener.remove();
      refreshingSessionListener.remove();
    };
  }, []);

  const value: UserContextType = useMemo(
    () => ({
      dataRef,
      loggingIn,
      isLoggedIn,
      setLoggingIn,
    }),
    [loggingIn, isLoggedIn],
  );

  return <UserContext.Provider value={value}>{children}</UserContext.Provider>;
};

export const useUserContext = (): UserContextType => {
  const context = React.useContext(UserContext);

  if (!context) {
    throw new Error("useUserContext must be used within a UserProvider");
  }

  return context;
};
