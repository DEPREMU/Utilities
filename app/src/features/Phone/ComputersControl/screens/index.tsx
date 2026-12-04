import {
  tTyped,
  Logger,
  Network,
  deviceInfo,
  navigation,
  EventsDeviceInfo,
} from "@utils";
import axios from "axios";
import { modalRef } from "@refs";
import ComputerItem from "../components/ComputerItem";
import { cloneDeep } from "lodash";
import { useLanguage } from "@context/LanguageContext";
import { Timers, REPLACERS } from "@common";
import Zeroconf, { Service } from "react-native-zeroconf";
import { useStylesComputerControl } from "@screens/Phone/ComputersControl/styles/useStylesComputerControl";
import { AdvertisementTXT, Screens } from "@types";
import Animated, { LinearTransition } from "react-native-reanimated";
import { ActivityIndicator, Text, FAB } from "react-native-paper";
// eslint-disable-next-line react-native/split-platform-components
import { View, PermissionsAndroid, Platform, Permission } from "react-native";
import React, { useCallback, useEffect, useRef, useState } from "react";

const logger = new Logger("PhoneComputersControl");

export type Device = ServiceAdvertisementTXT & {
  url: string;
  deviceId: string;
};
type ServiceAdvertisementTXT = Service & { txt: AdvertisementTXT };

export type ExecuteCommandOnDevice = (
  baseUrl: string,
  deviceId: string,
  command: "turn-off-computer" | "restart-computer",
) => Promise<void>;

const getUrl = (host: string, port: number): string => {
  return `http://${host}:${port}/status`;
};

const tryUrls = async (
  service: ServiceAdvertisementTXT,
): Promise<string | null> => {
  const candidates = [
    getUrl(service.host, service.port),
    service.txt?.lanIP ? getUrl(service.txt.lanIP, service.port) : "",
    ...(service.addresses?.map((addr) => getUrl(addr, service.port)) ?? []),
  ]
    .filter((url) => !!url?.match(/^http:\/\/\d+\.\d+\.\d+\.\d+:\d+\/status$/))
    .filter((v, i, a) => a.indexOf(v) === i);

  const controller = new AbortController();

  return (
    (
      await Promise.allSettled(
        candidates.map(async (url) => {
          if (await Network.isOnlineUrl(url, "get", 5000, controller.signal)) {
            controller.abort();
            return url;
          } else throw new Error(`Url ${url} is not reachable`);
        }),
      )
    )
      .find((url) => url.status === "fulfilled")
      ?.value.replace("/status", "") || null
  );
};

const devicesDev: Device[] = Array.from({ length: 5 }).map((_, i) => {
  const ip = `192.168.1.${100 + i}`;

  const name = "Test-PC" + i;

  return {
    url: `http://${ip}:3000`,
    name,
    host: ip,
    ipv4: [],
    ipv6: [],
    port: 3000,
    deviceId: `test-device-id ${name}`,
    fullName: `${name}._http._tcp.local.`,
    addresses: [ip],
    txt: {
      lanIP: ip,
      deviceId: "test-device-id",
    },
  };
});

const ComputerControl: React.FC<Screens["ComputerControl"]> = () => {
  const { t } = useLanguage();
  const { styles, colors } = useStylesComputerControl();

  const [devices, setDevices] = useState<Device[]>(
    REPLACERS.isDev ? devicesDev : [],
  );
  const [loading, setLoading] = useState<boolean>(false);
  const [scanning, setScanning] = useState<boolean>(false);

  const zeroconfRef = useRef<Zeroconf | null>(null);
  const scanningRef = useRef<boolean>(false);
  const devicesRef = useRef<Device[]>(devices);
  devicesRef.current = devices;

  const reScanTimeoutRef = useRef<number | null>(null);
  const reScanPauseTimeoutRef = useRef<number | null>(null);
  const verifyDevicesIntervalRef = useRef<number | null>(null);

  const getZeroconf = useCallback((): Zeroconf => {
    if (!zeroconfRef.current) {
      zeroconfRef.current = new Zeroconf();
    }
    return zeroconfRef.current;
  }, []);

  const clearTimeouts = useCallback(() => {
    Timers.clearTimeout(reScanTimeoutRef.current);
    reScanTimeoutRef.current = null;
    Timers.clearTimeout(reScanPauseTimeoutRef.current);
    reScanPauseTimeoutRef.current = null;
  }, []);

  const handleZeroconfStop = useCallback(() => {
    logger.log("Scan stopped");
    scanningRef.current = false;
    setScanning(false);
  }, []);

  const stopAll = useCallback(() => {
    clearTimeouts();
    scanningRef.current = false;
    setLoading(false);
    setScanning(false);
    getZeroconf().stop("DNSSD");
  }, [clearTimeouts, getZeroconf]);

  const scanNetwork = useCallback(() => {
    if (scanningRef.current) return;

    scanningRef.current = true;
    setScanning(true);
    setLoading(true);

    getZeroconf().scan({
      type: "http",
      domain: "local.",
      protocol: "tcp",
      implType: "DNSSD",
      resolveTimeout: 10,
    });
  }, [getZeroconf]);

  const startReScanCycle = useCallback(() => {
    clearTimeouts();
    scanNetwork();

    reScanTimeoutRef.current = Timers.setTimeout(() => {
      scanningRef.current = false;
      setScanning(false);
      getZeroconf().stop("DNSSD");
      reScanPauseTimeoutRef.current = Timers.setTimeout(() => {
        startReScanCycle();
      }, 1000);
    }, 10000);
  }, [clearTimeouts, getZeroconf, scanNetwork]);

  const executeCommandOnDevice = useCallback<ExecuteCommandOnDevice>(
    async (baseUrl, deviceId, command) => {
      let success = false;
      try {
        const res = await axios.post<{ success: boolean }>(
          `${baseUrl}/${command}`,
          { deviceId },
          { timeout: 5000 },
        );
        success = res?.data?.success;
      } catch (error) {
        logger.error(
          `Error sending "${command}" command to "${baseUrl}":`,
          error,
        );
      }
      let translate: "turnOff" | "restart" = "restart";
      if (command === "turn-off-computer") translate = "turnOff";

      modalRef.openSnackBar?.(
        tTyped(
          success
            ? `terminalCommands.${translate}CommandSent`
            : `terminalCommands.${translate}CommandFailed`,
        ),
        5000,
      );
    },
    [],
  );

  const renderItem = useCallback(
    ({ item }: { item: Device }) => {
      return (
        <ComputerItem
          item={item}
          executeCommandOnDevice={executeCommandOnDevice}
        />
      );
    },
    [executeCommandOnDevice],
  );

  const renderEmpty = useCallback(() => {
    if (scanning && loading)
      return (
        <View style={styles.flexCenter}>
          <ActivityIndicator animating size="large" />
          <Text style={styles.subtitle}>
            {t("computerControl.searchingDevices")}
          </Text>
        </View>
      );

    return (
      <Text style={styles.subtitle}>{t("computerControl.noDevices")}</Text>
    );
  }, [styles.subtitle, t, scanning, loading, styles.flexCenter]);

  const keyExtractor = useCallback((item: Device) => item.deviceId, []);

  const startVerifyDevicesInterval = useCallback(() => {
    Timers.clearInterval(verifyDevicesIntervalRef.current);
    verifyDevicesIntervalRef.current = Timers.setInterval(async () => {
      const currentDevices = cloneDeep(devicesRef.current);
      if (currentDevices.length === 0) return;

      const results = await Promise.all(
        currentDevices.map(async (device) => {
          const isMockDevDevice =
            REPLACERS.isDev && device.deviceId.startsWith("test-device-id ");
          const newUrl = isMockDevDevice ? device.url : await tryUrls(device);
          return { deviceId: device.deviceId, newUrl, device };
        }),
      );

      const updatesById = new Map(
        results.map((result) => [result.deviceId, result]),
      );
      const previousIds = new Set(currentDevices.map((d) => d.deviceId));

      setDevices((prev) => {
        let hasChanges = false;
        const next = prev
          .map((device) => {
            if (!previousIds.has(device.deviceId)) return device;

            const result = updatesById.get(device.deviceId);
            if (!result?.newUrl) {
              hasChanges = true;
              return null;
            }

            if (result.newUrl === device.url) return device;

            hasChanges = true;
            return { ...device, url: result.newUrl };
          })
          .filter((device): device is Device => !!device);

        return hasChanges ? next : prev;
      });
    }, 10000);
  }, []);

  useEffect(() => {
    let isMounted = true;

    const requestPermissions = async (): Promise<boolean> => {
      if (Platform.OS !== "android") return true;

      try {
        const permissionsToRequest: Permission[] = [];

        if (Number(Platform.Version) >= 33) {
          permissionsToRequest.push(
            PermissionsAndroid.PERMISSIONS.NEARBY_WIFI_DEVICES,
          );
        }

        permissionsToRequest.push(
          PermissionsAndroid.PERMISSIONS.ACCESS_FINE_LOCATION,
          PermissionsAndroid.PERMISSIONS.ACCESS_COARSE_LOCATION,
        );

        const granted =
          await PermissionsAndroid.requestMultiple(permissionsToRequest);

        const locationGranted =
          granted[PermissionsAndroid.PERMISSIONS.ACCESS_FINE_LOCATION] ===
            PermissionsAndroid.RESULTS.GRANTED &&
          granted[PermissionsAndroid.PERMISSIONS.ACCESS_COARSE_LOCATION] ===
            PermissionsAndroid.RESULTS.GRANTED;

        const nearbyGranted =
          Number(Platform.Version) >= 33
            ? granted[PermissionsAndroid.PERMISSIONS.NEARBY_WIFI_DEVICES] ===
              PermissionsAndroid.RESULTS.GRANTED
            : true;

        const isGranted = locationGranted && nearbyGranted;

        if (!isGranted) {
          logger.error(
            "Location permissions not granted, cannot scan for devices",
          );
          modalRef.openSnackBar?.(
            tTyped("permissions.locationPermissionMessage"),
            3000,
          );
        }

        return isGranted;
      } catch (err) {
        logger.error(
          "Error while requesting permissions",
          err instanceof Error ? err.message : err,
        );
        return false;
      }
    };

    requestPermissions().then((granted) => {
      if (!isMounted) return;
      if (granted) {
        startReScanCycle();
        startVerifyDevicesInterval();
      } else {
        navigation.replace("Home");
      }
    });

    const handleResolved = async (_: Service) => {
      const service = _ as ServiceAdvertisementTXT;
      if (!service.txt?.deviceId) return;

      const validUrl = await tryUrls(service);
      if (!validUrl) {
        logger.error("Could not find a valid service for", service.name);
        return;
      }
      if (!isMounted) return;

      setLoading(false);
      setDevices((prev) => {
        const existing = prev.find((d) => d.deviceId === service.txt.deviceId);
        if (existing) {
          if (existing.url === validUrl) return prev;

          return prev.map((device) =>
            device.deviceId === service.txt.deviceId
              ? { ...device, url: validUrl }
              : device,
          );
        }

        return [
          ...prev,
          {
            ...service,
            name: service.name.split(" ")[0],
            url: validUrl,
            deviceId: service.txt.deviceId,
          },
        ];
      });
    };

    const handleRemoved = (name: string) => {
      if (!isMounted) return;
      const shortName = name.split(" ")[0];
      setDevices((prev) => {
        const next = prev.filter(
          (device) =>
            device.name !== shortName &&
            !device.fullName?.startsWith(`${name}.`),
        );
        return next.length === prev.length ? prev : next;
      });
    };

    const currentZeroconf = getZeroconf();
    currentZeroconf.on("stop", handleZeroconfStop);
    currentZeroconf.on("resolved", handleResolved);
    currentZeroconf.on("remove", handleRemoved);
    currentZeroconf.on("error", (err) => {
      logger.error("Zeroconf error:", err?.message ?? err);
      currentZeroconf.stop("DNSSD");
    });

    const appStateListener = deviceInfo.addEventListener(
      EventsDeviceInfo.appStateChange,
      (newState) => {
        if (newState === "active") {
          if (!scanningRef.current) startReScanCycle();
          startVerifyDevicesInterval();
        } else {
          stopAll();
          Timers.clearInterval(verifyDevicesIntervalRef.current);
          verifyDevicesIntervalRef.current = null;
        }
      },
    );

    return () => {
      isMounted = false;
      clearTimeouts();
      Timers.clearInterval(verifyDevicesIntervalRef.current);
      verifyDevicesIntervalRef.current = null;

      appStateListener.remove();
      currentZeroconf.stop("DNSSD");
      currentZeroconf.removeAllListeners();
      currentZeroconf.removeDeviceListeners();
    };
  }, [
    clearTimeouts,
    getZeroconf,
    handleZeroconfStop,
    startReScanCycle,
    startVerifyDevicesInterval,
    stopAll,
  ]);

  return (
    <View style={styles.container}>
      <Text variant="headlineMedium" style={styles.title}>
        {t("computerControl.title")}
      </Text>

      <Animated.FlatList
        data={devices}
        style={styles.scrollViewContainer}
        layout={LinearTransition.duration(300).springify()}
        renderItem={renderItem}
        keyExtractor={keyExtractor}
        ListEmptyComponent={renderEmpty}
        contentContainerStyle={styles.scrollViewContentContainer}
      />

      <FAB
        animated
        icon={scanning ? "refresh" : "magnify"}
        style={styles.FAB}
        color={colors.primary}
        label={scanning ? t("computerControl.scanning") : t("labels.search")}
        loading={scanning}
        onPress={startReScanCycle}
        disabled={scanning}
      />
    </View>
  );
};

export default ComputerControl;
