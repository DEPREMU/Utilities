import {
  FetchFileInfo,
  ReadVaultTextFile,
  WriteVaultTextFile,
  InspectVaultTextFile,
} from "@types";
import { Logger } from "@utils";
import { windowModule } from "@modules";

const logger = new Logger("FunctionsVaultWeb");

export const fetchFileInfo: FetchFileInfo = async (filePath) => {
  try {
    const fileInfo = await windowModule.file.getInfo(filePath);

    return fileInfo;
  } catch (error) {
    logger.error(
      "VAULT",
      "Error fetching file info:",
      (error as Error)?.message || error,
    );
    return null;
  }
};

export const getImageFromVideo = async () => null;

export const inspectVaultTextFile: InspectVaultTextFile = async (uri) => {
  try {
    return await windowModule.vault.inspectTextFile(uri);
  } catch (error) {
    logger.error("Error inspecting vault text file:", error);
    return null;
  }
};

export const readVaultTextFile: ReadVaultTextFile = async (uri) => {
  try {
    return await windowModule.vault.readTextFile(uri);
  } catch (error) {
    logger.error("Error reading vault text file:", error);
    return null;
  }
};

export const writeVaultTextFile: WriteVaultTextFile = async () => false;

export const decryptSingleVaultFile = async () => ({ success: false });

export const reencryptVaultFile = async () => false;

export const changeFolderPasswordNative = async () => ({
  updated: 0,
  failedUris: [] as string[],
});
