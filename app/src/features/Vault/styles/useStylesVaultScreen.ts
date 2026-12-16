import { useMemo } from "react";
import { REPLACERS } from "@utils";
import { StyleSheet } from "react-native";
import { useAppBehavior } from "@context/AppBehaviorContext";
import { useResponsiveLayout } from "@context/LayoutContext";

export const useStylesVaultScreen = () => {
  const { colors } = useAppBehavior();
  const { getCommonStyles, getResponsiveValue, width, height, insets } =
    useResponsiveLayout();

  const styles = useMemo(
    () =>
      StyleSheet.create({
        content: {
          paddingHorizontal: 8,
          alignItems: "center",
        },
        sectionTitle: {
          fontSize: getResponsiveValue(18, 20, 22),
          fontWeight: "600",
          color: colors.text,
          marginBottom: 8,
        },
        lockedTitle: {
          fontSize: getResponsiveValue(20, 24, 28),
          fontWeight: "bold",
          color: colors.text,
          marginBottom: 8,
        },
        lockedMessage: {
          fontSize: getResponsiveValue(14, 16, 18),
          color: colors.text,
          textAlign: "center",
        },
        iconLeft: {
          width: getResponsiveValue(40, 50, 60),
          height: getResponsiveValue(40, 50, 60),
          borderRadius: 8,
          marginRight: getResponsiveValue(6, 8, 10),
          alignSelf: "center",
          justifyContent: "center",
          alignItems: "center",
        },
        foldersList: {
          flexGrow: 0,
          flexShrink: 0,
          maxHeight: 100,
          width: "100%",
        },
        filesList: {
          maxHeight: 200,
        },
        filesViewerContainer: {
          flex: 1,
          width: "100%",
        },
        filesViewerList: {
          width: "100%",
          gap: 8,
          paddingBottom: 16,
        },
        fileItemContainer: {
          alignItems: "center",
          width: width / (REPLACERS.isWeb ? 4 : 3) - 11,
          margin: 2,
        },
        fileItem: {
          alignItems: "center",
          justifyContent: "center",
          width: width / (REPLACERS.isWeb ? 4 : 3) - 11,
          height: width / (REPLACERS.isWeb ? 4 : 3) - 11,
        },
        decryptProgressBarContainer: {
          width: "100%",
          marginTop: 4,
        },
        decryptProgressBar: {
          height: 4,
          borderRadius: 2,
          backgroundColor: colors.border,
        },
        fileName: {
          color: colors.text,
          maxWidth: "60%",
          fontSize: getResponsiveValue(16, 18, 20),
        },
        folderItem: {
          flexDirection: "row",
          alignItems: "center",
          paddingVertical: 8,
          paddingHorizontal: 12,
          marginRight: 12,
        },
        folderIcon: {
          marginRight: 8,
        },
        folderName: {
          fontSize: getResponsiveValue(16, 18, 20),
          color: colors.text,
        },
        modalContent: {
          flex: 1,
          width: "100%",
          justifyContent: "flex-start",
          backgroundColor: colors.secondary,
        },
        modalFooter: {
          width: "100%",
          padding: 8,
          position: "absolute",
          zIndex: 100,
          flexDirection: "row",
          justifyContent: "space-between",
          alignItems: "center",
          bottom: 0,
        },
        imageModal: {
          width: "100%",
          height: "100%",
        },
        videoModal: {
          flex: 1,
          width: "100%",
        },
        audioPlayerContainer: {
          flex: 1,
          width: "100%",
          justifyContent: "center",
          alignItems: "center",
          paddingHorizontal: 24,
          gap: 16,
        },
        audioTitle: {
          fontSize: getResponsiveValue(18, 20, 22),
          fontWeight: "600",
          color: colors.text,
          textAlign: "center",
        },
        audioSliderContainer: {
          width: "100%",
          maxWidth: 480,
          gap: 4,
        },
        audioSlider: {
          width: "100%",
          height: 40,
        },
        audioTimeRow: {
          flexDirection: "row",
          justifyContent: "space-between",
          width: "100%",
        },
        audioTimeText: {
          fontSize: 13,
          color: colors.text,
        },
        audioControlsRow: {
          flexDirection: "row",
          alignItems: "center",
          justifyContent: "center",
          gap: 12,
        },
        modal: {
          flex: 1,
          width,
          height: height - insets.top,
          zIndex: 100,
        },
        modalContainer: {
          flex: 1,
          width: "100%",
          backgroundColor: colors.background,
        },
        modalHeader: {
          flexDirection: "row",
          alignItems: "center",
          justifyContent: "space-between",
          width: "100%",
          padding: getResponsiveValue(12, 16, 20),
          borderBottomWidth: 1,
          borderBottomColor: colors.border,
        },
        modalTitle: {
          fontSize: getResponsiveValue(18, 20, 22),
          fontWeight: "600",
          color: colors.text,
          marginLeft: 8,
          maxWidth: "75%",
        },
        modalCloseButton: {
          flex: 1 / 4,
        },
        modalInfoLabel: {
          fontSize: getResponsiveValue(14, 16, 18),
          fontWeight: "500",
          color: colors.text,
        },
        modalInfoValue: {
          fontSize: getResponsiveValue(14, 16, 18),
          color: colors.primary,
          marginBottom: 8,
        },
        modalInfoRow: {
          flexDirection: "row",
          alignItems: "center",
          justifyContent: "space-between",
          width: "100%",
          paddingHorizontal: 16,
        },
        modalInfoColumn: {
          flexDirection: "column",
          width: "100%",
          paddingHorizontal: 16,
        },
        modalScrollView: {
          flexGrow: 0,
          maxHeight: height / 2,
        },
        modalText: {
          color: colors.text,
          fontSize: getResponsiveValue(16, 18, 20),
        },
        fileItemSelected: {
          borderStyle: "solid",
          borderWidth: 2,
          borderColor: colors.info,
        },
        fileItemError: {
          borderWidth: 2,
          borderStyle: "solid",
          borderColor: colors.error,
        },
        progressBar: {
          height: 10,
          borderRadius: 5,
          backgroundColor: colors.border,
        },
        modalTextInput: {
          marginTop: 16,
          marginBottom: 16,
          color: colors.text,
        },
        pdf: {
          flex: 1,
          width: "100%",
        },
        textEditorContainer: {
          flex: 1,
          width: "100%",
          backgroundColor: colors.background,
        },
        textEditorLoading: {
          flex: 1,
          justifyContent: "center",
          alignItems: "center",
        },
        textEditorToolbar: {
          flexDirection: "row",
          alignItems: "center",
          justifyContent: "space-between",
          paddingHorizontal: 8,
          paddingVertical: 4,
          borderBottomWidth: 1,
          borderBottomColor: colors.border,
        },
        textEditorToolbarActions: {
          flexDirection: "row",
          alignItems: "center",
        },
        textEditorStatus: {
          fontSize: 12,
          color: colors.info,
          paddingHorizontal: 12,
          paddingTop: 4,
        },
        textEditorSearchPanel: {
          padding: 8,
          gap: 6,
          borderBottomWidth: 1,
          borderBottomColor: colors.border,
        },
        textEditorSearchRow: {
          flexDirection: "row",
          alignItems: "center",
          gap: 4,
        },
        textEditorSearchInput: {
          flex: 1,
          height: 36,
        },
        textEditorMatchCount: {
          fontSize: 12,
          color: colors.text,
          minWidth: 36,
          textAlign: "center",
        },
        textEditorInput: {
          flex: 1,
          width: "100%",
          padding: 12,
          color: colors.text,
          fontSize: getResponsiveValue(14, 15, 16),
          fontFamily: "monospace",
        },
        absolute: {
          position: "absolute",
        },
        ...getCommonStyles("FAB"),
        ...getCommonStyles("title"),
        ...getCommonStyles("divider"),
        ...getCommonStyles("subtitle"),
        ...getCommonStyles("container"),
        ...getCommonStyles("scrollView"),
        sectionContainer: {
          ...getCommonStyles("sectionContainer").sectionContainer,
          gap: 5,
        },
      }),
    [colors, getCommonStyles, getResponsiveValue, width, height, insets.top],
  );

  const returnValue = useMemo(
    () => ({ styles, width, height, colors }),
    [styles, width, height, colors],
  );

  return returnValue;
};
