import type {
  LanguagesSupported,
  ServerTranslations,
  ServerTranslationsKeys,
} from "@types";
import { esServer } from "./Spanish";
import { enServer } from "./English";

const getFromObject = (
  obj: string | Record<string, Record<string, string> | string>,
  key: string,
  lang: LanguagesSupported,
) => {
  if (typeof obj === "string") return obj;
  const keys = key.split(".");

  let temp = obj[keys.shift() as string];
  for (const k of keys) {
    if (!temp || typeof temp === "string") break;
    temp = temp?.[k] as unknown as typeof temp;
  }
  if (typeof temp === "string") return temp;
  else {
    throw new Error(
      `Missing translation for key "${key}" in language "${lang}"`,
    );
  }
};

/**
 * Translates a given key into the specified language, with optional replacements.
 *
 * @param key - The key to translate.
 * @param lang - The target language for translation.
 * @param replace - An optional object containing placeholders and their replacement values.
 * @returns The translated string, with placeholders replaced by their corresponding values.
 */
export const t = <T extends ServerTranslationsKeys>(
  key: T,
  lang: LanguagesSupported,
  replace?: object,
): string => {
  if (!key || !lang) return "";

  let value: string;

  switch (lang) {
    case "en":
    default:
      if (!key.includes("."))
        value = enServer[key as keyof ServerTranslations] as string;
      else value = getFromObject(enServer, key, "en");

      break;
    case "es":
      if (!key.includes("."))
        value = esServer[key as keyof ServerTranslations] as string;
      else value = getFromObject(esServer, key, "es");

      break;
  }

  if (!value) return "";
  if (typeof replace !== "object" || Object.keys(replace).length === 0)
    return value;
  for (const [k, v] of Object.entries(replace)) {
    value = value.replace(new RegExp(`{{${k}}}`, "g"), String(v || ""));
  }

  return value;
};

export * from "./English";
export * from "./Spanish";
export * from "./translates";
