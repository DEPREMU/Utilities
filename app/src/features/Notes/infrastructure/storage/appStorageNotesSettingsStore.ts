import { storageManagement } from "@utils";
import type { NotesSettings } from "@types";
import { DEFAULT_NOTES_SETTINGS } from "@screens/Notes/domain/models";
import { normalizeNotesSettings } from "@screens/Notes/domain/security";
import type { NotesSettingsStore } from "@screens/Notes/domain/contracts";

/**
 * StorageManagement-backed persistence adapter for Notes settings and passwords.
 */
export const createAppStorageNotesSettingsStore = (): NotesSettingsStore => ({
  getSettings: (): NotesSettings => {
    const raw = storageManagement.get("NOTES_SETTINGS", DEFAULT_NOTES_SETTINGS);
    if (raw?.syncEnabled === undefined || raw?.useVaultPassword === undefined) {
      const normalized = normalizeNotesSettings(raw);
      storageManagement.save("NOTES_SETTINGS", normalized);
      return normalized;
    }
    return raw;
  },

  saveSettings: (settings: NotesSettings): void => {
    storageManagement.save("NOTES_SETTINGS", settings);
  },

  getOwnPassword: (): string | null =>
    storageManagement.get("NOTES_PASSWORD", null),

  saveOwnPassword: (password: string): void => {
    storageManagement.save("NOTES_PASSWORD", password);
  },

  getVaultPasswords: (): Record<string, string> =>
    storageManagement.get("VAULT_PASSWORD", {}) || {},
});
