import { NotesAttachmentStorage } from "@screens/Notes/domain/contracts";

const DB_NAME = "notes-attachments-web";
const DB_VERSION = 1;
const STORE_NAME = "attachments";
const WEB_ATTACHMENT_URI_PREFIX = "idb-attachment://";

type StoredWebAttachment = {
  id: string;
  blob: Blob;
  noteId: string;
};

type WebStorageEnvironment = {
  fetchBlob: (uri: string) => Promise<Blob>;
  getIndexedDb: () => IDBFactory | undefined;
  createObjectUrl: (blob: Blob) => string;
  revokeObjectUrl: (url: string) => void;
};

const defaultEnvironment: WebStorageEnvironment = {
  getIndexedDb: () =>
    typeof indexedDB !== "undefined" ? indexedDB : undefined,
  fetchBlob: async (uri: string) => {
    const response = await fetch(uri);
    if (!response.ok) {
      throw new Error(`Failed to read attachment data (${response.status}).`);
    }
    return response.blob();
  },
  createObjectUrl: (blob: Blob) => URL.createObjectURL(blob),
  revokeObjectUrl: (url: string) => URL.revokeObjectURL(url),
};

const getWebAttachmentIdFromUri = (uri: string): string | null => {
  if (!uri.startsWith(WEB_ATTACHMENT_URI_PREFIX)) return null;
  return uri.slice(WEB_ATTACHMENT_URI_PREFIX.length);
};

const buildWebAttachmentUri = (id: string): string =>
  `${WEB_ATTACHMENT_URI_PREFIX}${id}`;

/**
 * Web/Electron IndexedDB attachment adapter maintaining a cached `blob:` Object URL map.
 */
export const createWebAttachmentStorage = (
  env: WebStorageEnvironment = defaultEnvironment,
): NotesAttachmentStorage => {
  const objectUrlCache = new Map<string, string>();
  let dbOpenPromise: Promise<IDBDatabase> | null = null;

  const openAttachmentDb = (): Promise<IDBDatabase> => {
    if (dbOpenPromise) return dbOpenPromise;

    dbOpenPromise = new Promise((resolve, reject) => {
      const idb = env.getIndexedDb();
      if (!idb) {
        dbOpenPromise = null;
        reject(new Error("IndexedDB is not available in this environment."));
        return;
      }

      const request = idb.open(DB_NAME, DB_VERSION);

      request.onupgradeneeded = () => {
        const db = request.result;
        if (!db.objectStoreNames.contains(STORE_NAME)) {
          db.createObjectStore(STORE_NAME, { keyPath: "id" });
        }
      };

      request.onsuccess = () => {
        const db = request.result;
        db.onclose = () => {
          dbOpenPromise = null;
        };
        resolve(db);
      };

      request.onerror = () => {
        dbOpenPromise = null;
        reject(
          request.error ||
            new Error("Failed to open IndexedDB for attachments."),
        );
      };
    });

    return dbOpenPromise;
  };

  const revokeCachedUrl = (attachmentId: string): void => {
    const existing = objectUrlCache.get(attachmentId);
    if (!existing) return;

    env.revokeObjectUrl(existing);
    objectUrlCache.delete(attachmentId);
  };

  return {
    initialize: () => undefined,

    save: async (noteId, attachmentId, _name, sourceUri) => {
      const blob = await env.fetchBlob(sourceUri);
      const db = await openAttachmentDb();

      await new Promise<void>((resolve, reject) => {
        const transaction = db.transaction(STORE_NAME, "readwrite");
        const store = transaction.objectStore(STORE_NAME);
        const record: StoredWebAttachment = { id: attachmentId, noteId, blob };
        store.put(record);

        transaction.oncomplete = () => resolve();
        transaction.onerror = () =>
          reject(
            transaction.error ||
              new Error("Failed to save web attachment to IndexedDB."),
          );
      });

      revokeCachedUrl(attachmentId);
      const objectUrl = env.createObjectUrl(blob);
      objectUrlCache.set(attachmentId, objectUrl);

      return {
        storedUri: buildWebAttachmentUri(attachmentId),
        displayUri: objectUrl,
      };
    },

    resolveDisplayUri: async (storedUri) => {
      const id = getWebAttachmentIdFromUri(storedUri);
      if (!id) return storedUri;

      const cached = objectUrlCache.get(id);
      if (cached) return cached;

      const db = await openAttachmentDb();
      const record = await new Promise<StoredWebAttachment | undefined>(
        (resolve, reject) => {
          const transaction = db.transaction(STORE_NAME, "readonly");
          const store = transaction.objectStore(STORE_NAME);
          const request = store.get(id);

          request.onsuccess = () =>
            resolve(request.result as StoredWebAttachment | undefined);
          request.onerror = () =>
            reject(
              request.error ||
                new Error("Failed to load web attachment from IndexedDB."),
            );
        },
      );

      if (!record?.blob) return storedUri;

      const objectUrl = env.createObjectUrl(record.blob);
      objectUrlCache.set(id, objectUrl);
      return objectUrl;
    },

    removeMany: async (attachments) => {
      if (attachments.length === 0) return;

      const attachmentIds = attachments.map((item) => item.id);
      attachmentIds.forEach(revokeCachedUrl);

      const db = await openAttachmentDb();
      await new Promise<void>((resolve, reject) => {
        const transaction = db.transaction(STORE_NAME, "readwrite");
        const store = transaction.objectStore(STORE_NAME);
        attachmentIds.forEach((id) => {
          store.delete(id);
        });

        transaction.oncomplete = () => resolve();
        transaction.onerror = () =>
          reject(
            transaction.error ||
              new Error("Failed to delete web attachments from IndexedDB."),
          );
      });
    },
  };
};
