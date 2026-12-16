import { debug } from "./debug";
import { updates } from "./updates";
import { deviceInfo } from "./deviceInfo";
import { navigation } from "./navigation";
import { sessionManager } from "./session";
import { recorderManager } from "./recorder";
import { clipboardManager } from "./clipboard";
import { storageManagement } from "./storage";
import { notificationsManager } from "./notifications";

export * from "./debug";
export * from "./alerts";
export * from "./storage";
export * from "./session";
export * from "./updates";
export * from "./recorder";
export * from "./clipboard";
export * from "./deviceInfo";
export * from "./navigation";
export * from "./notifications";
export * from "./whatsappEvents";

export const cleanupServices = async () => {
  const destroyers = Promise.allSettled([
    import("@screens/Vault/services/loaded").then(({ vaultLoaded }) => {
      if (!vaultLoaded) return;

      return import("@screens/Vault/services/vaultDomain").then(
        ({ vaultDomainServiceManager }) => vaultDomainServiceManager.destroy(),
      );
    }),
    import("@screens/Cryptos/services/loaded").then(({ cryptosLoaded }) => {
      if (!cryptosLoaded) return;

      return import("@screens/Cryptos/services/index").then(
        ({ CryptoManager }) => CryptoManager.destroy(),
      );
    }),
  ]);

  deviceInfo?.destroy();
  navigation?.destroy();
  recorderManager?.destroy();
  storageManagement?.destroy();
  notificationsManager?.destroy();

  await Promise.allSettled([
    destroyers,
    debug?.destroy(),
    updates?.destroy(),
    sessionManager?.destroy(),
    clipboardManager?.destroy(),
  ]);
};
