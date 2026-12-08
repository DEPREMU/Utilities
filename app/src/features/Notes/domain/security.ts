import {
  DEFAULT_NOTE_TITLE,
  DEFAULT_NOTES_SETTINGS,
} from "@screens/Notes/domain/models";
import { NotesSettings } from "@types";

/**
 * Ensures loaded settings always contain explicit boolean flags.
 */
export const normalizeNotesSettings = (
  raw: Partial<NotesSettings> | null | undefined,
): NotesSettings => {
  if (raw?.syncEnabled === undefined || raw?.useVaultPassword === undefined) {
    return { ...DEFAULT_NOTES_SETTINGS };
  }

  return {
    syncEnabled: raw.syncEnabled,
    useVaultPassword: raw.useVaultPassword,
  };
};

/**
 * Returns true when a dedicated Notes hidden-notes password is configured.
 */
export const hasConfiguredOwnPassword = (
  ownPassword: string | null | undefined,
): boolean => typeof ownPassword === "string" && ownPassword.length > 0;

/**
 * Validates an unlock password attempt against the dedicated Notes password and optional Vault passwords.
 */
export const validateUnlockCandidate = (params: {
  candidate: string;
  ownPassword: string | null | undefined;
  useVaultPassword: boolean;
  vaultPasswords: Record<string, string> | null | undefined;
}): boolean => {
  const { candidate, ownPassword, useVaultPassword, vaultPasswords } = params;
  if (!candidate) return false;

  if (hasConfiguredOwnPassword(ownPassword) && ownPassword === candidate) {
    return true;
  }

  if (useVaultPassword && vaultPasswords) {
    return Object.values(vaultPasswords).some((value) => value === candidate);
  }

  return false;
};

/**
 * Trims and validates a folder name, returning null when blank.
 */
export const validateFolderName = (name: string): string | null => {
  const trimmed = name.trim();
  return trimmed.length > 0 ? trimmed : null;
};

/**
 * Normalizes a note title, applying a fallback when blank or omitted.
 */
export const normalizeNoteTitle = (
  title: string | undefined,
  fallback: string = DEFAULT_NOTE_TITLE,
): string => title?.trim() || fallback;
