import {
  notes,
  folders,
  noteAttachments,
} from "@screens/Notes/services/schemas";
import migrations from "@screens/Notes/services/drizzle/migrations";
import * as SQLite from "expo-sqlite";
import { migrate } from "drizzle-orm/expo-sqlite/migrator";
import { drizzle, ExpoSQLiteDatabase } from "drizzle-orm/expo-sqlite";

const NOTES_DB_NAME = "notes-local.db";

const notesSchema = {
  notes,
  folders,
  noteAttachments,
};

export type NotesDb = ExpoSQLiteDatabase<typeof notesSchema> & {
  $client: SQLite.SQLiteDatabase;
};

let dbPromise: Promise<NotesDb> | null = null;
let initializePromise: Promise<void> | null = null;

/**
 * Lazily opens and caches the local Notes SQLite Drizzle instance, resetting on failure.
 */
export const getNotesDb = async (): Promise<NotesDb> => {
  if (!dbPromise) {
    dbPromise = SQLite.openDatabaseAsync(NOTES_DB_NAME)
      .then((client) => drizzle(client, { schema: notesSchema }))
      .catch((error) => {
        dbPromise = null;
        throw error;
      });
  }
  return dbPromise;
};

/**
 * Deduplicates SQLite initialization, enables foreign keys, and executes Drizzle migrations.
 */
export const initializeNotesDb = async (
  onPrepareStorage?: () => Promise<void> | void,
): Promise<void> => {
  if (initializePromise) return initializePromise;

  initializePromise = (async () => {
    await onPrepareStorage?.();

    const db = await getNotesDb();
    await db.$client.execAsync("PRAGMA foreign_keys = ON;");
    await migrate(db, migrations);
  })().catch((error) => {
    initializePromise = null;
    throw error;
  });

  return initializePromise;
};
