import { Timers } from "@common";
import AppNavigator from "./AppNavigator";
import AppProviders from "@context/AppProviders";
import LoadingScreen from "@screens/Loading/screens/LoadingScreen";
import { useEffect, useState } from "react";
import { NativeFunctionsModule } from "@modules";
import { ReducedMotionConfig, ReduceMotion } from "react-native-reanimated";
import { REPLACERS, cleanupServices, storageManagement } from "@utils";

if (REPLACERS.isDev) {
  import("@utils").then((utils) => {
    (globalThis as Record<string, unknown>).utils = utils;
  });
}

const App = () => {
  const [isLoading, setIsLoading] = useState(true);

  useEffect(() => {
    storageManagement.setHasUI();

    const cleanup = (func?: () => void) => () => {
      func?.();
      cleanupServices();
    };

    if (REPLACERS.isWeb) return cleanup();

    let id: number | null = null;

    if (!REPLACERS.isDev)
      id = Timers.setTimeout(async () => {
        const launchedFromService =
          await NativeFunctionsModule.wasLaunchedFromService();
        if (!launchedFromService) return;

        NativeFunctionsModule.minimizeApp();
      }, 500);

    return cleanup(() => Timers.clearTimeout(id));
  }, []);

  if (isLoading)
    return (
      <>
        <ReducedMotionConfig mode={ReduceMotion.Never} />
        <LoadingScreen setIsLoading={setIsLoading} />
      </>
    );

  return (
    <AppProviders>
      <AppNavigator />
    </AppProviders>
  );
};

export default App;
