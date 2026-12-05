import { useMemo } from "react";
import { StyleSheet } from "react-native";
import { useAppBehavior } from "@context/AppBehaviorContext";
import { useResponsiveLayout } from "@context/LayoutContext";

export const useStylesPDF = () => {
  const { colors } = useAppBehavior();
  const { getCommonStyles, getResponsiveValue, width } = useResponsiveLayout();

  const styles = useMemo(() => {
    const cardSize = (width - getResponsiveValue(60, 90, 120)) / 3;

    return StyleSheet.create({
      pdf: {
        flex: 1,
        width: "100%",
      },
      viewerActions: {
        flexDirection: "row",
        width: "100%",
        gap: getResponsiveValue(8, 12, 16),
        paddingHorizontal: getResponsiveValue(10, 20, 30),
      },
      viewerActionButton: {
        flex: 1,
      },
      viewerProgress: {
        width: "100%",
        marginTop: getResponsiveValue(8, 12, 16),
      },
      scrollView: {
        maxHeight: getResponsiveValue(200, 300, 400),
      },
      menuAnchor: {
        alignSelf: "center",
        marginVertical: getResponsiveValue(10, 15, 20),
      },
      pickerButtonsRow: {
        flexDirection: "row",
        gap: getResponsiveValue(8, 12, 16),
        marginHorizontal: getResponsiveValue(20, 30, 40),
        marginBottom: getResponsiveValue(10, 12, 16),
      },
      pickerButton: {
        flex: 1,
      },
      list: {
        flex: 1,
        width: "100%",
        marginTop: 20,
      },
      listContainer: {
        paddingBottom: 50,
      },
      thumbnailWrapper: {
        width: cardSize,
        alignItems: "center",
        position: "relative",
      },
      image: {
        width: cardSize,
        height: cardSize,
        borderRadius: 10,
        zIndex: 10 as const,
      },
      thumbnailCloseButton: {
        position: "absolute",
        top: 4,
        right: 4,
        zIndex: 25,
        margin: 0,
        backgroundColor: colors.overlay,
      },
      thumbnailLabel: {
        width: cardSize,
        marginTop: 4,
        textAlign: "center",
      },
      divider: {
        marginVertical: getResponsiveValue(10, 15, 20),
      },
      textInput: {
        marginHorizontal: getResponsiveValue(20, 30, 40),
        marginBottom: getResponsiveValue(15, 20, 25),
      },
      buttonsContainer: {
        flexDirection: "row",
        justifyContent: "space-between",
        width: "100%",
        paddingHorizontal: getResponsiveValue(20, 30, 40),
        marginTop: getResponsiveValue(10, 15, 20),
      },
      button: {
        flex: 1,
        marginHorizontal: getResponsiveValue(10, 20, 30),
        marginBottom: getResponsiveValue(5, 10, 15),
      },
      previewModalRoot: {
        flex: 1,
      },
      previewModalOverlay: {
        flex: 1,
        backgroundColor: colors.overlay,
        paddingHorizontal: getResponsiveValue(12, 24, 36),
        paddingVertical: getResponsiveValue(20, 28, 36),
        justifyContent: "space-between",
      },
      previewModalHeader: {
        flexDirection: "row",
        alignItems: "center",
        justifyContent: "space-between",
        backgroundColor: colors.background,
        borderRadius: 12,
        paddingHorizontal: 12,
        paddingVertical: 6,
        zIndex: 10,
      },
      previewModalTitle: {
        flex: 1,
        marginRight: 8,
      },
      previewModalHeaderActions: {
        flexDirection: "row",
        alignItems: "center",
      },
      previewZoomViewport: {
        flex: 1,
        marginVertical: 12,
        overflow: "hidden",
        justifyContent: "center",
        alignItems: "center",
      },
      previewAnimatedContainer: {
        width: "100%",
        height: "100%",
        justifyContent: "center",
        alignItems: "center",
      },
      previewZoomImage: {
        width: "100%",
        height: "100%",
      },
      previewModalFooter: {
        flexDirection: "row",
        gap: getResponsiveValue(10, 16, 20),
        justifyContent: "space-between",
      },
      previewModalFooterButton: {
        flex: 1,
      },
      ...getCommonStyles("container"),
    });
  }, [colors, getCommonStyles, getResponsiveValue, width]);

  return { styles, colors };
};
