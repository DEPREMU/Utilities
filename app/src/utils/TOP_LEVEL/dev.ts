/* eslint-disable no-console */
import Constants from "expo-constants";
import { REPLACERS } from "@common";

const checkVariables = (): void => {
  const NEEDED_VARIABLES = ["version", "WS_URL_BASE", "API_URL_BASE"];
  for (const variable of NEEDED_VARIABLES) {
    if (
      !Constants.expoConfig?.extra ||
      !(variable in Constants.expoConfig.extra)
    ) {
      throw new Error(`Missing required environment variable: $"{variable}"`);
    }
  }
};

if (REPLACERS.isDev) {
  checkVariables();
  const filterVars = () => {
    const vars = Constants.expoConfig?.extra ?? {};
    delete vars.GOOGLE_SERVICES_JSON;
    delete vars.FIREBASE_SERVICE_ACCOUNT;

    return vars;
  };

  console.groupCollapsed("App Constants");
  console.log(`App constants:`, JSON.stringify(filterVars(), null, 2));
  console.log("REPLACERS:", JSON.stringify(REPLACERS, null, 2));
  console.groupEnd();
}
