import { DownloadableMimeType } from "@types";

export const mimeTypesByExtension: Record<string, DownloadableMimeType> = {
  //? Videos
  mp4: "video/mp4",
  mkv: "video/mp4",
  avi: "video/mp4",
  flv: "video/mp4",
  mov: "video/quicktime",
  webm: "video/webm",

  //? Images
  png: "image/png",
  jpg: "image/jpeg",
  jpeg: "image/jpeg",
  gif: "image/gif",
  webp: "image/webp",
  svg: "image/svg+xml",
  bmp: "image/bmp",
  tiff: "image/tiff",
  ico: "image/x-icon",

  //? Documents
  pdf: "application/pdf",
  txt: "text/plain",
  doc: "application/msword",
  docx: "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
  xls: "application/vnd.ms-excel",
  xlsx: "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
  ppt: "application/vnd.ms-powerpoint",
  pptx: "application/vnd.openxmlformats-officedocument.presentationml.presentation",

  //? Audio
  mp3: "audio/mpeg",
  wav: "audio/wav",
  ogg: "audio/ogg",
  flac: "audio/flac",
};

export const getMimeTypeFromExtension = (
  extension: string,
): DownloadableMimeType | null => {
  const ext = extension.toLowerCase().replace(".", "");
  return mimeTypesByExtension[ext] || null;
};
