import { Logger } from "../TOP_LEVEL";
import { ResponseDebugAppAlive } from "@types";
import { Timers, REPLACERS, DEBUG_SETTINGS, ServiceClass } from "@common";

const logger = new Logger("DebugService");

type ListenersDebug = {
  appAliveCheck:
    | ((status: "sent") => void)
    | ((status: "error", error: Error) => void)
    | ((status: "result", result: ResponseDebugAppAlive | null) => void);
};

class Debug extends ServiceClass<ListenersDebug> {
  protected static instance: Debug;

  #getDefaultSettings(): DEBUG_SETTINGS {
    return {
      appAliveCheck: false,
    };
  }

  #intervals: Record<keyof ListenersDebug, number | null> = {
    appAliveCheck: null,
  };

  public getSettings = async () => {
    const { storageManagement } = await import("@utils");
    return storageManagement.get("DEBUG") || this.#getDefaultSettings();
  };

  #appAliveCheck = {
    timer: 60 * 1000,
    func: async () => {
      const { ServerFetch, getDevicePushToken, storageManagement } =
        await import("@utils");

      const pushToken = await getDevicePushToken();

      this.emit("appAliveCheck", "sent");
      try {
        const res = await ServerFetch.get(
          "/info/appAlive/:deviceId/:pushToken",
          {
            params: {
              deviceId: storageManagement.get("DEVICE_ID"),
              pushToken,
            },
          },
        );
        logger.log("App alive check result:", res.ok);
        this.emit("appAliveCheck", "result", {
          success: res.ok,
          timestamp: new Date().toISOString(),
        });
      } catch (error) {
        logger.error("Error occurred while checking app alive status:", error);
        this.emit(
          "appAliveCheck",
          "error",
          error instanceof Error ? error : new Error(String(error)),
        );
      }
    },
  };

  public async toggleInterval(name: keyof ListenersDebug): Promise<boolean> {
    const { storageManagement } = await import("@utils");

    switch (name) {
      case "appAliveCheck": {
        const exists = typeof this.#intervals[name] === "number";

        if (exists) {
          Timers.clearInterval(this.#intervals[name]);
          this.#intervals[name] = null;
        } else {
          this.#intervals[name] = Timers.setInterval(
            this.#appAliveCheck.func,
            this.#appAliveCheck.timer,
          );
        }
        const prevSettings =
          storageManagement.get("DEBUG") || this.#getDefaultSettings();
        prevSettings.appAliveCheck = !exists;
        storageManagement.save("DEBUG", prevSettings);

        return !exists;
      }
      default:
        return false;
    }
  }

  private _initAppAliveCheck = async () => {
    const { storageManagement } = await import("@utils");
    const debugSettings: DEBUG_SETTINGS =
      storageManagement.get("DEBUG") || this.#getDefaultSettings();

    if (!debugSettings.appAliveCheck) return;

    this.#intervals.appAliveCheck = Timers.setInterval(
      this.#appAliveCheck.func,
      this.#appAliveCheck.timer,
    );
  };

  override async _init(): Promise<void> {
    const { storageManagement } = await import("./storage");

    try {
      await storageManagement.waitUntilInitialized();
      const data = storageManagement.get("DEBUG");
      if (!data) {
        storageManagement.save("DEBUG", this.#getDefaultSettings());
      }
      await Timers.sleep(1000);

      await Promise.all([this._initAppAliveCheck()]);
    } catch (error) {
      logger.error(
        "Error initializing Debug service",
        error instanceof Error ? error.message : String(error),
      );
    }
  }

  override async destroy() {
    Timers.clearInterval(...Object.values(this.#intervals));
    super.destroy();
  }

  constructor() {
    if (Debug.instance) return Debug.instance;

    super();
    this._reInit();

    Debug.instance = this;
  }
}

export const debug: Debug | null = REPLACERS.isProduction ? null : new Debug();
