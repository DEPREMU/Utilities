import { sql } from "drizzle-orm";
import { integer, sqliteTable, text } from "drizzle-orm/sqlite-core";

export const meta = sqliteTable("meta", {
  key: text("key").primaryKey().notNull(),
  value: text("value").notNull(),
});

export const encryptedFiles = sqliteTable("encrypted_files", {
  id: integer("id").primaryKey({ autoIncrement: true }),
  uri: text("uri").notNull(),
  folderId: text("folderId").notNull(),
  video: text("video"),
  createdAt: text("created_at").default(sql`CURRENT_TIMESTAMP`),
});

export type EncryptedFileRow = typeof encryptedFiles.$inferSelect;
