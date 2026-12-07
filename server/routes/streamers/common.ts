import axios from "axios";
import { Logger } from "@common";

const logger = new Logger("StreamersCommon");

export const getLinkImageStreamer = async (streamer: string) => {
  try {
    streamer = streamer.toLowerCase().replace(/\s+/g, "");
    const { data } = await axios.get(`https://www.twitch.tv/${streamer}`);
    if (!data) return;
    const imageElement = data
      .split(">")
      .find((e: string) => e.includes("og:image"));

    if (!imageElement) return;
    const image: string = imageElement
      .split(" ")
      .find((e: string) => e.includes("content="))
      .split('"')[1];

    return image;
  } catch (error) {
    logger.error("Error fetching streamer image:", error);
  }
};

export const isLiveStreamer = async (streamer: string): Promise<boolean> => {
  try {
    if (!streamer) return false;
    streamer = streamer.toLowerCase().replace(/\s/g, "");
    const { data } = await axios.get<string>(
      `https://www.twitch.tv/${streamer}`,
      { timeout: 5000 },
    );

    const script = data
      .split(">")
      .find((e: string) => e.includes("isLiveBroadcast"));
    if (!script) return false;

    const json = JSON.parse(script.replace("</script", ""));
    const isLive: boolean =
      json?.["@graph"]?.[0]?.publication?.isLiveBroadcast || false;
    return isLive;
  } catch (error) {
    logger.error("Error checking if streamer is live:", error);
    return false;
  }
};
