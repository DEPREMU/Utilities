import { EventHandler } from "@common";
import { WhatsAppQuotaInfo } from "@types";

type WhatsAppEventsRecord = {
  "quota-update": (quota: WhatsAppQuotaInfo) => void;
};

class WhatsAppEventsManager extends EventHandler<WhatsAppEventsRecord> {
  protected static instance: WhatsAppEventsManager;

  /**
   * Emits a quota-update event with updated WhatsApp quota and linking status.
   *
   * @param quota - Updated quota status object
   */
  public emitQuotaUpdate(quota: WhatsAppQuotaInfo): void {
    this.emit("quota-update", quota);
  }

  constructor() {
    if (WhatsAppEventsManager.instance) return WhatsAppEventsManager.instance;

    super();

    WhatsAppEventsManager.instance = this;
  }
}

export const whatsAppEvents = new WhatsAppEventsManager();
