import {
  NotesService,
  createNotesService,
} from "@screens/Notes/application/notesService";
import {
  NotesSecurityService,
  createNotesSecurityService,
} from "@screens/Notes/application/notesSecurityService";
import {
  NotesRepository,
  NotesShareAdapter,
  NotesSettingsStore,
  NotesFeedbackAdapter,
  NotesFilePickerAdapter,
  NotesAttachmentStorage,
  NotesAudioPlayerFactory,
  NotesAudioRecorderAdapter,
} from "@screens/Notes/domain/contracts";
import { REPLACERS } from "@utils";
import { createWebNotesShare } from "@screens/Notes/infrastructure/platform/webNotesShare";
import { createWebAudioRecorder } from "@screens/Notes/infrastructure/audio/webAudioRecorder";
import { createNativeNotesShare } from "@screens/Notes/infrastructure/platform/nativeNotesShare";
import { createWebNotesFeedback } from "@screens/Notes/infrastructure/platform/webNotesFeedback";
import { createNativeAudioRecorder } from "@screens/Notes/infrastructure/audio/nativeAudioRecorder";
import { createNativeNotesFeedback } from "@screens/Notes/infrastructure/platform/nativeNotesFeedback";
import { createWebAttachmentStorage } from "@screens/Notes/infrastructure/storage/webAttachmentStorage";
import { createExpoAudioPlayerFactory } from "@screens/Notes/infrastructure/audio/expoAudioPlayerFactory";
import { createDrizzleNotesRepository } from "@screens/Notes/infrastructure/database/drizzleNotesRepository";
import { createExpoDocumentFilePicker } from "@screens/Notes/infrastructure/platform/expoDocumentFilePicker";
import { createNativeAttachmentStorage } from "@screens/Notes/infrastructure/storage/nativeAttachmentStorage";
import { createAppStorageNotesSettingsStore } from "@screens/Notes/infrastructure/storage/appStorageNotesSettingsStore";

export interface NotesPlatformAdapters {
  audioPlayerFactory: NotesAudioPlayerFactory;
  createAudioRecorder: () => NotesAudioRecorderAdapter;
  filePicker: NotesFilePickerAdapter;
  shareAdapter: NotesShareAdapter;
  feedbackAdapter: NotesFeedbackAdapter;
}

export interface NotesServicesBundle {
  adapters: NotesPlatformAdapters;
  notesService: NotesService;
  securityService: NotesSecurityService;
}

export type NotesServiceOverrides = {
  adapters?: Partial<NotesPlatformAdapters>;
  repository?: NotesRepository;
  settingsStore?: NotesSettingsStore;
  attachmentStorage?: NotesAttachmentStorage;
};

const createDefaultPlatformAdapters = (): NotesPlatformAdapters => ({
  createAudioRecorder: REPLACERS.isWeb
    ? createWebAudioRecorder
    : createNativeAudioRecorder,
  audioPlayerFactory: createExpoAudioPlayerFactory(),
  filePicker: createExpoDocumentFilePicker(),
  shareAdapter: REPLACERS.isWeb
    ? createWebNotesShare()
    : createNativeNotesShare(),
  feedbackAdapter: REPLACERS.isWeb
    ? createWebNotesFeedback()
    : createNativeNotesFeedback(),
});

/**
 * Composes platform-specific adapters and application services for the Notes feature.
 */
export const createNotesServices = (
  overrides?: NotesServiceOverrides,
): NotesServicesBundle => {
  const attachmentStorage =
    overrides?.attachmentStorage ??
    (REPLACERS.isWeb
      ? createWebAttachmentStorage()
      : createNativeAttachmentStorage());

  const repository =
    overrides?.repository ?? createDrizzleNotesRepository(attachmentStorage);

  const settingsStore =
    overrides?.settingsStore ?? createAppStorageNotesSettingsStore();

  const defaultAdapters = createDefaultPlatformAdapters();

  return {
    notesService: createNotesService(repository),
    securityService: createNotesSecurityService(settingsStore),
    adapters: {
      ...defaultAdapters,
      ...overrides?.adapters,
    },
  };
};
