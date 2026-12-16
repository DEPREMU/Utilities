import {
  Helper,
  Timers,
  REPLACERS,
  ExecuteOnce,
  ServiceClass,
  getValueState,
  getNotifications,
} from "@common";
import { Logger } from "../../TOP_LEVEL";
import { tTyped } from "../../translates";
import { AppState } from "react-native";
import { cloneDeep } from "lodash";
import * as DeviceInfo from "react-native-device-info";
import * as notifications from "expo-notifications";
import { storageManagement } from "../../services/storage";
import { VerifyNotification } from "./verifyNotification";
import { modalRef, navigation } from "@refs";
import notify, { Event, EventType } from "react-native-notify-kit";
import { PartialDeep, ReadonlyDeep } from "type-fest";
import { windowModule, NativeFunctionsModule } from "@modules";
import { Notification, Notifications, ReasonNotification } from "@types";
import { Actions } from "./actions";
import { getFormattedDate } from "@/utils/functions";

const logger = new Logger("ServicesNotifications");

type SendNotification = (
  notification: Omit<Notification, "id" | "timestamp">,
) => Promise<void>;

class NotificationsManager extends ServiceClass<never> {
  protected static instance: NotificationsManager;

  #notifications: Notifications = null as unknown as Notifications;

  #notifySent = {} as Record<ReasonNotification, string>;

  #handleNotificationActionEvent = async (event: Event) => {
    try {
      const notification = event.detail.notification;
      const notificationId = notification?.id;

      const reason = notification?.android?.channelId as
        ReasonNotification | undefined;
      if (!reason || !notificationId) return;
      if (
        event.type !== EventType.DISMISSED &&
        event.type !== EventType.ACTION_PRESS
      )
        return;

      if (event.detail.pressAction) {
        const pressAction = event.detail.pressAction;
        switch (pressAction.id as keyof typeof Actions.Actions) {
          case "dismiss":
            // Handle by itself
            break;
          case "pause":
            {
              const input = event.detail.input;
              const timeMinutes = input ? parseInt(input, 10) : NaN;

              if (isNaN(timeMinutes) || timeMinutes <= 0) return;

              const channelId = notification.android?.channelId ?? reason;

              const until = this.pauseNotification(reason, timeMinutes);
              const now = new Date();
              const untilDate = new Date(until);
              const isSameDay =
                now.getFullYear() === untilDate.getFullYear() &&
                now.getMonth() === untilDate.getMonth() &&
                now.getDate() === untilDate.getDate();

              await notify.displayNotification({
                id: notificationId,
                title: tTyped("notifications.notificationPausedTitle", {
                  reason,
                }),
                body: tTyped("notifications.notificationPausedBody", {
                  time: getFormattedDate(untilDate, undefined, {
                    ...(isSameDay ? {} : { dateStyle: "short" }),
                    timeStyle: "short",
                  }),
                }),
                android: {
                  channelId,
                  onlyAlertOnce: true,
                },
              });

              await Timers.sleep(10000);
            }
            break;
          case "stop":
            this.stopNotification(reason);
            break;
          case "installViaApp":
            await navigation.waitUntilInitialized();
            navigation.navigate("Settings", { installViaApp: true });
            break;
          case "updateNow":
            await navigation.waitUntilInitialized();
            navigation.navigate("Settings", { updateNow: true });
            break;

          default:
            break;
        }
      }

      await notificationsManager.removeNotification({
        reason,
        id: notificationId,
      });
    } catch {
      // Ignore errors
    }
  };

  #setupNotificationHandlers = () => {
    if (REPLACERS.isWeb) return;

    notifications.setNotificationHandler({
      handleNotification: async () => ({
        shouldShowList: true,
        shouldSetBadge: false,
        shouldPlaySound: true,
        shouldShowBanner: true,
      }),
    });

    notify.onBackgroundEvent(async (event) => {
      await this.#handleNotificationActionEvent(event);
    });

    notify.onForegroundEvent(async (event) => {
      await this.#handleNotificationActionEvent(event);
    });
  };

  public getNotifications = (): Notifications => {
    return cloneDeep(this.#notifications);
  };

  public getNotification = <T extends ReasonNotification>(
    reason: T,
  ): Notifications[T] => {
    const notificationsData = this.#notifications;

    if (!notificationsData[reason])
      throw new Error(
        `Error while getting the notification data of: "${reason}"`,
      );

    return cloneDeep(notificationsData[reason]);
  };

  public editNotifications = (
    data:
      | PartialDeep<Notifications>
      | ((prev: ReadonlyDeep<Notifications>) => PartialDeep<Notifications>),
  ): void => {
    const prevData = cloneDeep(this.#notifications);

    const newData = Helper.Object.merge(
      prevData,
      getValueState(data as never, () => prevData),
    );

    if (!Helper.Object.isEqualObj(prevData, newData))
      throw new Error(
        `Notifications do not match the structure.\n${JSON.stringify({ prevData, newData }, null, 2)}`,
      );

    this.#notifications = newData;

    storageManagement.save("NOTIFICATIONS", this.#notifications);
  };

  public removeNotification = async (remove: {
    id?: string;
    reason?: ReasonNotification;
  }) => {
    if (REPLACERS.isWeb) return;

    if (remove.id) await notify.cancelDisplayedNotification(remove.id);

    if (remove.reason) {
      const id = this.#notifySent[remove.reason];
      if (id) await notify.cancelDisplayedNotification(id);

      delete this.#notifySent[remove.reason];
    }
  };

  private isNotificationPaused<T extends ReasonNotification>(
    notification: Notifications[T],
    reasonNotification: T,
  ): boolean {
    if (reasonNotification !== "streamers" && notification.paused.isPaused) {
      const timePaused = notification.paused.timePaused || 0;
      if (Date.now() < timePaused) return true;

      this.editNotifications({
        [reasonNotification]: {
          paused: {
            isPaused: false,
            timePaused: -1,
          },
        },
      });
    }

    return false;
  }

  private stopNotification<T extends ReasonNotification>(reason: T) {
    this.editNotifications({ [reason]: { enabled: false } });
  }

  private pauseNotification<T extends ReasonNotification>(
    reason: T,
    time: number,
  ) {
    const until = Date.now() + time * 60 * 1000;

    this.editNotifications({
      [reason]: {
        paused: { isPaused: true, timePaused: until },
      },
    });

    return until;
  }

  public async sendSnackBarNotify<T extends ReasonNotification>(
    notification: Notifications[T],
    message: string,
  ) {
    if (
      storageManagement.hasUI &&
      !notification.behavior.onlyWhen.screenOff &&
      !notification.behavior.onlyWhen.appInBackground &&
      (REPLACERS.isNative
        ? !notification.behavior.onlyWhen.connectedToPower ||
          (await DeviceInfo.isBatteryCharging())
        : true)
    )
      modalRef.openSnackBar?.(message, 8000);
  }

  public sendNotification: SendNotification = async (notification) => {
    await storageManagement.waitUntilInitialized();
    const localNotification = this.getNotification(
      notification.reasonNotification,
    );

    if (!localNotification.enabled) return;

    if (
      this.isNotificationPaused(
        localNotification,
        notification.reasonNotification,
      )
    )
      return;

    if (AppState.currentState === "active") {
      this.sendSnackBarNotify(
        localNotification,
        [notification.title, notification.message].join("\n"),
      );

      return;
    }

    const verify = await VerifyNotification.create(localNotification);

    if (verify.specificHours()) return;

    if (REPLACERS.isWeb) {
      windowModule.notification.send({
        body: notification.message,
        title: notification.title,
        actions: notification.actions?.map((action) => ({
          type: "button",
          text: action.title,
        })),
        closeButtonText: tTyped("common.close"),
        reasonNotification: notification.reasonNotification,
      });

      return;
    } else {
      try {
        const isDND = await NativeFunctionsModule.isDoNotDisturbEnabled();

        if (verify.screenOff()) return;

        if (
          verify.aggressive(!!this.#notifySent[notification.reasonNotification])
        )
          return;

        if (verify.notInDND(isDND)) return;

        if (verify.appInBackground()) return;

        if (await verify.connectedToPower()) return;

        if (verify.bypassDND(isDND)) {
          const result = await NativeFunctionsModule.disableDoNotDisturb();
          if (result === "PERMISSION_REQUIRED")
            this.editNotifications({
              [notification.reasonNotification]: {
                behavior: { bypassDoNotDisturb: false },
              },
            });
        }

        await this.removeNotification({
          reason: notification.reasonNotification,
        });

        const { title, message, actions, data, channelId } = notification;
        const notificationId = await notify.displayNotification({
          data,
          title,
          body: message,
          android: { actions, channelId },
        });

        this.#notifySent[notification.reasonNotification] = notificationId;

        if (verify.bypassDND(isDND))
          Timers.setTimeout(
            () => NativeFunctionsModule.enableDoNotDisturb(),
            1500,
          );
      } catch (error) {
        logger.error("Error sending native notification", error);
      }
    }
  };

  override async _init(): Promise<void> {
    if (REPLACERS.isNative) this.#setupNotificationHandlers();

    const notificationsData = await ExecuteOnce.execute(
      "initializeNotificationsStorage",
      undefined,
      async (): Promise<Notifications> => {
        await storageManagement.waitUntilInitialized();
        const notificationsData = storageManagement.get("NOTIFICATIONS");

        const newNotifications = getNotifications();

        if (Helper.Object.isEqualObj(newNotifications, notificationsData))
          return notificationsData;

        const { status } = await notifications.requestPermissionsAsync();
        newNotifications.allNotifications.enabled =
          status === notifications.PermissionStatus.GRANTED;

        storageManagement.save("NOTIFICATIONS", newNotifications);
        return newNotifications;
      },
    );

    this.#notifications = notificationsData;
  }

  public toggleNotification = async <T extends ReasonNotification>(
    reason: T,
  ) => {
    const { deviceInfo, EventsDeviceInfo } = await import("../deviceInfo");

    await deviceInfo.waitUntilInitialized();

    this.editNotifications({
      [reason]: { enabled: !this.#notifications[reason].enabled },
    });

    const getListenerNameDeviceInfo = (reason: ReasonNotification) => {
      switch (reason) {
        case "locationEnabled":
          return EventsDeviceInfo.verifyLocation;
        case "batteryAlerts":
          return EventsDeviceInfo.batteryAlerts;
        case "noInternetConnection":
          return EventsDeviceInfo.hasInternetChange;
        default:
          return null;
      }
    };

    const event = getListenerNameDeviceInfo(reason);
    if (!event) return;

    if (this.getNotification(reason).enabled)
      await deviceInfo.initListener(event);
    else deviceInfo.removeListener(event);
  };

  override destroy() {
    super.destroy();
  }

  constructor() {
    if (NotificationsManager.instance) return NotificationsManager.instance;

    super();
    this._reInit();

    NotificationsManager.instance = this;
  }
}

export const notificationsManager = new NotificationsManager();
