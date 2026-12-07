import { contextBridge } from "electron";
import { clipboardBridge } from "./modules/clipboard";

contextBridge.exposeInMainWorld("UtilitiesForPC", {
  clipboard: clipboardBridge,
});
