import Notes from "@screens/Notes/screens/Notes";
import { Screens } from "@types";
import NotesViewer from "@screens/Notes/screens/NotesViewer";
import { memoDeep } from "@utils";
import NotesSettings from "@screens/Notes/screens/NotesSettings";
import { StyleSheet } from "react-native";
import { useLanguage } from "@context/LanguageContext";
import { useNotesStore } from "@screens/Notes/services/zustand";
import { useFocusEffect } from "@react-navigation/native";
import { BottomNavigation } from "react-native-paper";
import { useStylesBottomNavigator } from "@/common/components/BottomNavigator/styles/useStylesBottomNavigator";
import Animated, { FadeInDown, FadeOutDown } from "react-native-reanimated";
import React, {
  useCallback,
  useEffect,
  useMemo,
  useRef,
  useState,
} from "react";

const stylesInternal = StyleSheet.create({
  sceneContainer: {
    flex: 1,
  },
});

const createRoutesNavigator = (t: ReturnType<typeof useLanguage>["t"]) => [
  {
    key: "NotesList",
    title: t("notes.listTab"),
    focusedIcon: "note",
  },
  {
    key: "NotesViewer",
    title: t("notes.viewerTab"),
    focusedIcon: "file-document-edit",
  },
  {
    key: "NotesSettings",
    title: t("notes.settingsTab"),
    focusedIcon: "cog",
  },
];

const NotesNavigator: React.FC<Screens["Notes"]> = () => {
  const { t } = useLanguage();
  const { colors } = useStylesBottomNavigator();

  const initialize = useNotesStore((s) => s.initialize);
  const cleanup = useNotesStore((s) => s.cleanup);
  const syncNotesOnEnter = useNotesStore((s) => s.syncNotesOnEnter);

  const [index, setIndex] = useState<number>(0);

  useEffect(() => {
    initialize().catch(() => {});
    return () => {
      cleanup();
    };
  }, [cleanup, initialize]);

  useFocusEffect(
    useCallback(() => {
      void syncNotesOnEnter();
    }, [syncNotesOnEnter]),
  );

  const routesNavigator = useMemo(() => createRoutesNavigator(t), [t]);

  const handleSelectedNoteRef = useRef(() => {
    setIndex(1);
  });

  const handleBackToListRef = useRef(() => {
    setIndex(0);
  });

  const renderSceneRef = useRef(({ route }: { route: { key: string } }) => {
    if (route.key === "NotesList")
      return (
        <Animated.View
          key={route.key}
          style={stylesInternal.sceneContainer}
          entering={FadeInDown.duration(180)}
          exiting={FadeOutDown.duration(140)}
        >
          <Notes onSelectedNote={handleSelectedNoteRef.current} />
        </Animated.View>
      );
    if (route.key === "NotesViewer")
      return (
        <Animated.View
          key={route.key}
          style={stylesInternal.sceneContainer}
          entering={FadeInDown.duration(180)}
          exiting={FadeOutDown.duration(140)}
        >
          <NotesViewer onBackToList={handleBackToListRef.current} />
        </Animated.View>
      );
    return (
      <Animated.View
        key={route.key}
        style={stylesInternal.sceneContainer}
        entering={FadeInDown.duration(180)}
        exiting={FadeOutDown.duration(140)}
      >
        <NotesSettings />
      </Animated.View>
    );
  });

  return (
    <BottomNavigation
      shifting
      sceneAnimationEnabled
      barStyle={{ backgroundColor: colors.primary }}
      renderScene={renderSceneRef.current}
      activeColor={colors.background}
      onIndexChange={setIndex}
      inactiveColor={colors.text}
      navigationState={{ index, routes: routesNavigator }}
    />
  );
};

export default memoDeep(NotesNavigator);
