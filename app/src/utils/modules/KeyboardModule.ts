import { REPLACERS } from "@common";
import { KeyboardModuleType } from "@types";
import { TurboModule, TurboModuleRegistry } from "react-native";

type Spec = TurboModule & KeyboardModuleType;

export const keyboardModule: KeyboardModuleType = REPLACERS.isNative
  ? TurboModuleRegistry.getEnforcing<Spec>("KeyboardModule")
  : (null as never);
