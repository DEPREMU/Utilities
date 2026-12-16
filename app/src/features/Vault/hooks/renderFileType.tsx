import { List } from "react-native-paper";
import { Image } from "react-native";
import { useCallback } from "react";
import { DownloadableMimeType } from "@types";
import { useStylesVaultScreen } from "../styles/useStylesVaultScreen";
import { useVaultStore } from "../services/zustand";

export const useRenderFileType = () => {
  const { styles } = useStylesVaultScreen();

  const renderFileType = useCallback(
    (mimeType: DownloadableMimeType | null, uri: string) => {
      if (!mimeType) return <List.Icon style={styles.iconLeft} icon="file" />;

      const type = useVaultStore.getState().getTypeModalData(mimeType);

      if (type === "image")
        return <Image source={{ uri }} style={styles.iconLeft} />;

      let icon: string;

      switch (type) {
        case "video":
          icon = type;
          break;
        case "pdf":
          icon = "file-pdf-box";
          break;
        case "audio":
          icon = "music";
          break;
        default:
          if (
            mimeType === "application/zip" ||
            mimeType === "application/x-rar-compressed"
          )
            icon = "folder-zip";
          else icon = "file";
          break;
      }

      return <List.Icon icon={icon} style={styles.iconLeft} />;
    },
    [styles.iconLeft],
  );

  return renderFileType;
};
