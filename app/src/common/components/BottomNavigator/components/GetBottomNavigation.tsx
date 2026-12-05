import { memoDeep } from "@utils";
import { useLanguage } from "@context/LanguageContext";
import { BottomNavigation } from "react-native-paper";
import { AppTranslationsKeys } from "@types";
import { useStylesBottomNavigator } from "@components/BottomNavigator/styles/useStylesBottomNavigator";
import React, { useCallback, useMemo, useState } from "react";

export type Route = {
  key: string;
  title: AppTranslationsKeys;
  component: Parameters<typeof BottomNavigation.SceneMap>[0][string];
  focusedIcon: string;
  unfocusedIcon?: string;
};

type BottomNavigationProps = {
  index?: number;
  onIndexChange?: (index: number) => void;
};

const GetBottomNavigation = <FC extends Record<string, unknown>>(
  routes: Route[],
) => {
  const renderScene = BottomNavigation.SceneMap(
    Object.fromEntries(routes.map((route) => [route.key, route.component])),
  );

  const Component: React.FC<FC & BottomNavigationProps> = ({
    index: controlledIndex,
    onIndexChange: onControlledIndexChange,
  }) => {
    const { dynamicT } = useLanguage();
    const { colors } = useStylesBottomNavigator();

    const [internalIndex, setInternalIndex] = useState<number>(0);

    const index = controlledIndex ?? internalIndex;
    const handleIndexChange = useCallback(
      (nextIndex: number) => {
        if (onControlledIndexChange) onControlledIndexChange(nextIndex);
        else setInternalIndex(nextIndex);
      },
      [onControlledIndexChange],
    );

    const routesNavigator: Omit<Route, "sceneMap">[] = useMemo(
      () =>
        routes.map(
          ({ component: _, ...route }) =>
            ({
              ...route,
              title: dynamicT(route.title),
            }) as Omit<Route, "sceneMap">,
        ),
      [dynamicT],
    );

    return (
      <BottomNavigation
        sceneAnimationEnabled
        shifting={routes.length > 1}
        barStyle={{ backgroundColor: colors.primary }}
        renderScene={renderScene}
        activeColor={colors.background}
        onIndexChange={handleIndexChange}
        inactiveColor={colors.text}
        navigationState={{ index, routes: routesNavigator }}
      />
    );
  };

  return memoDeep(Component);
};

export default GetBottomNavigation;
