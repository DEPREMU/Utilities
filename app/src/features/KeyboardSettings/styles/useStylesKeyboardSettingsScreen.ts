import { StyleSheet } from "react-native";
import { useAppBehavior } from "@context/AppBehaviorContext";
import { useResponsiveLayout } from "@context/LayoutContext";
import { useCallback, useMemo } from "react";

const useStylesKeyboardSettingsScreen = () => {
  const { colors } = useAppBehavior();
  const { getCommonStyles, getResponsiveValue } = useResponsiveLayout();

  const getResponsiveFontSize = useCallback(
    (baseSize: number) => {
      return baseSize * getResponsiveValue(1, 1.1, 1.2, 1.15);
    },
    [getResponsiveValue],
  );

  const styles = useMemo(
    () =>
      StyleSheet.create({
        container: {
          ...getCommonStyles("container").container,
          alignItems: getResponsiveValue("center", "center", "stretch"),
        },
        contentWrapper: {
          width: getResponsiveValue("95%", "90%", "80%"),
          flex: 1,
        },
        title: {
          fontSize: getResponsiveFontSize(28),
          fontWeight: "bold",
          marginBottom: 12,
          textAlign: "center",
          color: colors.primary,
          letterSpacing: 0.4,
        },
        tabsScroll: {
          flexGrow: 0,
          marginBottom: 12,
        },
        tabsRow: {
          flexDirection: "row",
          gap: 8,
          paddingHorizontal: 4,
          paddingVertical: 4,
        },
        scrollView: {
          flex: 1,
        },
        scrollViewContent: {
          paddingBottom: 24,
          gap: 14,
        },
        section: {
          backgroundColor: colors.secondary,
          borderRadius: 16,
          padding: 14,
          borderWidth: 1.5,
          borderColor: colors.accent,
          gap: 10,
        },
        subtitle: {
          fontSize: getResponsiveFontSize(18),
          fontWeight: "700",
          color: colors.text,
        },
        rowBetween: {
          flexDirection: "row",
          alignItems: "center",
          justifyContent: "space-between",
          gap: 12,
          paddingVertical: 4,
        },
        rowLabel: {
          flex: 1,
          fontSize: getResponsiveFontSize(14),
          color: colors.text,
        },
        chipsWrap: {
          flexDirection: "row",
          flexWrap: "wrap",
          gap: 8,
        },
        sliderBlock: {
          gap: 4,
        },
        sliderHeader: {
          fontSize: getResponsiveFontSize(14),
          color: colors.text,
          fontWeight: "600",
        },
        statsText: {
          fontSize: getResponsiveFontSize(13),
          color: colors.text,
          opacity: 0.85,
        },
        button: {
          borderRadius: 12,
        },
        buttonLabel: {
          fontSize: getResponsiveFontSize(14),
          fontWeight: "bold",
        },
        flexItem: {
          flex: 1,
        },
        packCard: {
          borderRadius: 12,
          padding: 10,
          borderWidth: 1,
          borderColor: colors.accent,
          gap: 8,
        },
      }),
    [getCommonStyles, getResponsiveValue, getResponsiveFontSize, colors],
  );

  return { styles, colors };
};

export default useStylesKeyboardSettingsScreen;
