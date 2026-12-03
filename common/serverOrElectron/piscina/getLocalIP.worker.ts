import os from "os";
import fs from "fs";
import { execFile } from "child_process";
import { REPLACERS } from "@commonSrc/both/REPLACERS";

const COMMAND_TIMEOUT_MS = 4500;
const MAX_BUFFER_BYTES = 4 * 1024 * 1024;

type InterfaceKind = "ethernet" | "wifi" | "virtual" | "vpn" | "other";
type IpOriginTier = "preferred" | "other";

interface IpCandidate {
  address: string;
  prefixLength: number;
  interfaceIndex: number;
  interfaceName: string;
  kind: InterfaceKind;
  isPhysical: boolean;
  isVpn: boolean;
  hasDefaultRoute: boolean;
  combinedMetric: number;
  isPrivateRfc1918: boolean;
  originTier: IpOriginTier;
}

interface WinNetAdapter {
  ifIndex?: number;
  InterfaceIndex?: number;
  Name?: string;
  InterfaceDescription?: string;
  DriverDescription?: string;
  Status?: string | number;
  MediaConnectionState?: string | number;
  Virtual?: boolean;
  HardwareInterface?: boolean;
  ConnectorPresent?: boolean;
  NdisPhysicalMedium?: string | number;
  InterfaceType?: number;
}

interface WinNetIPAddress {
  InterfaceIndex?: number;
  IPAddress?: string;
  PrefixLength?: number;
  AddressState?: string | number;
  PrefixOrigin?: string | number;
  SuffixOrigin?: string | number;
}

interface WinNetRoute {
  InterfaceIndex?: number;
  DestinationPrefix?: string;
  NextHop?: string;
  RouteMetric?: number;
  InterfaceMetric?: number;
}

interface WinNetIPInterface {
  InterfaceIndex?: number;
  InterfaceMetric?: number;
  ConnectionState?: string | number;
  Dhcp?: string | number;
}

interface WinNetworkPayload {
  adapters?: WinNetAdapter[] | WinNetAdapter | null;
  addresses?: WinNetIPAddress[] | WinNetIPAddress | null;
  routes?: WinNetRoute[] | WinNetRoute | null;
  ipInterfaces?: WinNetIPInterface[] | WinNetIPInterface | null;
}

interface LinuxAddrInfo {
  family?: string;
  local?: string;
  prefixlen?: number;
  scope?: string;
  dynamic?: boolean;
  deprecated?: boolean;
  tentative?: boolean;
  dadfailed?: boolean;
}

interface LinuxAddressEntry {
  ifindex?: number;
  ifname?: string;
  flags?: string[];
  operstate?: string;
  link_type?: string;
  addr_info?: LinuxAddrInfo[];
}

interface LinuxRouteEntry {
  dst?: string;
  gateway?: string;
  dev?: string;
  oif?: number;
  metric?: number;
}

interface LinuxLinkInfo {
  info_kind?: string;
}

interface LinuxLinkEntry {
  ifindex?: number;
  ifname?: string;
  flags?: string[];
  operstate?: string;
  link_type?: string;
  linkinfo?: LinuxLinkInfo;
}

const VPN_TEXT_REGEX =
  /\b(wireguard|openvpn|wintun|tap-windows|tailscale|zerotier|nordlynx|mullvad|protonvpn|anyconnect|cisco|fortinet|forticlient|globalprotect|palo alto|pulse secure|cloudflare warp|hamachi|radmin|vpn|pptp|l2tp|sstp|ikev2|ipsec)\b/i;

const VPN_IFNAME_REGEX = /^(wg|tun|tap|ppp|tailscale|zt|utun)\d*$/i;

const VIRTUAL_TEXT_REGEX =
  /\b(wsl|hyper-v|vethernet|docker|veth|virbr|vmnet|vboxnet|vmware|virtualbox|virtual|loopback|teredo|isatap|6to4|npcap|qemu|kvm)\b/i;

const VIRTUAL_IFNAME_REGEX =
  /^(lo|docker\d*|br-[a-z0-9]+|veth[a-z0-9]*|virbr\d*|vmnet\d*|vboxnet\d*|wsl\d*)$/i;

const WIFI_TEXT_REGEX = /\b(wi-?fi|wireless|802\.11|wlan)\b/i;

const VIRTUAL_LINUX_KINDS = new Set([
  "bridge",
  "veth",
  "dummy",
  "macvlan",
  "ipvlan",
  "vxlan",
  "bond",
  "team",
  "vlan",
  "nlmon",
]);

const VPN_LINUX_KINDS = new Set([
  "tun",
  "tap",
  "wireguard",
  "wg",
  "xfrm",
  "ppp",
  "gre",
  "ipip",
  "sit",
]);

const VPN_LINUX_LINK_TYPES = new Set([
  "none",
  "tunnel",
  "ppp",
  "gre",
  "ipip",
  "sit",
  "wireguard",
]);

const normalizeArray = <T>(value: T[] | T | null | undefined): T[] => {
  if (Array.isArray(value)) return value;
  if (value === null || value === undefined) return [];
  return [value];
};

const parseIPv4ToInt = (ip: string): number | null => {
  const trimmed = ip.trim();
  const parts = trimmed.split(".");
  if (parts.length !== 4) return null;

  let result = 0;
  for (const part of parts) {
    if (!/^(0|[1-9]\d{0,2})$/.test(part)) return null;
    const octet = Number(part);
    if (octet < 0 || octet > 255) return null;
    result = ((result << 8) | octet) >>> 0;
  }

  return result;
};

const isRfc1918 = (ipInt: number): boolean => {
  const firstOctet = (ipInt >>> 24) & 0xff;
  const secondOctet = (ipInt >>> 16) & 0xff;

  if (firstOctet === 10) return true;
  if (firstOctet === 172 && secondOctet >= 16 && secondOctet <= 31) return true;
  if (firstOctet === 192 && secondOctet === 168) return true;
  return false;
};

const isValidLanIPv4 = (ip: string, prefixLength: number): boolean => {
  if (
    !Number.isInteger(prefixLength) ||
    prefixLength < 1 ||
    prefixLength > 32
  ) {
    return false;
  }

  const ipInt = parseIPv4ToInt(ip);
  if (ipInt === null) return false;

  const firstOctet = (ipInt >>> 24) & 0xff;
  const secondOctet = (ipInt >>> 16) & 0xff;

  // Exclude 0.0.0.0/8 (unspecified), 127.0.0.0/8 (loopback),
  // 169.254.0.0/16 (link-local), 224.0.0.0/4 (multicast), 240.0.0.0/4 (reserved/broadcast).
  if (firstOctet === 0 || firstOctet === 127 || firstOctet >= 224) {
    return false;
  }
  if (firstOctet === 169 && secondOctet === 254) {
    return false;
  }

  if (prefixLength < 31) {
    const mask = (0xffffffff << (32 - prefixLength)) >>> 0;
    const network = (ipInt & mask) >>> 0;
    const broadcast = (network | (~mask >>> 0)) >>> 0;
    if (ipInt === network || ipInt === broadcast) {
      return false;
    }
  }

  return true;
};

const getCandidateTier = (candidate: IpCandidate): number => {
  if (candidate.isPhysical && !candidate.isVpn) return 0;
  if (!candidate.isVpn) return 1;
  return 2;
};

const getKindRank = (kind: InterfaceKind): number => {
  switch (kind) {
    case "ethernet":
      return 0;
    case "wifi":
      return 1;
    case "other":
      return 2;
    case "virtual":
      return 3;
    case "vpn":
      return 4;
  }
};

const compareStrings = (a: string, b: string): number => {
  if (a < b) return -1;
  if (a > b) return 1;
  return 0;
};

const compareCandidates = (a: IpCandidate, b: IpCandidate): number => {
  const tierDiff = getCandidateTier(a) - getCandidateTier(b);
  if (tierDiff !== 0) return tierDiff;

  if (a.hasDefaultRoute !== b.hasDefaultRoute) {
    return a.hasDefaultRoute ? -1 : 1;
  }

  if (a.combinedMetric !== b.combinedMetric) {
    return a.combinedMetric - b.combinedMetric;
  }

  const kindDiff = getKindRank(a.kind) - getKindRank(b.kind);
  if (kindDiff !== 0) return kindDiff;

  if (a.isPrivateRfc1918 !== b.isPrivateRfc1918) {
    return a.isPrivateRfc1918 ? -1 : 1;
  }

  if (a.originTier !== b.originTier) {
    return a.originTier === "preferred" ? -1 : 1;
  }

  if (a.interfaceIndex !== b.interfaceIndex) {
    return a.interfaceIndex - b.interfaceIndex;
  }

  const addressDiff = compareStrings(a.address, b.address);
  if (addressDiff !== 0) return addressDiff;

  return compareStrings(a.interfaceName, b.interfaceName);
};

const selectBestCandidate = (
  candidates: IpCandidate[],
  platformLabel: string,
): string => {
  if (candidates.length === 0) {
    throw new Error(
      `No suitable local IPv4 address found on ${platformLabel}.`,
    );
  }

  const sorted = [...candidates].sort(compareCandidates);
  return sorted[0].address;
};

const isErrnoException = (error: unknown): error is NodeJS.ErrnoException => {
  return typeof error === "object" && error !== null && "code" in error;
};

const execFilePromise = (
  binary: string,
  args: string[],
): Promise<{ stdout: string; stderr: string }> => {
  return new Promise((resolve, reject) => {
    execFile(
      binary,
      args,
      {
        timeout: COMMAND_TIMEOUT_MS,
        maxBuffer: MAX_BUFFER_BYTES,
        windowsHide: true,
      },
      (error, stdout, stderr) => {
        if (error) {
          reject(error);
          return;
        }
        resolve({ stdout: String(stdout ?? ""), stderr: String(stderr ?? "") });
      },
    );
  });
};

const runCommand = async (
  binaries: string[],
  args: string[],
  contextLabel: string,
): Promise<string> => {
  let lastError: unknown = null;

  for (const binary of binaries) {
    try {
      const { stdout } = await execFilePromise(binary, args);
      return stdout;
    } catch (error) {
      lastError = error;
      if (isErrnoException(error) && error.code === "ENOENT") {
        continue;
      }
      const message = error instanceof Error ? error.message : String(error);
      throw new Error(
        `Failed to execute ${contextLabel} (${binary}): ${message}`,
        { cause: error },
      );
    }
  }

  const message =
    lastError instanceof Error ? lastError.message : String(lastError);
  throw new Error(
    `Required system utility not found for ${contextLabel} (tried: ${binaries.join(", ")}): ${message}`,
  );
};

const parseJsonSafe = <T>(raw: string, contextLabel: string): T => {
  const trimmed = raw.trim();
  if (!trimmed) {
    throw new Error(`Empty output received from ${contextLabel}.`);
  }

  try {
    return JSON.parse(trimmed) as T;
  } catch (error) {
    const message = error instanceof Error ? error.message : String(error);
    throw new Error(`Invalid JSON output from ${contextLabel}: ${message}`, {
      cause: error,
    });
  }
};

const isWindowsAdapterActive = (
  adapter: WinNetAdapter,
  ipInterface: WinNetIPInterface | undefined,
): boolean => {
  const status = adapter.Status;
  if (status !== undefined) {
    const normalized = String(status).toLowerCase();
    if (normalized !== "up" && normalized !== "1") {
      return false;
    }
  }

  const mediaState = adapter.MediaConnectionState;
  if (mediaState !== undefined) {
    const normalized = String(mediaState).toLowerCase();
    if (normalized === "disconnected" || normalized === "2") {
      return false;
    }
  }

  const connState = ipInterface?.ConnectionState;
  if (connState !== undefined) {
    const normalized = String(connState).toLowerCase();
    if (normalized === "disconnected" || normalized === "0") {
      return false;
    }
  }

  return true;
};

const isWindowsAddressPreferred = (addr: WinNetIPAddress): boolean => {
  const state = addr.AddressState;
  if (state === undefined || state === null) return true;
  const normalized = String(state).toLowerCase();
  return normalized === "preferred" || normalized === "4";
};

const classifyWindowsAdapter = (
  adapter: WinNetAdapter,
): { kind: InterfaceKind; isPhysical: boolean; isVpn: boolean } => {
  const name = adapter.Name ?? "";
  const description = adapter.InterfaceDescription ?? "";
  const driver = adapter.DriverDescription ?? "";
  const combinedText = `${name} ${description} ${driver}`;

  const isVpn =
    adapter.InterfaceType === 131 ||
    adapter.InterfaceType === 23 ||
    VPN_TEXT_REGEX.test(combinedText) ||
    VPN_IFNAME_REGEX.test(name.trim());

  const isVirtual =
    adapter.Virtual === true ||
    adapter.HardwareInterface === false ||
    adapter.InterfaceType === 24 ||
    adapter.InterfaceType === 53 ||
    VIRTUAL_TEXT_REGEX.test(combinedText) ||
    VIRTUAL_IFNAME_REGEX.test(name.trim());

  const physicalMedium =
    adapter.NdisPhysicalMedium !== undefined
      ? String(adapter.NdisPhysicalMedium).toLowerCase()
      : "";

  const isWifi =
    adapter.InterfaceType === 71 ||
    physicalMedium === "9" ||
    physicalMedium === "native802_11" ||
    physicalMedium === "1" ||
    physicalMedium === "wirelesslan" ||
    WIFI_TEXT_REGEX.test(combinedText);

  const isEthernet =
    adapter.InterfaceType === 6 ||
    physicalMedium === "14" ||
    physicalMedium === "802_3";

  const hasHardwareSignal =
    adapter.HardwareInterface === true ||
    adapter.Virtual === false ||
    adapter.ConnectorPresent === true ||
    isEthernet ||
    isWifi;

  const isPhysical = !isVpn && !isVirtual && hasHardwareSignal;

  let kind: InterfaceKind = "other";
  if (isVpn) {
    kind = "vpn";
  } else if (isVirtual) {
    kind = "virtual";
  } else if (isWifi) {
    kind = "wifi";
  } else if (isEthernet) {
    kind = "ethernet";
  }

  return { kind, isPhysical, isVpn };
};

const getWindowsOriginTier = (addr: WinNetIPAddress): IpOriginTier => {
  const origin = String(addr.PrefixOrigin ?? "").toLowerCase();
  if (
    origin === "dhcp" ||
    origin === "manual" ||
    origin === "3" ||
    origin === "1"
  ) {
    return "preferred";
  }
  return origin === "" ? "preferred" : "other";
};

const detectWindowsLanIPv4 = async (): Promise<string> => {
  const psScript = [
    "$ErrorActionPreference = 'Stop'",
    "$adapters = @(Get-NetAdapter | Select-Object ifIndex,InterfaceIndex,Name,InterfaceDescription,DriverDescription,Status,MediaConnectionState,Virtual,HardwareInterface,ConnectorPresent,NdisPhysicalMedium,InterfaceType)",
    "$addresses = @(Get-NetIPAddress -AddressFamily IPv4 | Select-Object InterfaceIndex,IPAddress,PrefixLength,AddressState,PrefixOrigin,SuffixOrigin)",
    "$routes = @(Get-NetRoute -AddressFamily IPv4 | Select-Object InterfaceIndex,DestinationPrefix,NextHop,RouteMetric,InterfaceMetric)",
    "$ipInterfaces = @(Get-NetIPInterface -AddressFamily IPv4 | Select-Object InterfaceIndex,InterfaceMetric,ConnectionState,Dhcp)",
    "[pscustomobject]@{ adapters = $adapters; addresses = $addresses; routes = $routes; ipInterfaces = $ipInterfaces } | ConvertTo-Json -Depth 4 -Compress",
  ].join("; ");

  const stdout = await runCommand(
    ["powershell.exe", "pwsh"],
    [
      "-NoProfile",
      "-NonInteractive",
      "-ExecutionPolicy",
      "Bypass",
      "-Command",
      psScript,
    ],
    "Windows network detection",
  );

  const payload = parseJsonSafe<WinNetworkPayload>(
    stdout,
    "Windows network detection",
  );

  const adapters = normalizeArray(payload.adapters);
  const addresses = normalizeArray(payload.addresses);
  const routes = normalizeArray(payload.routes);
  const ipInterfaces = normalizeArray(payload.ipInterfaces);

  const adapterByIndex = new Map<number, WinNetAdapter>();
  for (const adapter of adapters) {
    const idx = adapter.InterfaceIndex ?? adapter.ifIndex;
    if (typeof idx === "number") {
      adapterByIndex.set(idx, adapter);
    }
  }

  const ipInterfaceByIndex = new Map<number, WinNetIPInterface>();
  for (const iface of ipInterfaces) {
    if (typeof iface.InterfaceIndex === "number") {
      ipInterfaceByIndex.set(iface.InterfaceIndex, iface);
    }
  }

  const defaultRouteMetricByIndex = new Map<number, number>();
  for (const route of routes) {
    if (
      typeof route.InterfaceIndex !== "number" ||
      route.DestinationPrefix !== "0.0.0.0/0"
    ) {
      continue;
    }

    const ifaceMetric =
      route.InterfaceMetric ??
      ipInterfaceByIndex.get(route.InterfaceIndex)?.InterfaceMetric ??
      0;
    const routeMetric = route.RouteMetric ?? 0;
    const totalMetric = ifaceMetric + routeMetric;

    const existing = defaultRouteMetricByIndex.get(route.InterfaceIndex);
    if (existing === undefined || totalMetric < existing) {
      defaultRouteMetricByIndex.set(route.InterfaceIndex, totalMetric);
    }
  }

  const candidates: IpCandidate[] = [];

  for (const addr of addresses) {
    if (
      typeof addr.InterfaceIndex !== "number" ||
      typeof addr.IPAddress !== "string" ||
      typeof addr.PrefixLength !== "number"
    ) {
      continue;
    }

    if (!isWindowsAddressPreferred(addr)) continue;
    if (!isValidLanIPv4(addr.IPAddress, addr.PrefixLength)) continue;

    const adapter = adapterByIndex.get(addr.InterfaceIndex);
    if (!adapter) continue;

    const ipInterface = ipInterfaceByIndex.get(addr.InterfaceIndex);
    if (!isWindowsAdapterActive(adapter, ipInterface)) continue;

    const { kind, isPhysical, isVpn } = classifyWindowsAdapter(adapter);
    const defaultMetric = defaultRouteMetricByIndex.get(addr.InterfaceIndex);
    const hasDefaultRoute = defaultMetric !== undefined;
    const combinedMetric =
      defaultMetric ?? ipInterface?.InterfaceMetric ?? Number.MAX_SAFE_INTEGER;

    const ipInt = parseIPv4ToInt(addr.IPAddress);
    if (ipInt === null) continue;

    candidates.push({
      address: addr.IPAddress.trim(),
      prefixLength: addr.PrefixLength,
      interfaceIndex: addr.InterfaceIndex,
      interfaceName: adapter.Name ?? `if-${addr.InterfaceIndex}`,
      kind,
      isPhysical,
      isVpn,
      hasDefaultRoute,
      combinedMetric,
      isPrivateRfc1918: isRfc1918(ipInt),
      originTier: getWindowsOriginTier(addr),
    });
  }

  return selectBestCandidate(candidates, "Windows");
};

const pathExists = async (targetPath: string): Promise<boolean> => {
  try {
    await fs.promises.access(targetPath);
    return true;
  } catch {
    return false;
  }
};

const isLinuxInterfaceActive = (
  addrEntry: LinuxAddressEntry,
  linkEntry: LinuxLinkEntry | undefined,
): boolean => {
  const flags = linkEntry?.flags ?? addrEntry.flags ?? [];
  const operstate = (
    linkEntry?.operstate ??
    addrEntry.operstate ??
    ""
  ).toUpperCase();

  if (flags.includes("LOOPBACK")) return false;
  if (!flags.includes("UP")) return false;
  if (
    operstate === "DOWN" ||
    operstate === "LOWERLAYERDOWN" ||
    operstate === "DORMANT" ||
    operstate === "NOTPRESENT"
  ) {
    return false;
  }

  const hasLowerUp = flags.includes("LOWER_UP") || operstate === "UP";
  const isPointToPoint = flags.includes("POINTOPOINT");
  return hasLowerUp || (isPointToPoint && operstate === "UNKNOWN");
};

const classifyLinuxInterface = async (
  ifname: string,
  linkType: string,
  flags: string[],
  linkEntry: LinuxLinkEntry | undefined,
  hasSysClassNet: boolean,
): Promise<{ kind: InterfaceKind; isPhysical: boolean; isVpn: boolean }> => {
  const infoKind = (linkEntry?.linkinfo?.info_kind ?? "").toLowerCase();

  const isVpn =
    flags.includes("POINTOPOINT") ||
    VPN_LINUX_LINK_TYPES.has(linkType) ||
    VPN_LINUX_KINDS.has(infoKind) ||
    VPN_IFNAME_REGEX.test(ifname) ||
    VPN_TEXT_REGEX.test(ifname);

  let hasSysDevice = false;
  let hasSysWireless = false;
  if (hasSysClassNet) {
    [hasSysDevice, hasSysWireless] = await Promise.all([
      pathExists(`/sys/class/net/${ifname}/device`),
      pathExists(`/sys/class/net/${ifname}/wireless`),
    ]);
  }

  const isVirtual =
    linkType === "loopback" ||
    VIRTUAL_LINUX_KINDS.has(infoKind) ||
    VIRTUAL_IFNAME_REGEX.test(ifname) ||
    VIRTUAL_TEXT_REGEX.test(ifname) ||
    (hasSysClassNet && !hasSysDevice);

  const isWifi = hasSysWireless || WIFI_TEXT_REGEX.test(ifname);
  const isPhysical = !isVpn && !isVirtual && linkType === "ether";

  let kind: InterfaceKind = "other";
  if (isVpn) {
    kind = "vpn";
  } else if (isVirtual) {
    kind = "virtual";
  } else if (isWifi) {
    kind = "wifi";
  } else if (linkType === "ether") {
    kind = "ethernet";
  }

  return { kind, isPhysical, isVpn };
};

const detectLinuxLanIPv4 = async (): Promise<string> => {
  const ipBinaries = ["ip", "/sbin/ip", "/usr/sbin/ip"];

  const [addrOut, routeOut, linkOut, hasSysClassNet] = await Promise.all([
    runCommand(ipBinaries, ["-j", "address"], "Linux ip address"),
    runCommand(ipBinaries, ["-j", "route"], "Linux ip route"),
    runCommand(ipBinaries, ["-j", "link"], "Linux ip link"),
    pathExists("/sys/class/net"),
  ]);

  const addressEntries = parseJsonSafe<LinuxAddressEntry[]>(
    addrOut,
    "Linux ip address",
  );
  const routeEntries = parseJsonSafe<LinuxRouteEntry[]>(
    routeOut,
    "Linux ip route",
  );
  const linkEntries = parseJsonSafe<LinuxLinkEntry[]>(linkOut, "Linux ip link");

  const linkByIndex = new Map<number, LinuxLinkEntry>();
  const linkByName = new Map<string, LinuxLinkEntry>();
  for (const link of normalizeArray(linkEntries)) {
    if (typeof link.ifindex === "number") {
      linkByIndex.set(link.ifindex, link);
    }
    if (typeof link.ifname === "string") {
      linkByName.set(link.ifname, link);
    }
  }

  const defaultRouteMetricByDev = new Map<string, number>();
  for (const route of normalizeArray(routeEntries)) {
    if (route.dst !== "default" && route.dst !== "0.0.0.0/0") {
      continue;
    }
    if (typeof route.dev !== "string") continue;

    const metric = typeof route.metric === "number" ? route.metric : 0;
    const existing = defaultRouteMetricByDev.get(route.dev);
    if (existing === undefined || metric < existing) {
      defaultRouteMetricByDev.set(route.dev, metric);
    }
  }

  const candidates: IpCandidate[] = [];

  for (const entry of normalizeArray(addressEntries)) {
    const ifname = entry.ifname ?? "";
    const ifindex = entry.ifindex ?? -1;
    if (!ifname || ifindex < 0) continue;

    const linkEntry = linkByIndex.get(ifindex) ?? linkByName.get(ifname);
    if (!isLinuxInterfaceActive(entry, linkEntry)) continue;

    const linkType = (
      linkEntry?.link_type ??
      entry.link_type ??
      ""
    ).toLowerCase();
    const flags = linkEntry?.flags ?? entry.flags ?? [];

    const { kind, isPhysical, isVpn } = await classifyLinuxInterface(
      ifname,
      linkType,
      flags,
      linkEntry,
      hasSysClassNet,
    );

    const defaultMetric = defaultRouteMetricByDev.get(ifname);
    const hasDefaultRoute = defaultMetric !== undefined;
    const combinedMetric = defaultMetric ?? Number.MAX_SAFE_INTEGER;

    for (const addr of normalizeArray(entry.addr_info)) {
      if (addr.family !== "inet") continue;
      if (addr.deprecated || addr.tentative || addr.dadfailed) continue;
      if (addr.scope === "host" || addr.scope === "nowhere") continue;
      if (
        typeof addr.local !== "string" ||
        typeof addr.prefixlen !== "number"
      ) {
        continue;
      }

      if (!isValidLanIPv4(addr.local, addr.prefixlen)) continue;

      const ipInt = parseIPv4ToInt(addr.local);
      if (ipInt === null) continue;

      candidates.push({
        address: addr.local.trim(),
        prefixLength: addr.prefixlen,
        interfaceIndex: ifindex,
        interfaceName: ifname,
        kind,
        isPhysical,
        isVpn,
        hasDefaultRoute,
        combinedMetric,
        isPrivateRfc1918: isRfc1918(ipInt),
        originTier: addr.scope === "link" ? "other" : "preferred",
      });
    }
  }

  return selectBestCandidate(candidates, "Linux");
};

export default async (): Promise<string> => {
  if (REPLACERS.isLinux) return await detectLinuxLanIPv4();
  if (REPLACERS.isWindows) return await detectWindowsLanIPv4();

  throw new Error(
    `Unsupported platform for LAN IPv4 detection: ${os.platform}`,
  );
};
