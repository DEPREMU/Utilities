import type RNPDF from "react-native-pdf";
import type PDFDocType from "pdf-lib";
import type { PdfCreateOptions, PdfCreateResult, PdfImageInput } from "@types";

export declare enum Directories {
  NOTES = "notes",
  VAULT = ".vault",
  TEMP_ZIP = "temp_zip",
  DECRYPTED = "decrypted",
  DIRECTORY_PICKER = "DirectoryPicker",
  IMAGE_MANIPULATOR = "ImageManipulator",
}

export type PlatformData = {
  version: string;
  isElectron: boolean;
  hasBattery: boolean;
};

export declare const DATA_PLATFORM: PlatformData;

/**
 * @platform `native`
 */
export type DeleteDirectoryPickerFolder = () => void;

/**
 * @platform `native`
 */
export declare const deleteDirectoryPickerFolder: DeleteDirectoryPickerFolder;

/**
 * @platform `native`
 */
type DeleteDirectoryImageManipulatorFolder = () => void;

declare const deleteDirectoryImageManipulatorFolder: DeleteDirectoryImageManipulatorFolder;

export declare const PDF: typeof RNPDF;

export type GetRandomUUID = () => string;

export declare const getRandomUUID: GetRandomUUID;

export declare const PDFDoc: typeof PDFDocType;

type PdfCreateResultWithCleanup = PdfCreateResult & {
  cleanup: () => Promise<void> | void;
};

export type CreatePdfFromImages = (
  images: PdfImageInput[],
  options: PdfCreateOptions,
  onProgress?: (progress: number) => void,
) => Promise<PdfCreateResultWithCleanup | null>;

export declare const createPdfFromImages: CreatePdfFromImages;

export type ExtractPdfPagesResult = {
  pages: PdfImageInput[];
  cleanup: () => Promise<void> | void;
};

export type ExtractPdfPages = (
  pdfUri: string,
  pdfName?: string,
  onProgress?: (progress: number) => void,
) => Promise<ExtractPdfPagesResult>;

export declare const extractPdfPages: ExtractPdfPages;

export declare const ready: () => Promise<void>;
