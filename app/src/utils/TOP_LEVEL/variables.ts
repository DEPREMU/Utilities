import Constants from "expo-constants";
import { Colors } from "@types";
import { REPLACERS, ServerFetch } from "@common";

let wsUrl: string = Constants.expoConfig?.extra?.WS_URL_BASE;
let apiUrl: string = Constants.expoConfig?.extra?.API_URL_BASE;

let API_URL = "";
let BASE_URL_WEB_SOCKET = "";

if (REPLACERS.isProduction) {
  if (wsUrl[wsUrl.length - 1] === "/") wsUrl = wsUrl.slice(0, -1);
  if (apiUrl[apiUrl.length - 1] === "/") apiUrl = apiUrl.slice(0, -1);

  if (wsUrl.endsWith("/ws")) wsUrl = wsUrl.slice(0, -3);
  if (!apiUrl.endsWith("/api")) apiUrl = apiUrl + "/api";

  API_URL = apiUrl;
  BASE_URL_WEB_SOCKET = wsUrl;
} else if (REPLACERS.isDev) {
  let PORT = Number(Constants.expoConfig?.extra?.PORT);
  const LOCAL_IP = REPLACERS.isWeb
    ? "localhost"
    : Constants.expoConfig?.extra?.LOCAL_IP;

  if (isNaN(PORT)) PORT = 3000;

  const getLocalAddress = () => {
    // eslint-disable-next-line no-console
    console.warn(
      "\n--------------------------------------",
      "\nGetting local IP address has been called, make sure you configure your local IP",
      "\n--------------------------------------",
    );

    if (!LOCAL_IP) throw new Error("LOCAL_IP is not defined");

    return `${LOCAL_IP}:${PORT}`;
  };

  const address = getLocalAddress();

  API_URL = `http://${address}/api`;
  BASE_URL_WEB_SOCKET = `ws://${address}`;
}

ServerFetch.API_URL = API_URL;

export const URLS = {
  ws: BASE_URL_WEB_SOCKET + "/ws",
  api: API_URL,
  clipboard: BASE_URL_WEB_SOCKET + "/clipboard",
  wsCryptos: BASE_URL_WEB_SOCKET + "/ws-cryptos",
  wsLoginQr: BASE_URL_WEB_SOCKET + "/ws-login-qr",
};

export const APP_VERSION = Constants.expoConfig?.extra?.version as string;

export const colors = {
  light: {
    primary: "#7c3aed",
    secondary: "#f5f3ff",
    accent: "#a855f7",
    background: "#f8fafc",
    text: "#0f172a",
    border: "#e2e8f0",
    error: "#ef4444",
    warning: "#f59e0b",
    success: "#22c55e",
    info: "#0ea5e9",
    overlay: "rgba(0, 0, 0, 0.45)",
    shadow: "#000000",
  },
  dark: {
    background: "#0f172a",
    secondary: "#111827",
    accent: "#1e293b",
    primary: "#a855f7",
    text: "#e2e8f0",
    border: "#1f2937",
    error: "#f87171",
    warning: "#fbbf24",
    success: "#34d399",
    info: "#38bdf8",
    overlay: "rgba(0, 0, 0, 0.6)",
    shadow: "#000000",
  },
} as const satisfies Record<"dark" | "light", Record<Colors, string>>;
