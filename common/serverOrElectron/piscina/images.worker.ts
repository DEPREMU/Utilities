import type {
  RequestChangeImageFormat,
  ResponseChangeImageFormat,
} from "@types";
import chalk from "chalk";
import sharp from "sharp";
import { Logger } from "../logger";

const logger = new Logger("PiscinaImagesWorker");

const getImage = (image: string) =>
  sharp(Buffer.from(image, "base64"), {
    pages: 1,
    limitInputPixels: 40_000_000,
  });

export const changeImageFormat = async (
  request: RequestChangeImageFormat,
): Promise<ResponseChangeImageFormat> => {
  const format = request.format;
  const inputBuffer = request.imageStr;

  try {
    const image = getImage(inputBuffer);

    let buffer: Buffer;

    switch (format) {
      case "jpeg":
        buffer = await image
          .jpeg({ quality: 100, chromaSubsampling: "4:4:4" })
          .toBuffer();
        break;
      case "png":
        buffer = await image.png().toBuffer();
        break;
      case "webp":
        buffer = await image.webp().toBuffer();
        break;
      case "avif":
        buffer = await image.avif().toBuffer();
        break;
      case "gif":
        buffer = await image.gif().toBuffer();
        break;
      default:
        throw new Error("Unsupported format");
    }

    const imageStr = buffer.toString("base64");
    const { format: newFormat } = await getImage(imageStr).metadata();

    return {
      success: newFormat === format,
      imageUri: imageStr,
      newFormat: newFormat as RequestChangeImageFormat["format"],
    };
  } catch (error) {
    logger.error(chalk.red("Error changing image format:"), error);
    return {
      success: false,
      imageUri: inputBuffer,
      newFormat: (await getImage(inputBuffer)
        .metadata()
        .then((meta) => meta.format)
        .catch(() => "jpeg")) as RequestChangeImageFormat["format"],
    };
  }
};
