import {
  File,
  Timers,
  Logger,
  Directory,
  REPLACERS,
  getDateWithTimeAhead,
} from "@common";
import path from "path";
import chalk from "chalk";
import { spawn } from "child_process";
import { config } from "@/config";
import { prisma } from "../postgres";
import { getEnvValue } from "@/env";
import { getDbConfig } from "../functions";
import { encryptFile, encryptedExtension } from "./utils";

const logger = new Logger("DatabaseBackup");
const timeIntervalBackup = 12 * 60 * 60 * 1000;

export const getInterval = () => {
  logger.log("Starting database backup interval...");

  config.executeFunctionAfterInit(handleBackupDatabase);
  return Timers.setInterval(handleBackupDatabase, timeIntervalBackup);
};

/**
 * Deletes backup files older than 7 days from the configured backup directory.
 *
 * This function:
 * - Asynchronously reads the directory pointed to by the external `backupPath` variable.
 * - Expects backup file names to follow the pattern: `backup-<date>.sql.gpg` where `<date>`
 *   is a string parseable by `new Date(...)`.
 * - Parses the date portion of each file name, computes the age in days (using absolute time
 *   difference rounded up via `Math.ceil`), and attempts to remove files whose age is
 *   greater than 7 days.
 *
 * Notes and side effects:
 * - All operations are performed asynchronously using `fs.readdir` and `fs.unlink`. The
 *   function returns immediately and does not provide a completion promise or callback.
 * - Errors encountered while reading the directory or deleting individual files are logged
 *   to the console but are not thrown or propagated.
 * - The function depends on externally scoped variables (`backupPath`, `fs`, `path`) being
 *   available and correctly initialized.
 * - Date parsing relies on `Date` constructor behavior; if a file's date portion is not
 *   parseable, the calculated age may be `NaN` and the code will not delete that file as
 *   intended. Consider validating the parsed date or enforcing a strict date format (e.g.
 *   ISO 8601) if deterministic behavior is required.
 *
 * Example:
 * ```ts
 * // Ensures backups older than 7 days are removed from the configured directory.
 * deletePreviousBackups();
 * ```
 *
 * @returns void — function performs work asynchronously and does not return a promise.
 */
export const deletePreviousBackups = async () => {
  const oldDate = getDateWithTimeAhead({ days: -7 });

  const oldBackups = await prisma.databaseBackups.findMany({
    where: { createdAt: { lt: oldDate } },
    orderBy: { createdAt: "asc" },
  });

  await Promise.all(
    oldBackups.map(async (backup) => {
      const file = new File(
        path.join(
          config.getRoutes("DATABASE_BACKUPS"),
          backup.relativeFilePath,
        ),
      );

      await file.rm({ force: true });
      await prisma.databaseBackups.delete({ where: { id: backup.id } });

      logger.log(`Deleted old backup file: ${file.path}`);
    }),
  );
};

/**
 * Creates an encrypted backup of the database using pg_dump.
 *
 * This function performs the following operations:
 * 1. Connects to the database pool
 * 2. Generates a timestamped backup filename
 * 3. Executes pg_dump with data-only, insert format options
 * 4. Modifies INSERT statements to include ON CONFLICT DO NOTHING clauses
 * 5. Encrypts the backup using GPG with AES256 cipher
 * 6. Saves the encrypted backup to the configured backup path
 *
 * The backup command requires the following environment variables:
 * - DB_HOST: Database host address
 * - DB_PORT: Database port number
 * - DB_USER: Database username
 * - DB_NAME: Database name
 * - DB_ENCRYPTION_PASS: GPG encryption passphrase
 *
 * @returns A promise that resolves when the backup process is initiated
 * @throws Logs errors to console if backup fails or encounters issues
 *
 * @example
 * ```typescript
 * await handleBackupDatabase();
 * ```
 */
export const handleBackupDatabase = async () => {
  if (REPLACERS.isDev) return;

  await deletePreviousBackups();
  let tempFile: File | Error | null = null;
  try {
    const encryptionPass = getEnvValue("DB_ENCRYPTION_PASS");
    if (!encryptionPass) {
      throw new Error("DB_ENCRYPTION_PASS is required for database backups");
    }

    const timestamp = Date.now();
    const dir = new Directory(config.getRoutes("DATABASE_BACKUPS"));
    tempFile = await dir.createFile(`backup-${timestamp}.sql.tmp`, "");

    if (tempFile instanceof Error) {
      logger.error(
        chalk.red("Error creating temporary backup file:"),
        tempFile,
      );
      return;
    }

    const finalPath = path.join(
      config.getRoutes("DATABASE_BACKUPS"),
      `backup-${timestamp}${encryptedExtension}`,
    );

    const backupStream = tempFile.createStream.write();
    const { port, hostname, username, database } = getDbConfig();

    const pgDump = spawn("pg_dump", [
      "--data-only",
      "--inserts",
      "--column-inserts",
      `--host=${hostname}`,
      `--port=${port}`,
      `--username=${username}`,
      `--dbname=${database}`,
    ]);

    const sed = spawn("sed", [
      "/^INSERT INTO / s/);$/) ON CONFLICT DO NOTHING;/",
    ]);

    pgDump.stdout.pipe(sed.stdin);
    sed.stdout.pipe(backupStream);

    pgDump.stderr.on("data", (data) => {
      logger.error(chalk.red("pg_dump error:"), data.toString());
    });

    sed.stderr.on("data", (data) => {
      logger.error(chalk.red("sed error:"), data.toString());
    });

    await new Promise<void>((resolve, reject) => {
      let sedCode: number | null = null;
      let streamFinished = false;
      let settled = false;

      const checkDone = () => {
        if (settled) return;
        if (sedCode !== null && streamFinished) {
          settled = true;
          if (sedCode !== 0) {
            reject(new Error(`Backup failed with code ${sedCode}`));
            return;
          }
          resolve();
        }
      };

      pgDump.on("error", (err) => {
        if (!settled) {
          settled = true;
          reject(err);
        }
      });

      sed.on("error", (err) => {
        if (!settled) {
          settled = true;
          reject(err);
        }
      });

      backupStream.on("error", (err) => {
        if (!settled) {
          settled = true;
          reject(err);
        }
      });

      backupStream.on("finish", () => {
        streamFinished = true;
        checkDone();
      });

      sed.on("close", (code) => {
        sedCode = code ?? 1;
        checkDone();
      });
    });

    const fileName = path.basename(finalPath);
    logger.log(
      chalk.green(`Database SQL dump created, encrypting: ${fileName}`),
    );

    const encryptedFile = await encryptFile(
      tempFile.path,
      encryptionPass,
      finalPath,
    );

    if (encryptedFile instanceof Error) throw encryptedFile;

    await prisma.databaseBackups.create({
      data: {
        relativeFilePath: path.relative(
          config.getRoutes("DATABASE_BACKUPS"),
          encryptedFile.path,
        ),
      },
    });
  } catch (error) {
    logger.error("Error during database backup:", error);
  } finally {
    if (tempFile && !(tempFile instanceof Error))
      await tempFile.rm({ force: true });
  }
};

export default getInterval();
