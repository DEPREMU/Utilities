import {
  normalizeNotesSettings,
  validateUnlockCandidate,
  hasConfiguredOwnPassword,
} from "@screens/Notes/domain/security";
import type { NotesSettings } from "@types";
import type { NotesSettingsStore } from "@screens/Notes/domain/contracts";

export interface NotesSecurityService {
  getSettings(): NotesSettings;
  updateSettings(
    current: NotesSettings,
    patch: Partial<NotesSettings>,
  ): NotesSettings;
  hasOwnPassword(): boolean;
  setNotesPassword(password: string): boolean;
  validateUnlockPassword(candidate: string, useVaultPassword: boolean): boolean;
}

/**
 * Coordinates Notes feature settings and hidden-notes password rules over a settings store.
 */
export const createNotesSecurityService = (
  settingsStore: NotesSettingsStore,
): NotesSecurityService => ({
  getSettings: () => normalizeNotesSettings(settingsStore.getSettings()),

  updateSettings: (current, patch) => {
    const merged = normalizeNotesSettings({
      ...current,
      ...patch,
    });
    settingsStore.saveSettings(merged);
    return merged;
  },

  hasOwnPassword: () =>
    hasConfiguredOwnPassword(settingsStore.getOwnPassword()),

  setNotesPassword: (password) => {
    const trimmed = password.trim();
    if (!trimmed) return false;
    settingsStore.saveOwnPassword(trimmed);
    return true;
  },

  validateUnlockPassword: (candidate, useVaultPassword) =>
    validateUnlockCandidate({
      candidate,
      ownPassword: settingsStore.getOwnPassword(),
      useVaultPassword,
      vaultPasswords: useVaultPassword
        ? settingsStore.getVaultPasswords()
        : null,
    }),
});
