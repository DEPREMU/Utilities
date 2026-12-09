import {
  Enums,
  Theme,
  Prisma,
  Function,
  MethodsAPI,
  ResolveRoute,
} from "@types";
import { z } from "zod";
import { languagesSupported, reasonNotification } from "@commonSrc/both";

type ZodField<T> = [T] extends [never]
  ? z.ZodNever
  : unknown extends T
    ? z.ZodNever
    : // eslint-disable-next-line @typescript-eslint/no-explicit-any
      z.ZodType<T, any, any>;

export type ZodShape<T extends object> = {
  [K in keyof T]: ZodField<T[K]>;
};

type IsPlainObject<T> = T extends object
  ? T extends Date | RegExp | Function | readonly unknown[]
    ? false
    : true
  : false;

type DeepZodField<T> = [T] extends [never]
  ? z.ZodNever
  : unknown extends T
    ? z.ZodNever
    : IsPlainObject<NonNullable<T>> extends true
      ? z.ZodType<T, unknown> | z.ZodObject<DeepZodShape<NonNullable<T>>>
      : T extends readonly (infer Item)[]
        ? z.ZodArray<DeepZodField<Item>> | z.ZodType<T, unknown>
        : z.ZodType<T, unknown>;

type DeepZodShape<T extends object> = {
  [K in keyof T]-?: DeepZodField<T[K]>;
};

type APIInput = {
  [K in MethodsAPI]: {
    [R in RoutesAPI[K]]: [ResolveRoute<FetchAPI<K>, R>] extends [never]
      ? never
      : (RequestSchema<
          ResolveRoute<FetchAPI<K>, R>["requestInput"]["query"]
        > extends undefined
          ? {
              query?: never;
            }
          : {
              query: Required<
                RequestSchema<
                  ResolveRoute<FetchAPI<K>, R>["requestInput"]["query"]
                >
              >;
            }) &
          (RequestSchema<
            ResolveRoute<FetchAPI<K>, R>["requestInput"]["params"]
          > extends undefined
            ? { params?: never }
            : {
                params: Required<
                  RequestSchema<
                    ResolveRoute<FetchAPI<K>, R>["requestInput"]["params"]
                  >
                >;
              }) &
          (RequestSchema<
            ResolveRoute<FetchAPI<K>, R>["requestInput"]["body"]
          > extends undefined
            ? { body?: never }
            : {
                body: Required<
                  RequestSchema<
                    ResolveRoute<FetchAPI<K>, R>["requestInput"]["body"]
                  >
                >;
              });
  };
};

type RequestSchema<T> = [T] extends [never]
  ? never
  : unknown extends T
    ? never
    : T extends object
      ? ZodShape<T>
      : ZodField<T>;

const lang = z.enum(languagesSupported).default("en");
const lastId = z.string().optional();
const deviceId = z.string().min(10, "Invalid device ID");

const boolean = z
  .preprocess((val) => {
    if (typeof val === "boolean") return val;
    if (val === "true" || val === "1") return true;
    return false;
  }, z.boolean())
  .optional();

const PAGE_SIZE = z.coerce.number().int().positive().optional();

const notificationToken = z.string().min(3, "Invalid notification token");
const password = z
  .string()
  .min(12, "Password must be at least 12 characters long")
  .max(128, "Password must be less than 128 characters long")
  .regex(/\d/, "Password must contain at least one number")
  .regex(/[a-z]/, "Password must contain at least one lowercase letter")
  .regex(/[A-Z]/, "Password must contain at least one uppercase letter")
  .regex(
    /[!@#$%^&*()_+\-=[\]{};':"\\|,.<>/?]/,
    "Password must contain at least one special character",
  );

export const SCHEMAS: APIInput = {
  GET: {
    "/info/health": {},
    "/info/generate204": {},
    "/whatsapp/quota": {},
    "/whatsapp/health": {},
    "/whatsapp/status": {},
    "/info/appAlive/:deviceId/:pushToken": {
      params: { deviceId, pushToken: z.string().min(10) },
    },
    "/cryptos/": {},
    "/cryptos/:symbol": {
      params: { symbol: z.string().toUpperCase() },
    },
    "/cryptos/price/:symbol": {
      params: { symbol: z.string().toUpperCase() },
    },
    "/clipboard/:deviceId{/:lastId}": {
      params: { lastId, deviceId },
      query: {
        query: z.string().optional(),
        deleted: boolean,
        pageSize: PAGE_SIZE,
      },
    },
    "/logs/": {},
    "/logs/page{/:lastId}": {
      query: { pageSize: PAGE_SIZE, deviceId },
      params: { lastId },
    },
    "/streamers/": {},
    "/streamers/:userId{/:streamerId}": {
      query: { deviceId },
      params: {
        userId: z.uuid(),
        streamerId: z.uuid().optional(),
      },
    },
    "/streamers/page{/:lastId}": {
      query: { pageSize: PAGE_SIZE, deviceId },
      params: { lastId },
    },
    "/streamers/streamer/:streamerId": {
      query: { deviceId },
      params: { streamerId: z.uuid() },
    },
    "/down-detector/:deviceId{/:lastId}": {
      query: { pageSize: PAGE_SIZE },
      params: { lastId, deviceId },
    },
    "/downloads/download/:id": { params: { id: z.string() } },
    "/notes/attachments/:attachmentId": {
      query: { deviceId },
      params: { attachmentId: z.uuid("Invalid attachment ID") },
    },
    "/downloads/is-update-available/:version/:buildType": {
      params: {
        version: z.string().includes("."),
        buildType: z.enum(["web", "linux", "android", "windows"]),
      },
    },
  },
  PUT: {
    "/clipboard/delete/toggle-deleted": {
      body: {
        deviceId,
        id: z.union([z.uuid(), z.array(z.uuid())]),
        deleted: boolean,
      },
    },
    "/clipboard/delete/toggle-deleted-all": {
      body: {
        deviceId,
        restore: boolean,
      },
    },
    "/down-detector/update": {
      body: {
        deviceId,
        id: z.uuid(),
        values: z.object({
          url: z.url().optional(),
          sendNotification: z.boolean().optional(),
        } satisfies Record<
          Exclude<
            keyof Prisma.DownDetectorUpdateInput,
            "id" | "user" | "createdAt"
          >,
          unknown
        >),
      },
    },
    "/user-config/update": {
      body: {
        deviceId,
        values: z.object({
          theme: z.enum(["light", "dark", "auto"] as Theme[]).optional(),
          API_URL: z.url().optional(),
          hasAdmin: z.never(),
          language: z.enum(languagesSupported).optional(),
          webSocketURL: z.url().optional(),
        } satisfies Record<
          Exclude<
            keyof Prisma.UserConfigUpdateInput,
            "id" | "user" | "createdAt" | "updatedAt"
          >,
          unknown
        >),
      },
    },
    "/user-notifications-config/update": {
      body: {
        deviceId,
        values: z.object({
          paused: z.boolean().optional(),
          reason: z.enum(reasonNotification).optional(),
          enabled: z.boolean().optional(),
          pauseTime: z.coerce.number().optional(),
        } satisfies Record<
          Exclude<
            keyof Prisma.UserNotificationsConfigUpdateInput,
            "id" | "user" | "createdAt" | "updatedAt" | "streamers"
          >,
          unknown
        >),
        match: z.object({
          reason: z.enum(reasonNotification).optional(),
          paused: z.coerce.boolean().optional(),
          enabled: z.coerce.boolean().optional(),
          updatedAt: z.coerce.date().optional(),
          pauseTime: z.coerce.number().optional(),
        } satisfies Record<
          Exclude<
            keyof Prisma.UserNotificationsConfigWhereInput,
            | "id"
            | "OR"
            | "AND"
            | "NOT"
            | "user"
            | "userId"
            | "createdAt"
            | "streamers"
          >,
          unknown
        >),
      },
    },
  },
  POST: {
    "/downloads/upload": {},
    "/notes/attachments/upload": {},
    "/notes/sync": {
      body: {
        deviceId,
        lastSyncedAt: z.string().nullable(),
        folders: z.array(
          z.object({
            id: z.uuid(),
            name: z.string(),
            createdAt: z.string(),
            updatedAt: z.string(),
            deletedAt: z.string().nullable().optional(),
          }),
        ),
        notes: z.array(
          z.object({
            id: z.uuid(),
            title: z.string(),
            content: z.string(),
            folderId: z.uuid().nullable(),
            isPinned: z.boolean(),
            isHidden: z.boolean(),
            createdAt: z.string(),
            updatedAt: z.string(),
            deletedAt: z.string().nullable().optional(),
            attachments: z.array(
              z.object({
                id: z.uuid(),
                noteId: z.uuid(),
                type: z.enum(["image", "video", "audio", "document", "other"]),
                name: z.string(),
                mimeType: z.string().nullable(),
                size: z.number().nullable(),
                durationMs: z.number().nullable().optional(),
                createdAt: z.string(),
                deletedAt: z.string().nullable().optional(),
              }),
            ),
          }),
        ),
      },
    },
    "/dev/executeQuery": {
      body: { value: z.string(), showFields: z.boolean().optional() },
    },

    "/admin/unlock": {
      body: {
        deviceId,
        password: z
          .string()
          .min(8, "Password must be at least 8 characters long"),
      },
    },
    "/auth/login": {
      body: {
        lang,
        deviceId,
        notificationToken,
        email: z.email("Invalid email address"),
        password: z.string().min(12, "Invalid password"),
        rememberMe: z.boolean("Invalid remember me"),
      },
    },
    "/auth/signup": {
      body: {
        lang,
        email: z.email("Invalid email address"),
        password,
      },
    },
    "/auth/request-code": {
      body: {
        email: z.email("Invalid email address"),
        lang: lang.optional(),
      },
    },
    "/auth/verify-code": {
      body: {
        deviceId,
        email: z.email("Invalid email address"),
        code: z.string().length(8, "Invalid verification code"),
        rememberMe: z.boolean("Invalid remember me").optional(),
        notificationToken: notificationToken.optional(),
        lang: lang.optional(),
      },
    },
    "/auth/refreshSession": {
      body: {
        lang,
        deviceId,
        notificationToken,
      },
    },
    "/auth/signout": {
      body: {
        lang,
        deviceId,
      },
    },
    "/auth/forgot-password/request": {
      body: {
        lang: lang.optional(),
        email: z.email("Invalid email address"),
      },
    },
    "/auth/forgot-password/verify": {
      body: {
        email: z.email("Invalid email address"),
        code: z.string().length(8, "Invalid verification code"),
        lang: lang.optional(),
      },
    },
    "/auth/forgot-password/reset": {
      body: {
        email: z.email("Invalid email address"),
        resetToken: z.string().min(1, "Reset token is required"),
        newPassword: password,
        lang: lang.optional(),
      },
    },
    "/clipboard/add": {
      body: {
        deviceId,
        content: z.string().min(1, "Invalid content"),
      },
    },
    "/down-detector/add": {
      body: {
        deviceId,
        values: z.object({
          url: z.url().startsWith("http", "URL must start with http"),
          sendNotification: z.boolean().optional().default(false),
        } satisfies Record<
          Exclude<
            keyof Prisma.DownDetectorCreateInput,
            "id" | "user" | "createdAt"
          >,
          unknown
        >),
      },
    },
    "/encryption/decrypt": {
      body: { value: z.string().min(1, "Invalid value") },
    },
    "/encryption/encrypt": {
      body: { value: z.string().min(1, "Invalid value") },
    },
    "/images/change-format": {
      body: {
        lang,
        format: z.string(),
        imageStr: z.base64("Invalid base64").max(10 * 1024 * 1024),
      },
    },
    "/languages/translate": {
      query: { deviceId },
      body: {
        targetLanguage: z.string().min(1, "Invalid target language"),
        text: z
          .string()
          .min(1, "Invalid text")
          .max(1000, "Length must be below 1000 characters"),
      },
    },
    "/logs/add": {
      body: {
        deviceId,
        deviceName: z
          .string()
          .min(3, "Device name must be at least 3 characters long"),
        type: z.enum(["log", "error", "warn"] as Enums["LogType"][]),
        userId: z.uuid(),
        message: z.string().min(1, "Invalid message"),
        timestamp: z.coerce.date(),

        id: z.never().optional(),
        user: z.never().optional(),
      },
    },
    "/streamers/add": {
      body: {
        deviceId,
        userId: z.uuid(),
        streamerName: z
          .string()
          .min(1, "Invalid streamer name")
          .regex(
            /^[a-zA-Z0-9_]{1,25}$/,
            "streamerName must be a valid Twitch username",
          )
          .toLowerCase(),
      },
    },
    "/whatsapp/link/generate": {},
    "/whatsapp/admin/toggle": {
      query: { deviceId },
      body: {
        enabled: z.boolean(),
        maintenanceMessage: z.string().optional(),
      },
    },
  },
  DELETE: {
    "/down-detector/:deviceId/:downDetectorId": {
      params: {
        deviceId,
        downDetectorId: z.uuid(),
      },
    },
    "/logs/:logId": {
      query: { deviceId },
      params: { logId: z.uuid() },
    },
    "/streamers/:deviceId/:streamerId": {
      params: {
        deviceId,
        streamerId: z.uuid(),
      },
    },
    "/whatsapp/link": {},
  },
};
