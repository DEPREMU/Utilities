import { Logger } from "../TOP_LEVEL";
import { PdfProps } from "react-native-pdf";
import { windowModule } from "@modules";
import { useWindowDimensions } from "react-native";
import React, { useEffect, useRef } from "react";

const logger = new Logger("PDF.web");

const base64ToBlobUrl = (base64: string): string => {
  const clean = base64.includes("base64,")
    ? base64.split("base64,")[1]
    : base64;

  const binary = atob(clean);
  const bytes = new Uint8Array(binary.length);

  for (let idx = 0; idx < binary.length; idx += 1) {
    bytes[idx] = binary.charCodeAt(idx);
  }
  const blob = new Blob([bytes], { type: "application/pdf" });

  return URL.createObjectURL(blob);
};

const PDF: React.FC<PdfProps> = ({ source }) => {
  const containerRef = useRef<HTMLDivElement>(null);
  const { height } = useWindowDimensions();

  useEffect(() => {
    const container = containerRef.current;
    if (!container) return;
    container.innerHTML = "";

    let uri: string;
    let heightPX = "400px";
    if (typeof source === "string") uri = source;
    else if (typeof source === "object" && source.uri) uri = source.uri;
    else {
      logger.error("PDF_RENDER_WEB", "Invalid PDF source:", source);
      return;
    }
    if (height) heightPX = `${height - 200}px`;

    let canceled = false;
    let createdBlobUrl: string | null = null;

    const mountIframe = async () => {
      let targetSrc = uri;
      if (uri.startsWith("file://") && windowModule?.pdf?.readBase64) {
        const base64 = await windowModule.pdf.readBase64(uri);
        if (canceled) return;

        if (base64) {
          createdBlobUrl = base64ToBlobUrl(base64);
          targetSrc = createdBlobUrl;
        }
      }

      if (canceled) return;
      const iframe = document.createElement("iframe");
      iframe.src = targetSrc;
      iframe.width = "100%";
      iframe.height = heightPX;
      iframe.style.border = "none";
      container.appendChild(iframe);
    };

    mountIframe().catch(() => {});

    return () => {
      canceled = true;
      container.innerHTML = "";
      if (createdBlobUrl) URL.revokeObjectURL(createdBlobUrl);
    };
  }, [source, height]);

  return <div ref={containerRef} />;
};

export default PDF;
