import chalk from "chalk";
import { File, InstanceManager, Logger, Task } from "@common";

const logger = new Logger("DatabaseBackupsUtils");

export const encryptedExtension = ".sql.gpg";

const encryptionManager = new InstanceManager(
  () =>
    new Task<boolean, "ENCRYPTION">({
      fileWorker: "ENCRYPTION",
      doNotDestroy: true,
    }),
  10 * 60 * 1000,
);

export const encryptFile = async (
  inputPath: string,
  password: string,
  outputPath: string = inputPath,
): Promise<File | Error> => {
  if (!password) {
    return new Error("Database backup encryption password is required");
  }

  const inputFile = new File(inputPath);
  const outputFile = new File(outputPath);
  const sourceFile =
    inputPath === outputPath
      ? await inputFile.copyFile(inputPath + ".bak")
      : inputFile;

  if (sourceFile instanceof Error) return sourceFile;

  const res = await encryptionManager.instance.getResult({
    data: { inputPath: sourceFile.path, password, outputPath },
    abortAfter: 5 * 60 * 1000,
    functionName: "encryptFile",
  });
  if (inputPath === outputPath) await sourceFile.rm({ force: true });

  encryptionManager.startTimer();

  if (res instanceof Error) {
    await outputFile.rm({ force: true });
    return res;
  }

  logger.log(chalk.green(`File encrypted successfully: ${outputPath}`));
  return outputFile;
};

export const decryptFile = async (
  filePath: string,
  password: string,
): Promise<File | Error> => {
  const file = new File(filePath);
  if (!(await file.exists()))
    return new Error("File to decrypt does not exist");

  const copyFile = await file.copyFile(filePath + ".bak");
  if (copyFile instanceof Error) return copyFile;

  const res = await encryptionManager.instance.getResult({
    data: { inputPath: copyFile.path, password, outputPath: filePath },
    abortAfter: 5 * 60 * 1000,
    functionName: "decryptFile",
  });

  await copyFile.rm({ force: true });
  encryptionManager.startTimer();

  if (res instanceof Error) return res;

  logger.log(chalk.green(`File decrypted successfully: ${filePath}`));
  return file;
};
