/* eslint-disable @typescript-eslint/no-explicit-any */
import path from "path";
import { getDefaultConfig } from "expo/metro-config";

const projectRoot = path.resolve();
const workspaceRoot = path.resolve(projectRoot, "..");

const config = getDefaultConfig(projectRoot);

// Monorepo/workspaces: dependencies can be hoisted to the workspace root.
config.watchFolders = [workspaceRoot];
config.resolver.nodeModulesPaths = [
  path.resolve(projectRoot, "node_modules"),
  path.resolve(workspaceRoot, "node_modules"),
];

//? expo-sqlite
if (!config.resolver.assetExts.includes("wasm"))
  config.resolver.assetExts.push("wasm");

// eslint-disable-next-line @typescript-eslint/no-deprecated
const originalEnhanceMiddleware = config.server.enhanceMiddleware;

// @ts-expect-error - Metro marks this property as deprecated/read-only
// eslint-disable-next-line @typescript-eslint/no-deprecated
config.server.enhanceMiddleware = (middleware, metroServer) => {
  const enhancedMiddleware = originalEnhanceMiddleware
    ? originalEnhanceMiddleware(middleware, metroServer)
    : middleware;

  return (_0: never, res: any, _1: never) => {
    res.setHeader("Cross-Origin-Embedder-Policy", "credentialless");
    res.setHeader("Cross-Origin-Opener-Policy", "same-origin");

    return enhancedMiddleware(_0, res, _1);
  };
};

(config.resolver.resolveRequest as typeof config.resolver.resolveRequest) = (
  context,
  moduleName,
  platform,
  ...args
) => {
  if (moduleName.endsWith("/REPLACERS"))
    return context.resolveRequest(
      context,
      moduleName + ".expo",
      platform,
      ...args,
    );

  return context.resolveRequest(context, moduleName, platform, ...args);
};

export default config;
