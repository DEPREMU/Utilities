import {
  NotesService,
  createNotesService,
} from "@screens/Notes/application/notesService";
import {
  NotesSyncService,
  createNotesSyncService,
} from "@screens/Notes/application/notesSyncService";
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
  NotesSyncTransferAdapter,
  NotesAudioRecorderAdapter,
  NotesAttachmentPreviewResolver,
} from "@screens/Notes/domain/contracts";
import { createWebNotesShare } from "@screens/Notes/infrastructure/platform/webNotesShare";
import { createWebAudioRecorder } from "@screens/Notes/infrastructure/audio/webAudioRecorder";
import { createNativeNotesShare } from "@screens/Notes/infrastructure/platform/nativeNotesShare";
import { createWebNotesFeedback } from "@screens/Notes/infrastructure/platform/webNotesFeedback";
import { createNotesSyncTransfer } from "@screens/Notes/infrastructure/sync/notesSyncTransfer";
import { createNativeAudioRecorder } from "@screens/Notes/infrastructure/audio/nativeAudioRecorder";
import { createNativeNotesFeedback } from "@screens/Notes/infrastructure/platform/nativeNotesFeedback";
import { createWebAttachmentStorage } from "@screens/Notes/infrastructure/storage/webAttachmentStorage";
import { createExpoAudioPlayerFactory } from "@screens/Notes/infrastructure/audio/expoAudioPlayerFactory";
import { createDrizzleNotesRepository } from "@screens/Notes/infrastructure/database/drizzleNotesRepository";
import { createExpoDocumentFilePicker } from "@screens/Notes/infrastructure/platform/expoDocumentFilePicker";
import { createNativeAttachmentStorage } from "@screens/Notes/infrastructure/storage/nativeAttachmentStorage";
import { createAttachmentPreviewResolver } from "@screens/Notes/infrastructure/storage/attachmentPreviewResolver";
import { createAppStorageNotesSettingsStore } from "@screens/Notes/infrastructure/storage/appStorageNotesSettingsStore";
import { REPLACERS, sessionManager, storageManagement } from "@utils";

export interface NotesPlatformAdapters {
  audioPlayerFactory: NotesAudioPlayerFactory;
  createAudioRecorder: () => NotesAudioRecorderAdapter;
  filePicker: NotesFilePickerAdapter;
  shareAdapter: NotesShareAdapter;
  feedbackAdapter: NotesFeedbackAdapter;
  attachmentPreviewResolver: NotesAttachmentPreviewResolver;
}

export interface NotesServicesBundle {
  adapters: NotesPlatformAdapters;
  notesService: NotesService;
  syncService: NotesSyncService;
  securityService: NotesSecurityService;
}

export type NotesServiceOverrides = {
  adapters?: Partial<NotesPlatformAdapters>;
  repository?: NotesRepository;
  settingsStore?: NotesSettingsStore;
  attachmentStorage?: NotesAttachmentStorage;
  syncTransfer?: NotesSyncTransferAdapter;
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
  attachmentPreviewResolver: createAttachmentPreviewResolver(),
});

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

  const syncTransfer = overrides?.syncTransfer ?? createNotesSyncTransfer();

  const syncService = createNotesSyncService({
    repository,
    transferAdapter: syncTransfer,
    getSessionContext: () => {
      const session = sessionManager.getSessionData();
      return {
        isLoggedIn: session.isLoggedIn,
        sessionToken: session.sessionToken,
        userId: session.userData?.userId ?? null,
        deviceId: storageManagement.get("DEVICE_ID"),
      };
    },
    getLastSyncRecord: () => storageManagement.get("NOTES_LAST_SYNC_AT", null),
    saveLastSyncRecord: (record) => {
      storageManagement.save("NOTES_LAST_SYNC_AT", record);
    },
    clearLastSyncRecord: () => {
      storageManagement.remove("NOTES_LAST_SYNC_AT");
    },
  });

  const defaultAdapters = createDefaultPlatformAdapters();

  return {
    notesService: createNotesService(repository),
    syncService,
    securityService: createNotesSecurityService(settingsStore),
    adapters: {
      ...defaultAdapters,
      ...overrides?.adapters,
    },
  };
};
