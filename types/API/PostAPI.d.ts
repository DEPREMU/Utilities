import {
  Prisma,
  GetUrlFetch,
  RequestAuth,
  ResponseAuth,
  RequestDoQuery,
  ResponseDoQuery,
  NotesSyncRequest,
  NotesSyncResponse,
  RequestRefreshSession,
  RequestChangeImageFormat,
  ResponseChangeImageFormat,
  RequestForgotPasswordRequest,
  RequestForgotPasswordVerify,
  ResponseForgotPasswordVerify,
  RequestForgotPasswordReset,
  NotesUploadAttachmentResponse,
} from "@types";
import { GetRouterObj } from "./Helpers";
import { RequestSignOut } from "./Request";
import { WhatsAppPostFetch } from "./whatsapp";

export type AuthFetch =
  | GetUrlFetch<
      "/login",
      { body: RequestAuth<"login"> },
      Record<string, never>,
      ResponseAuth<"login">
    >
  | GetUrlFetch<
      "/signup",
      { body: RequestAuth<"signup"> },
      Record<string, never>,
      ResponseAuth<"signup">
    >
  | GetUrlFetch<
      "/request-code",
      { body: RequestAuth<"requestCode"> },
      Record<string, never>,
      ResponseAuth<"requestCode">
    >
  | GetUrlFetch<
      "/verify-code",
      { body: RequestAuth<"verifyCode"> },
      Record<string, never>,
      ResponseAuth<"verifyCode">
    >
  | GetUrlFetch<
      "/forgot-password/request",
      { body: RequestForgotPasswordRequest },
      Record<string, never>
    >
  | GetUrlFetch<
      "/forgot-password/verify",
      { body: RequestForgotPasswordVerify },
      Record<string, never>,
      ResponseForgotPasswordVerify
    >
  | GetUrlFetch<
      "/forgot-password/reset",
      { body: RequestForgotPasswordReset },
      Record<string, never>
    >
  | GetUrlFetch<"/signout", { body: RequestSignOut }, { auth: true }>
  | GetUrlFetch<
      "/refreshSession",
      { body: RequestRefreshSession },
      { auth: true },
      ResponseAuth<"login">
    >;

export type DevFetch = GetUrlFetch<
  "/executeQuery",
  { body: RequestDoQuery },
  Record<string, never>,
  ResponseDoQuery
>;

export type LogsFetch = GetUrlFetch<
  "/add",
  { body: Prisma.LogsCreateArgs["data"] },
  Record<string, never>
>;

export type EncryptionFetch = GetUrlFetch<
  "/encrypt" | "/decrypt",
  { body: { value: string } },
  Record<string, never>,
  { value: string }
>;

export type TranslateFetch = GetUrlFetch<
  "/translate",
  { body: { text: string; targetLanguage: string } },
  { auth: true },
  { translatedText: string }
>;

export type DownloadsFetch = GetUrlFetch<"/upload", null, { auth: true }>;

export type ImagesFetch = GetUrlFetch<
  "/change-format",
  { body: RequestChangeImageFormat },
  Record<string, never>,
  ResponseChangeImageFormat
>;

export type DownDetectorFetch = GetUrlFetch<
  "/add",
  {
    body: {
      deviceId: string;
      values: Omit<
        DB["TablesClient"]["DownDetector"],
        "id" | "userId" | "createdAt"
      >;
    };
  },
  { auth: true },
  DB["TablesClient"]["DownDetector"]
>;

export type ClipboardFetch = GetUrlFetch<
  "/add",
  { body: { deviceId: string; content: string } },
  { auth: true },
  DB["TablesClient"]["ClipboardSync"]
>;

export type StreamersFetch = GetUrlFetch<
  "/add",
  {
    body: {
      userId: string;
      deviceId: string;
      streamerName: string;
    };
  },
  { auth: true },
  {
    streamer: Omit<DB["TablesClient"]["Streamers"], "createdAt"> & {
      isLive: boolean;
    };
  }
>;

export type NotesFetch =
  | GetUrlFetch<
      "/sync",
      { body: NotesSyncRequest },
      { auth: true },
      NotesSyncResponse
    >
  | GetUrlFetch<
      "/attachments/upload",
      null,
      { auth: true },
      NotesUploadAttachmentResponse
    >;

export type AdminFetch = GetUrlFetch<
  "/unlock",
  { body: { deviceId: string; password: string } },
  { auth: true },
  { success: true }
>;

export type Post = {
  "/dev": DevFetch;
  "/auth": AuthFetch;
  "/logs": LogsFetch;
  "/notes": NotesFetch;
  "/admin": AdminFetch;
  "/images": ImagesFetch;
  "/whatsapp": WhatsAppPostFetch;
  "/downloads": DownloadsFetch;
  "/languages": TranslateFetch;
  "/clipboard": ClipboardFetch;
  "/streamers": StreamersFetch;
  "/encryption": EncryptionFetch;
  "/down-detector": DownDetectorFetch;
};

export type RequestBody<
  T extends keyof Post = keyof Post,
  K extends Post[T]["url"] = Post[T]["url"],
> = Extract<Post[T], { url: K }>["body"] extends infer Body
  ? Body extends undefined
    ? never
    : Body
  : never;

export type GetRoutesPost<T extends keyof Post> = {
  [P in Post[T]["url"]]: GetRouterObj<Post[T], P>;
};
