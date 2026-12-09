import { Router } from "express";
import { Delete } from "./DeleteAPI";
import { GetRouterObj } from "./Helpers";
import { PriceBinanceAPI } from "@common";
import { WhatsAppGetFetch } from "./whatsapp";
import { Put, Post, Enums, GetUrlFetch, ResponseHealth } from "@types";

export type DownloadsFetch =
  | GetUrlFetch<
      "/is-update-available/:version/:buildType",
      {
        params: {
          version: string;
          buildType: Enums["UpdateType"];
        };
      },
      Record<string, never>,
      {
        downloadUrl?: string;
        latestVersion: string;
        isUpdateAvailable: boolean;
      }
    >
  | GetUrlFetch<
      "/download/:id",
      { params: { id: string } },
      Record<string, never>
    >;

export type CryptosFetch =
  | GetUrlFetch<
      "/",
      null,
      { canBeUnavailableService: true },
      { cryptos: PriceBinanceAPI }
    >
  | GetUrlFetch<
      "/:symbol",
      null,
      { canBeUnavailableService: true },
      { crypto: PriceBinanceAPI[0] | null }
    >
  | GetUrlFetch<
      "/price/:symbol",
      null,
      { canBeUnavailableService: true },
      { price: number; priceMXN?: number }
    >;

export type ServerInfoFetch =
  | GetUrlFetch<"/health", null, Record<string, never>, ResponseHealth>
  | GetUrlFetch<"/generate204", null, Record<string, never>, "">
  | GetUrlFetch<"/appAlive/:deviceId/:pushToken", null, Record<string, never>>;

export type ClipboardFetch = GetUrlFetch<
  "/:deviceId{/:lastId}?deleted-boolean-optional;query-optional;pageSize-number-optional",
  null,
  { auth: true },
  { clipboardItems: DB["TablesClient"]["ClipboardSync"][] }
>;

export type DownDetectorFetch = GetUrlFetch<
  "/:deviceId{/:lastId}?pageSize-number-optional",
  null,
  { auth: true },
  { downDetectors: DB["TablesClient"]["DownDetector"][] }
>;

export type LogsFetch =
  | GetUrlFetch<
      "/",
      null,
      { auth: true },
      { logs: DB["TablesClient"]["Logs"][] }
    >
  | GetUrlFetch<
      "/page{/:lastId}?pageSize-number-optional",
      null,
      { auth: true },
      { logs: DB["TablesClient"]["Logs"][] }
    >;

export type StreamersFetch =
  | GetUrlFetch<
      "/page{/:lastId}?pageSize-number-optional",
      null,
      { auth: true },
      { streamers: DB["TablesClient"]["Streamers"][] }
    >
  | GetUrlFetch<
      "/streamer/:streamerId",
      null,
      { auth: true },
      {
        streamer: DB["TablesClient"]["Streamers"] & { isLive: boolean };
      }
    >
  | GetUrlFetch<
      "/",
      null,
      { auth: true },
      { streamers: DB["TablesClient"]["Streamers"][] }
    >
  | GetUrlFetch<
      "/:userId{/:streamerId}",
      null,
      { auth: true },
      {
        streamers: (DB["TablesClient"]["Streamers"] & { isLive: boolean })[];
      }
    >;

export type NotesFetch = GetUrlFetch<
  "/attachments/:attachmentId",
  { params: { attachmentId: string } },
  { auth: true }
>;

export type Get = {
  "/info": ServerInfoFetch;
  "/logs": LogsFetch;
  "/notes": NotesFetch;
  "/cryptos": CryptosFetch;
  "/whatsapp": WhatsAppGetFetch;
  "/downloads": DownloadsFetch;
  "/streamers": StreamersFetch;
  "/clipboard": ClipboardFetch;
  "/down-detector": DownDetectorFetch;
};

export type GetRoutesGet<T extends keyof Get> = {
  [P in Get[T]["url"]]: GetRouterObj<Get[T], P>;
};

export type GetMainRouter = {
  [P in keyof Get | keyof Post | keyof Delete | keyof Put]: {
    router: Router;
  };
};
