import { create } from "zustand";
import { getValueState } from "@common";
import { GetStatesZustand, PdfImageInput } from "@types";

type States = GetStatesZustand<{
  pdfUri: string;
  converterPages: PdfImageInput[];
  activeTabIndex: number;
  cleanupCallbacks: Array<() => Promise<void> | void>;
}> & {
  runAllCleanups: () => Promise<void>;
  removeConverterPage: (id: string) => void;
  clearConverterPages: () => Promise<void>;
  appendConverterPages: (pages: PdfImageInput[]) => void;
  registerCleanupCallback: (cleanup: () => Promise<void> | void) => void;
};

export const usePDFStore = create<States>()((set, get) => {
  const runAllCleanups = async () => {
    const callbacks = get().cleanupCallbacks;
    set({ cleanupCallbacks: [] });
    await Promise.allSettled(callbacks.map((cb) => Promise.resolve(cb())));
  };

  const value: States = {
    pdfUri: "",
    setPdfUri: (v) => set({ pdfUri: getValueState(v, () => get().pdfUri) }),
    converterPages: [],
    setConverterPages: (v) =>
      set({ converterPages: getValueState(v, () => get().converterPages) }),
    activeTabIndex: 0,
    setActiveTabIndex: (v) =>
      set({ activeTabIndex: getValueState(v, () => get().activeTabIndex) }),
    cleanupCallbacks: [],
    setCleanupCallbacks: (v) =>
      set({
        cleanupCallbacks: getValueState(v, () => get().cleanupCallbacks),
      }),
    appendConverterPages: (pages) =>
      set((state) => ({
        converterPages: [...state.converterPages, ...pages],
      })),
    removeConverterPage: (id) =>
      set((state) => ({
        converterPages: state.converterPages.filter((page) => page.id !== id),
      })),
    registerCleanupCallback: (cleanup) =>
      set((state) => ({
        cleanupCallbacks: [...state.cleanupCallbacks, cleanup],
      })),
    runAllCleanups,
    clearConverterPages: async () => {
      set({ converterPages: [] });
      await runAllCleanups();
    },
  };

  return value;
});
