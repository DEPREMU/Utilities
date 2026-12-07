import {
  windowModule,
  keyboardModule,
  BackgroundModule,
} from "@/utils/modules";
import {
  Timers,
  Helper,
  REPLACERS,
  Pagination,
  ServerFetch,
  ClipboardStorage,
} from "@common";
import { Logger } from "@/utils/TOP_LEVEL";
import { cloneDeep } from "lodash";
import { deviceInfo } from "../deviceInfo";
import { ClipboardItem } from "@types";
import { getRandomUUID } from "@/utils/cross";
import { sessionManager } from "../session";
import { storageManagement } from "../storage";
import { ClipboardWebSocket } from "./websocket";

const logger = new Logger("ServicesClipboardData");

const getItemWithMaxSize = (
  item: ClipboardItem,
  maxSize: number,
): ClipboardItem => {
  if (maxSize <= 0 || item.content.length <= maxSize) return item;

  return { ...item, content: item.content.slice(0, maxSize) };
};

export class DataClipboard extends ClipboardWebSocket {
  protected clipboardData: ClipboardStorage;

  protected updatedItems: boolean = false;
  override listItemsClipboard: ClipboardItem[] = [];
  protected listItemsClipboardNoInternet: ClipboardItem[] = [];

  protected syncClipboardSuggestionsToModule = () => {
    const func = REPLACERS.isNative
      ? keyboardModule.setClipboardSuggestions
      : windowModule.clipboard.setHistory;
    func?.(this.listItemsClipboard);
    this.updatedItems = false;
  };

  public getClipboardData = () => cloneDeep(this.clipboardData);

  public existsInClipboard = (content: string) =>
    this.listItemsClipboard.some((item) => item.content === content);

  #lastItemInsertItem = "";
  public handleInsertItem = (content: string) => {
    if (
      !content ||
      content === this.#lastItemInsertItem ||
      this.existsInClipboard(content)
    )
      return;
    this.#lastItemInsertItem = content;

    if (
      !deviceInfo.hasInternet ||
      !sessionManager.getSessionData().isLoggedIn
    ) {
      const newItem: ClipboardItem = { id: getRandomUUID(), content };
      this.listItemsClipboardNoInternet.push(newItem);
      this.addItemToClipboard(newItem);
    } else {
      const maxChars = this.clipboardData.maxCharsInItem;

      this.sendMessage({
        type: "add-new-item",
        content:
          maxChars > 0 && content.length > maxChars
            ? content.slice(0, maxChars)
            : content,
      });
    }
  };

  override addItemToClipboard = async (
    item: ClipboardItem | ClipboardItem[],
  ) => {
    const isArray = Array.isArray(item);

    let newItems = this.listItemsClipboard.filter((i) =>
      isArray
        ? !item.some((it) => it.content === i.content)
        : i.content !== item.content,
    );

    if (isArray) {
      item.reverse().forEach((it) => {
        if (!it) return;

        newItems.unshift(
          getItemWithMaxSize(it, this.clipboardData.maxCharsInItem),
        );
      });
    } else
      newItems.unshift(
        getItemWithMaxSize(item, this.clipboardData.maxCharsInItem),
      );

    if (newItems.length > this.clipboardData.maxClipboardItems)
      newItems = newItems.slice(0, this.clipboardData.maxClipboardItems);

    this.listItemsClipboard = newItems;
    this.updatedItems = true;

    this.emit("items-updated", this.listItemsClipboard);
  };

  private initClipboardItems = async () => {
    const { userData, sessionToken } = sessionManager.getSessionData();
    if (!userData?.userId || !sessionToken) return;

    const deviceId = storageManagement.get("DEVICE_ID");

    if (!sessionToken) return;

    const pagination = new Pagination(
      async (lastId) => {
        const res = await ServerFetch.get(
          "/clipboard/:deviceId{/:lastId}",
          { params: { deviceId, lastId: lastId ?? undefined }, query: {} },
          sessionToken,
        );

        if ("error" in res.data) {
          logger.error("Error fetching clipboard items:", res.data.error);
          return [];
        }

        return res.data.clipboardItems;
      },
      (currentData, addId, isLatest) => {
        if (currentData.length === 0) return isLatest();

        addId(currentData[currentData.length - 1].id);
      },
      { take: 10 },
    );

    while (
      this.listItemsClipboard.length < this.clipboardData.maxClipboardItems &&
      (await pagination.next())
    ) {
      await this.addItemToClipboard(
        pagination.currentData
          .filter((item) => !!item.content)
          .slice(
            0,
            this.clipboardData.maxClipboardItems -
              this.listItemsClipboard.length,
          )
          .map((item) => ({
            id: item.id,
            content: item.content,
          })),
      );
    }
  };

  async #toggleClipboardEnabled() {
    const { clipboardManager } = await import(".");

    if (this.clipboardData.enabled) {
      await clipboardManager.destroy();
      if (REPLACERS.isNative) BackgroundModule.stopClipboardService();
    } else {
      if (REPLACERS.isNative) BackgroundModule.startClipboardService();
      await clipboardManager._reInit();
    }
  }

  protected syncWebClipboardListeners(): void {}

  public setClipboardData = (data: Partial<ClipboardStorage>) => {
    this.clipboardData = Helper.Object.merge(this.clipboardData, data);

    if (typeof data?.enabled === "boolean") this.#toggleClipboardEnabled();
    else if (typeof data?.webSyncMode === "string") {
      this.syncWebClipboardListeners();
    }

    storageManagement.save("CLIPBOARD", this.clipboardData);
  };

  override async _init(): Promise<void> {
    try {
      await super._init();

      this.clipboardData = storageManagement.get("CLIPBOARD");

      const data: ClipboardStorage = {
        enabled: true,
        webSyncMode: "doubleCtrlC",
        maxCharsInItem: -1,
        maxClipboardItems: 10,
      };

      if (!Helper.Object.isEqualObj(data, this.clipboardData)) {
        this.clipboardData = Helper.Object.merge(
          data,
          this.clipboardData || {},
        );
        storageManagement.save("CLIPBOARD", data);
      }

      if (!this.clipboardData.enabled) return this.destroy();

      if (REPLACERS.isNative)
        Timers.setTimeout(() => {
          BackgroundModule.startClipboardService();
        }, 10000);

      const { isLoggedIn } = sessionManager.getSessionData();
      if (!isLoggedIn) return;

      this.initClipboardItems();
    } catch (error) {
      logger.error("Error initializing data", error);
    }
  }

  override async resume(): Promise<void> {
    await super.resume();
  }

  override async suspend(): Promise<void> {
    await super.suspend();
  }

  override async destroy(): Promise<void> {
    await super.destroy();

    this.updatedItems = false;
    this.clipboardData = null as unknown as ClipboardStorage;
    this.listItemsClipboard = [];
    this.#lastItemInsertItem = "";
    this.listItemsClipboardNoInternet = [];

    if (REPLACERS.isWeb) windowModule.clipboard.setHistory([]);
  }

  constructor() {
    super();
    this.clipboardData = null as unknown as ClipboardStorage;
  }
}
