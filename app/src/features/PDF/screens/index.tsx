import { Screens } from "@types";
import PDFConverter from "./Converter";
import PDFViewerScreen from "./Viewer";
import { usePDFStore } from "../services/zustand";
import GetBottomNavigation from "@components/BottomNavigator/components/GetBottomNavigation";
import React, { useEffect } from "react";
import { deleteDirectoryPickerFolder, memoDeep } from "@utils";

const Navigator = GetBottomNavigation([
  {
    key: "pdfViewer",
    title: "pdf.viewer",
    component: PDFViewerScreen,
    focusedIcon: "file-pdf-box",
  },
  {
    key: "pdfConverter",
    title: "pdf.converter",
    component: PDFConverter,
    focusedIcon: "file-cog",
  },
]);

const PDFNavigator: React.FC<Screens["PDF"]> = ({ route }) => {
  const { uri } = route?.params || {};

  const setUriState = usePDFStore((s) => s.setPdfUri);
  const activeTabIndex = usePDFStore((s) => s.activeTabIndex);
  const runAllCleanups = usePDFStore((s) => s.runAllCleanups);
  const setActiveTabIndex = usePDFStore((s) => s.setActiveTabIndex);
  const setConverterPages = usePDFStore((s) => s.setConverterPages);

  useEffect(() => {
    if (uri) setUriState(uri);
  }, [uri, setUriState]);

  useEffect(() => {
    return () => {
      runAllCleanups();
      setActiveTabIndex(0);
      setConverterPages([]);
      deleteDirectoryPickerFolder();
    };
  }, [runAllCleanups, setActiveTabIndex, setConverterPages]);

  return <Navigator index={activeTabIndex} onIndexChange={setActiveTabIndex} />;
};

export default memoDeep(PDFNavigator);
