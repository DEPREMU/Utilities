import {
  Falsy,
  PickedFile,
  FolderFiles,
  DownloadableMimeType,
  VaultBackupImportMode,
  VaultBackupExportResult,
  VaultBackupImportResult,
} from "@types";
import {
  VaultData,
  useVaultStore,
  VaultFunctions,
  VaultDomainState,
  normalizeVaultUri,
  DEFAULT_VAULT_DATA,
  defaultFilesSelected,
  getDefaultVaultSettings,
  registerVaultFunctionsGetter,
} from "@screens/Vault/services/vaultState";
import {
  Logger,
  alerts,
  tTyped,
  navigation,
  Directories,
  ServiceClass,
  getRandomUUID,
  InstanceManager,
  sanitizeFileName,
  storageManagement,
  EXTENSION_ENCRYPTED,
  notificationsManager,
  getMimeTypeFromExtension,
} from "@utils";
import {
  encryptFile,
  getFoldersVault,
  renameVaultItem,
  decryptFolderFiles,
  writeVaultTextFile,
  reencryptVaultFile,
  actionWithVaultItem,
  pickBackupZipNative,
  decryptSingleVaultFile,
  exportVaultBackupNative,
  cleanupTempBackupNative,
  inspectVaultBackupNative,
  getDefaultVaultDirectory,
  changeFolderPasswordNative,
  clearDecryptedFolderDirectory,
  applyImportedVaultBackupNative,
} from "../utils";
import Button from "@components/Button/screens";
import { modalRef } from "@refs";
import { cloneDeep } from "lodash";
import * as ExpoAuth from "expo-local-authentication";
import { ModalData } from "@screens/Vault/screens/VaultViewer";
import { StyleSheet } from "react-native";
import * as FileSystem from "expo-file-system";
import { setVaultLoaded } from "./loaded";
import { Text, TextInput } from "react-native-paper";
import * as DocumentPicker from "expo-document-picker";
import { vaultServiceManager } from "@screens/Vault/services/vault";
import { Timers, REPLACERS, Helper } from "@common";
import React, { useEffect, useState } from "react";
import { windowModule, NativeFunctionsModule } from "@modules";

setVaultLoaded();

const logger = new Logger("VaultDomainService");

type StateUpdater<T> = T | ((previous: T) => T);

const getFileSelectionKey = (item: FolderFiles[number]) => {
  return item.originalUri || item.uri;
};

const createThrottledProgress = (
  onUpdate: (progress: number) => void,
  minIntervalMs = 120,
  minDelta = 2,
) => {
  let lastTime = 0;
  let lastProgress = -1;

  return (progress: number) => {
    const now = Date.now();
    const isComplete = progress >= 100;
    if (
      !isComplete &&
      lastProgress !== -1 &&
      (progress - lastProgress < minDelta || now - lastTime < minIntervalMs)
    ) {
      return;
    }

    lastTime = now;
    lastProgress = progress;
    onUpdate(progress);
  };
};

const getEncryptedUriByName = (
  originalUri: string,
  newName: string,
): string => {
  const idx = Math.max(
    originalUri.lastIndexOf("/"),
    originalUri.lastIndexOf("\\"),
  );
  if (idx === -1) return originalUri;

  const basePath = originalUri.slice(0, idx + 1);
  const encryptedName = newName.endsWith(EXTENSION_ENCRYPTED)
    ? newName
    : newName + EXTENSION_ENCRYPTED;

  return `${basePath}${sanitizeFileName(encryptedName)}`;
};

const initializeVault = (isUnlocked?: boolean): VaultData => ({
  sessionId: getRandomUUID(),
  isUnlocked: !!isUnlocked,
  initializedAt: new Date().toISOString(),
});

const PasswordModalInput: React.FC<{ onChange: (text: string) => void }> = ({
  onChange,
}) => {
  const [value, setValue] = useState("");

  return (
    <TextInput
      secureTextEntry
      placeholder={tTyped("auth.passwordPlaceholder")}
      value={value}
      onChangeText={(text) => {
        setValue(text);
        onChange(text);
      }}
    />
  );
};

const backupModalStyles = StyleSheet.create({
  primaryInput: {
    marginTop: 12,
  },
  secondaryInput: {
    marginTop: 8,
  },
  errorText: {
    color: "#d32f2f",
    marginTop: 8,
  },
});

const BackupPasswordModalBody: React.FC<{
  minLength: number;
  onChangeConfirm: (text: string) => void;
  onChangePassword: (text: string) => void;
  registerErrorSetter: (setter: (msg: string) => void) => void;
}> = ({
  minLength,
  onChangeConfirm,
  onChangePassword,
  registerErrorSetter,
}) => {
  const [confirm, setConfirm] = useState("");
  const [password, setPassword] = useState("");
  const [errorMessage, setErrorMessage] = useState("");

  useEffect(() => {
    registerErrorSetter(setErrorMessage);
  }, [registerErrorSetter]);

  return (
    <>
      <Text>
        {tTyped("vault.backup.enterPasswordMessage", {
          min: String(minLength),
        })}
      </Text>

      <TextInput
        secureTextEntry
        label={tTyped("vault.backup.passwordLabel", {
          min: String(minLength),
        })}
        value={password}
        onChangeText={(text) => {
          setPassword(text);
          onChangePassword(text);
          if (errorMessage) setErrorMessage("");
        }}
        style={backupModalStyles.primaryInput}
      />

      <TextInput
        secureTextEntry
        label={tTyped("vault.backup.confirmPasswordLabel")}
        value={confirm}
        onChangeText={(text) => {
          setConfirm(text);
          onChangeConfirm(text);
          if (errorMessage) setErrorMessage("");
        }}
        style={backupModalStyles.secondaryInput}
      />

      {!!errorMessage && (
        <Text style={backupModalStyles.errorText}>{errorMessage}</Text>
      )}
    </>
  );
};

class VaultDomainService extends ServiceClass<Record<string, never>> {
  #dbService = vaultServiceManager.getService();
  #idTimeoutRef: number | null = null;

  get #state(): VaultDomainState {
    return useVaultStore.getState();
  }

  #setState = (updater: (previous: VaultDomainState) => VaultDomainState) => {
    useVaultStore.setState((previous) => updater(previous));
  };

  #setSlice = <K extends keyof VaultDomainState>(
    key: K,
    value: StateUpdater<VaultDomainState[K]>,
  ) => {
    useVaultStore.setState((previous) => ({
      [key]:
        typeof value === "function"
          ? (value as (prev: VaultDomainState[K]) => VaultDomainState[K])(
              previous[key],
            )
          : value,
    }));
  };

  public getState = (): VaultDomainState => useVaultStore.getState();

  public setCurrentFolderId = (
    value: StateUpdater<VaultDomainState["currentFolderId"]>,
  ) => {
    useVaultStore.getState().setCurrentFolderId(value);
  };

  public setSettings = (value: StateUpdater<VaultDomainState["settings"]>) => {
    useVaultStore.getState().setSettings(value);
  };

  public setFilesSelected = (
    value: StateUpdater<VaultDomainState["filesSelected"]>,
  ) => {
    useVaultStore.getState().setFilesSelected(value);
  };

  override async _init(): Promise<void> {
    try {
      await this.#dbService.waitUntilLoaded();

      const loadedSettings = storageManagement.get("VAULT_SETTINGS");
      if (loadedSettings) {
        this.#setSlice("settings", loadedSettings);
      } else {
        storageManagement.save("VAULT_SETTINGS", getDefaultVaultSettings());
      }

      const passwords = storageManagement.get("VAULT_PASSWORD", {});
      let folderNames = Object.keys(passwords);
      if (!folderNames.length) {
        if (REPLACERS.isWeb) {
          folderNames = await windowModule.vault.getExistingFolders();
        } else {
          folderNames = await getFoldersVault();
        }
      }
      if (!folderNames.length) {
        folderNames = [DEFAULT_VAULT_DATA.DEFAULT_FOLDER_NAME];
      }

      this.#setState((previous) => ({
        ...previous,
        folders: folderNames.reduce(
          (acc, folder) => {
            acc[folder] = "locked";
            return acc;
          },
          {} as VaultDomainState["folders"],
        ),
      }));

      this.#setSlice("data", initializeVault(false));
      if (REPLACERS.isWeb) {
        windowModule.vault.clearDecryptedFolder();
      } else {
        clearDecryptedFolderDirectory();
      }
    } catch (error) {
      logger.error(
        "Error initializing VaultDomainService:",
        (error as Error).message,
      );
    }
  }

  override async destroy() {
    Timers.clearTimeout(this.#idTimeoutRef);
    useVaultStore.getState().reset();
    await vaultServiceManager.cleanUp(undefined, true);
    super.destroy();
  }

  #promptConfirmModal = (
    title: string,
    message: string,
    options?: { yesLabel?: string; noLabel?: string },
  ): Promise<boolean> =>
    new Promise((resolve) => {
      let settled = false;
      const finish = (accepted: boolean) => {
        if (settled) return;
        settled = true;
        modalRef.closeModal?.();
        resolve(accepted);
      };

      modalRef.openModal?.(
        title,
        message,
        <>
          <Button
            label={options?.noLabel ?? tTyped("common.no")}
            handlePress={() => finish(false)}
          />

          <Button
            label={options?.yesLabel ?? tTyped("common.yes")}
            handlePress={() => finish(true)}
          />
        </>,
        () => {
          if (settled) return;
          settled = true;
          resolve(false);
        },
      );
    });

  #promptPasswordModal = (
    title: string,
    message: string,
  ): Promise<string | null> =>
    new Promise((resolve) => {
      let value = "";
      let settled = false;

      const finish = (result: string | null) => {
        if (settled) return;
        settled = true;
        modalRef.closeModal?.();
        resolve(result);
      };

      modalRef.openModal?.(
        title,
        <>
          <Text>{message}</Text>

          <PasswordModalInput
            key={getRandomUUID()}
            onChange={(t) => (value = t)}
          />
        </>,
        <>
          <Button
            label={tTyped("labels.cancel")}
            handlePress={() => finish(null)}
          />

          <Button
            label={tTyped("common.confirm")}
            handlePress={() => finish(value)}
          />
        </>,
        () => {
          if (settled) return;
          settled = true;
          resolve(null);
        },
      );
    });

  #promptBackupPasswordModal = (): Promise<string | null> =>
    new Promise((resolve) => {
      let password = "";
      let confirm = "";
      let settled = false;
      let setErrorMessage: (msg: string) => void = () => {};

      const finish = (result: string | null) => {
        if (settled) return;
        settled = true;
        modalRef.closeModal?.();
        resolve(result);
      };

      modalRef.openModal?.(
        tTyped("vault.backup.enterPasswordTitle"),
        <BackupPasswordModalBody
          key={getRandomUUID()}
          minLength={DEFAULT_VAULT_DATA.MIN_LENGTH_PASSWORD}
          onChangePassword={(t) => (password = t)}
          onChangeConfirm={(t) => (confirm = t)}
          registerErrorSetter={(setter) => {
            setErrorMessage = setter;
          }}
        />,
        <>
          <Button
            label={tTyped("labels.cancel")}
            handlePress={() => finish(null)}
          />

          <Button
            label={tTyped("common.confirm")}
            handlePress={() => {
              if (
                !password ||
                password.length < DEFAULT_VAULT_DATA.MIN_LENGTH_PASSWORD
              ) {
                setErrorMessage(
                  tTyped("vault.backup.passwordTooShort", {
                    min: String(DEFAULT_VAULT_DATA.MIN_LENGTH_PASSWORD),
                  }),
                );
                return;
              }

              if (password !== confirm) {
                setErrorMessage(tTyped("vault.backup.passwordsDoNotMatch"));
                return;
              }

              finish(password);
            }}
          />
        </>,
        () => {
          if (settled) return;
          settled = true;
          resolve(null);
        },
      );
    });

  #promptImportModeModal = (
    folderCount: number,
    fileCount: number,
  ): Promise<VaultBackupImportMode | null> =>
    new Promise((resolve) => {
      let settled = false;
      const finish = (mode: VaultBackupImportMode | null) => {
        if (settled) return;
        settled = true;
        modalRef.closeModal?.();
        resolve(mode);
      };

      modalRef.openModal?.(
        tTyped("vault.backup.importModeTitle"),
        tTyped("vault.backup.importModeMessage", {
          folders: String(folderCount),
          files: String(fileCount),
        }),
        <>
          <Button
            label={tTyped("labels.cancel")}
            handlePress={() => finish(null)}
          />
          <Button
            label={tTyped("vault.backup.mergeMode")}
            handlePress={() => finish("merge")}
          />
          <Button
            label={tTyped("vault.backup.replaceMode")}
            handlePress={() => finish("replace")}
          />
        </>,
        () => {
          if (settled) return;
          settled = true;
          resolve(null);
        },
      );
    });

  #updateFolderItem = (
    folderId: string,
    originalUri: string,
    updater: (file: FolderFiles[number]) => FolderFiles[number],
  ) => {
    const normalizedTarget = normalizeVaultUri(originalUri);
    this.#setSlice("folders", (previous) => {
      const existing = previous[folderId];
      if (!Array.isArray(existing)) return previous;

      return {
        ...previous,
        [folderId]: existing.map((file) =>
          normalizeVaultUri(file.originalUri) === normalizedTarget
            ? updater(file)
            : file,
        ),
      };
    });
  };

  #handleFolderPasswordReencryption = async (
    folderName: string,
    previousPassword: string,
    newPassword: string,
  ) => {
    const shouldChangeFiles = await this.#promptConfirmModal(
      tTyped("vault.settings.changeFilesPasswordTitle"),
      tTyped("vault.settings.changeFilesPasswordMessage", { folderName }),
    );
    if (!shouldChangeFiles) return;

    const enteredPreviousPassword = await this.#promptPasswordModal(
      tTyped("vault.settings.enterPreviousPasswordTitle"),
      tTyped("vault.settings.enterPreviousPasswordMessage", { folderName }),
    );

    if (enteredPreviousPassword !== previousPassword) {
      await alerts.showAlert(
        "common.error",
        "auth.incorrectPassword",
        async () => {},
        { showCancelButton: false },
      );
      return;
    }

    modalRef.openSnackBar?.(tTyped("vault.settings.updatingFilesPassword"));

    let result: { updated: number; failedUris: string[] };
    if (REPLACERS.isWeb) {
      result = await windowModule.vault.changeFolderPassword(
        folderName,
        enteredPreviousPassword,
        newPassword,
      );
    } else {
      const directory = storageManagement.get("VAULT_DIRECTORY", "");
      const folderUri = new FileSystem.Directory(directory, folderName).uri;
      result = await changeFolderPasswordNative(
        folderUri,
        enteredPreviousPassword,
        newPassword,
      );
    }

    if (result.failedUris.length > 0) {
      modalRef.openSnackBar?.(
        tTyped("vault.settings.changeFilesPasswordResult", {
          updated: String(result.updated),
          failed: String(result.failedUris.length),
        }),
      );
    } else {
      modalRef.openSnackBar?.(
        tTyped("vault.settings.changeFilesPasswordSuccess", {
          updated: String(result.updated),
        }),
      );
    }
  };

  #functions: VaultFunctions = {
    selectPassword: () =>
      new Promise<boolean>((resolve) => {
        let pass = "";
        let settled = false;
        const folderName =
          this.#state.currentFolderId || DEFAULT_VAULT_DATA.DEFAULT_FOLDER_NAME;

        const finish = (success: boolean) => {
          if (settled) return;
          settled = true;
          modalRef.closeModal?.();
          resolve(success);
        };

        modalRef.openModal?.(
          tTyped("vault.settings.setAuthPasswordMessage", {
            folderName,
          }),
          <>
            <PasswordModalInput
              key={getRandomUUID()}
              onChange={(t) => (pass = t)}
            />
          </>,
          <Button
            label={tTyped("common.confirm")}
            handlePress={() => {
              if (
                !pass ||
                pass.length < DEFAULT_VAULT_DATA.MIN_LENGTH_PASSWORD
              ) {
                alerts.showAlert(
                  tTyped("vault.settings.minLengthPassword", {
                    min: String(DEFAULT_VAULT_DATA.MIN_LENGTH_PASSWORD),
                  }) as never,
                  "" as never,
                  async () => {},
                  { showCancelButton: false },
                );

                finish(false);
                return;
              }

              let confirmed = false;
              modalRef.closeModal?.();
              modalRef.openModal?.(
                tTyped("common.confirmPassword"),
                tTyped("vault.settings.confirmPasswordMessage", {
                  folderName,
                }),
                <>
                  <Button
                    label={tTyped("labels.cancel")}
                    handlePress={() => finish(false)}
                  />

                  <Button
                    label={tTyped("common.confirm")}
                    handlePress={async () => {
                      confirmed = true;
                      modalRef.closeModal?.();

                      const prev = storageManagement.get(
                        "VAULT_PASSWORD",
                        {} as Record<string, string>,
                      );
                      const previousPassword = prev[folderName];

                      storageManagement.save("VAULT_PASSWORD", {
                        ...prev,
                        [folderName]: pass,
                      });

                      if (previousPassword && previousPassword !== pass) {
                        await this.#handleFolderPasswordReencryption(
                          folderName,
                          previousPassword,
                          pass,
                        );
                      }

                      if (!settled) {
                        settled = true;
                        resolve(true);
                      }
                    }}
                  />
                </>,
                () => {
                  if (!confirmed && !settled) {
                    settled = true;
                    resolve(false);
                  }
                },
              );
            }}
          />,
          () => {
            if (!settled) {
              settled = true;
              resolve(false);
            }
          },
        );
      }),

    unlock: async (callback) => {
      if (this.#state.data?.isUnlocked) {
        callback?.(true);
        Timers.clearTimeout(this.#idTimeoutRef);
        return;
      }

      await storageManagement.waitUntilInitialized();

      let directory = storageManagement.get("VAULT_DIRECTORY", "");
      if (!directory && REPLACERS.isNative) {
        directory = (await getDefaultVaultDirectory()).uri;
        storageManagement.save("VAULT_DIRECTORY", directory);
      }

      const password = storageManagement.get("VAULT_PASSWORD", {});
      if (!directory && REPLACERS.isWeb) {
        await new Promise<void>((resolve) => {
          const handlePressSelectFolder = async (errorInDefault?: boolean) => {
            if (errorInDefault) {
              alerts.showAlert(
                "common.error",
                "vault.noDefaultFolder",
                async () => {},
                { showCancelButton: false },
              );
            }
            directory = await windowModule.file.pickFolder();

            modalRef.closeModal?.();
            resolve();
          };

          modalRef.openModal?.(
            tTyped("common.selectFolder"),
            tTyped("vault.selectFolderMessage"),
            <>
              <Button
                label={tTyped("common.selectFolder")}
                handlePress={handlePressSelectFolder}
              />
              <Button
                label={tTyped("vault.useDefaultFolder")}
                handlePress={async () => {
                  directory = REPLACERS.isWeb
                    ? await windowModule.vault.getSafeFolder()
                    : (await getDefaultVaultDirectory()).uri;

                  if (directory === "unknown") {
                    await handlePressSelectFolder();
                  } else {
                    if (REPLACERS.isNative) {
                      try {
                        new FileSystem.Directory(directory).create({
                          idempotent: true,
                          intermediates: true,
                        });
                      } catch {
                        // ignore error
                      }
                    }
                    resolve();
                    modalRef.closeModal?.();
                  }
                }}
              />
            </>,
            () => {
              callback?.(false);
            },
          );
        });

        if (directory === "unknown" || directory === "canceled") {
          directory = await windowModule.file.pickFolder();
          if (directory === "canceled") {
            callback?.(false);
            return;
          }
        }
        storageManagement.save("VAULT_DIRECTORY", directory);
      }

      if (Object.keys(password).length === 0) {
        const success = await this.#functions.selectPassword();
        if (!success) {
          const onPressDismiss = () => {
            modalRef.closeModal?.();
            navigation.replace("Home");
          };

          modalRef.openModal?.(
            tTyped("common.error"),
            tTyped("vault.noPasswordAssigned", {
              folderName:
                this.#state.currentFolderId ||
                DEFAULT_VAULT_DATA.DEFAULT_FOLDER_NAME,
            }),
            <Button
              label={tTyped("common.back")}
              handlePress={onPressDismiss}
            />,
            onPressDismiss,
          );
          callback?.(false);
          return;
        }
      }

      try {
        if (REPLACERS.isWeb) {
          const res = await windowModule.vault.authenticate();
          if (!res) {
            callback?.(false);
            return;
          }
        } else if (!REPLACERS.isDev) {
          const res = await ExpoAuth.authenticateAsync({
            cancelLabel: tTyped("labels.cancel"),
            promptMessage: tTyped("auth.authenticate"),
            promptDescription: tTyped("auth.authenticateMessage"),
          });

          if (!res.success) {
            callback?.(false);
            return;
          }
        }

        const folders = Object.keys(
          storageManagement.get("VAULT_PASSWORD", {
            [DEFAULT_VAULT_DATA.DEFAULT_FOLDER_NAME]: "",
          }),
        );

        this.#setState((previous) => ({
          ...previous,
          data: initializeVault(true),
          currentFolderId: folders[0] || DEFAULT_VAULT_DATA.DEFAULT_FOLDER_NAME,
          folders: folders.reduce(
            (acc, folder) => {
              acc[folder] = "locked";
              return acc;
            },
            {} as VaultDomainState["folders"],
          ),
        }));

        callback?.(true);
      } catch (error) {
        logger.error("Error during authentication:", error);
        callback?.(false);
      }
    },

    lock: (callback) => {
      if (!this.#state.data?.isUnlocked) return;

      Timers.clearTimeout(this.#idTimeoutRef);
      this.#idTimeoutRef = Timers.setTimeout(async () => {
        this.#setState((previous) => ({
          ...previous,
          data: null,
          files: [],
          folders: {},
          filesSelected: defaultFilesSelected,
          filesUploading: {},
          filesDecrypting: {},
        }));
        callback?.();

        if (REPLACERS.isWeb) {
          windowModule.vault.clearDecryptedFolder();
        } else {
          clearDecryptedFolderDirectory();
        }
      }, this.#state.settings.autoLockSeconds * 1000);
    },

    pickFiles: async () => {
      try {
        const pickedFiles = await DocumentPicker.getDocumentAsync({
          type: "*/*",
          multiple: true,
        });

        if (pickedFiles.canceled) return "canceled";

        const files = (
          await Promise.all(
            pickedFiles.assets.map(async (file) => {
              try {
                let uri = file.uri;
                const name = file.name;
                let size = file.size || 0;
                let mimeType = file.mimeType as DownloadableMimeType | null;

                if ((!size || !mimeType) && REPLACERS.isNative) {
                  const fileRead = new FileSystem.File(file.uri);
                  const fileInfo = fileRead.info();
                  if (!size) size = fileInfo.size || 0;

                  if (!mimeType)
                    mimeType = getMimeTypeFromExtension(fileRead.extension);
                }
                if (REPLACERS.isWeb) {
                  const { info } = await windowModule.file.copyToTemp(
                    file.base64 || "",
                    file.name,
                  );

                  if (!info) return null;

                  size = info?.size || size || 0;
                  uri = info?.uri || uri;
                  mimeType = mimeType || info?.mimeType || null;
                }

                const pickedFile: PickedFile = {
                  uri,
                  name,
                  size,
                  mimeType,
                };

                return pickedFile;
              } catch (error) {
                logger.error("Error picking file:", error);
                return null;
              }
            }),
          )
        ).filter((f): f is PickedFile => Boolean(f));

        this.#setSlice("files", (previous) => [...previous, ...files]);

        return files;
      } catch (error) {
        logger.error("Error picking files:", error);
        return "canceled";
      }
    },

    pickFolder: async () => {
      try {
        if (REPLACERS.isWeb) {
          const picked = await windowModule.file.pickFolderFiles();
          if (picked === "canceled" || !picked.length) return "canceled";

          this.#setSlice("files", (previous) => [...previous, ...picked]);
          return picked;
        }

        let directory: FileSystem.Directory | null = null;
        try {
          directory = await FileSystem.Directory.pickDirectoryAsync();
        } catch {
          return "canceled";
        }
        if (!directory) return "canceled";

        const collectFiles = (dir: FileSystem.Directory): FileSystem.File[] => {
          const collected: FileSystem.File[] = [];
          try {
            const entries = dir.list();
            for (const entry of entries) {
              if (entry instanceof FileSystem.Directory) {
                collected.push(...collectFiles(entry));
              } else if (entry instanceof FileSystem.File) {
                collected.push(entry);
              }
            }
          } catch (error) {
            logger.error("Error listing folder entries:", error);
          }
          return collected;
        };

        const sourceFiles = collectFiles(directory);
        if (!sourceFiles.length) return [];

        const cacheDir = new FileSystem.Directory(
          FileSystem.Paths.cache,
          Directories.DIRECTORY_PICKER,
        );
        try {
          if (!cacheDir.exists) {
            cacheDir.create({ idempotent: true, intermediates: true });
          }
        } catch {
          // ignore error
        }

        const copiedFiles: PickedFile[] = [];

        await Helper.Arrays.forEachQueue(3, sourceFiles, async (sourceFile) => {
          try {
            const metadata = await NativeFunctionsModule.getFileMetadata(
              sourceFile.uri,
            ).catch(() => null);

            const fallbackName =
              decodeURIComponent(sourceFile.name)
                .split("/")
                .pop()
                ?.split(":")
                .pop() || sourceFile.name;
            const name = metadata?.fileName || fallbackName;
            const dotIdx = name.lastIndexOf(".");
            const ext = dotIdx !== -1 ? name.slice(dotIdx) : "";

            const destFile = new FileSystem.File(
              cacheDir,
              `${getRandomUUID()}${ext}`,
            );

            await sourceFile.copy(destFile, { overwrite: true });

            const fileInfo = destFile.info();
            const mimeType =
              metadata?.mimeType ||
              getMimeTypeFromExtension(destFile.extension);

            const pickedFile: PickedFile = {
              uri: destFile.uri,
              name,
              size: fileInfo.size || 0,
              mimeType,
            };

            copiedFiles.push(pickedFile);
            this.#setSlice("files", (previous) => [...previous, pickedFile]);
          } catch (error) {
            logger.error("Error copying folder file to cache:", error);
          }
        });

        return copiedFiles;
      } catch (error) {
        logger.error("Error picking folder:", error);
        return "canceled";
      }
    },

    removeFile: (fileToRemove) => {
      this.#setSlice("files", (previous) =>
        previous.filter((file) => file.uri !== fileToRemove.uri),
      );
      if (REPLACERS.isWeb) {
        windowModule.file.remove(fileToRemove.uri);
      } else {
        try {
          new FileSystem.File(fileToRemove.uri).delete();
        } catch {
          // ignore error
        }
      }
    },

    encryptFiles: async () => {
      const folderId =
        this.#state.currentFolderId || DEFAULT_VAULT_DATA.DEFAULT_FOLDER_NAME;

      const passwords = storageManagement.get(
        "VAULT_PASSWORD",
        {} as Record<string, string>,
      );
      const password = passwords[folderId];
      if (!password) {
        this.#functions.selectPassword();
        return;
      }

      const files = this.#state.files;

      if (REPLACERS.isWeb) {
        const { success, errFiles } = await windowModule.vault.encryptFiles(
          files,
          password,
          folderId,
        );

        if (errFiles && errFiles.length > 0) {
          modalRef.openModal?.(
            tTyped("common.error"),
            tTyped("vault.encryptFilesErrorMessage", {
              count: String(errFiles.length),
              filenames: errFiles.map((f) => f.name).join(", "),
            }),
            <Button
              label={tTyped("labels.continue")}
              handlePress={() => modalRef.closeModal?.()}
            />,
          );
        }

        if (success) {
          this.#setSlice("files", []);
          this.#functions.unlockFolder();
        }

        modalRef.openModal?.(
          tTyped(success ? "vault.encryptFilesSuccessTitle" : "common.error"),
          success
            ? tTyped("vault.encryptFilesSuccessMessage", {
                count: String(files.length - (errFiles?.length ?? 0)),
              })
            : tTyped("vault.encryptFilesErrorMessage", {
                count: String(files.length),
                filenames: files.map((f) => f.name).join(", "),
              }),
          <Button handlePress={() => {}} label={tTyped("labels.accept")} />,
        );
      } else {
        const directory = storageManagement.get("VAULT_DIRECTORY", "");

        let successes = 0;
        const outputDir = new FileSystem.Directory(directory, folderId);
        try {
          if (!outputDir.exists) {
            outputDir.create({ idempotent: true, intermediates: true });
          }
        } catch {
          // ignore error
        }

        await Helper.Arrays.forEachQueue(3, files, async (file) => {
          try {
            const outpath = new FileSystem.File(
              outputDir,
              sanitizeFileName(file.name + ".enc"),
            ).uri;

            const emitProgress = createThrottledProgress((progress) => {
              this.#setSlice("filesUploading", (previous) => ({
                ...previous,
                [file.uri]: progress,
              }));
            });

            const result = await encryptFile(
              file.uri,
              outpath,
              password,
              emitProgress,
            );

            this.#setSlice("filesUploading", (previous) => {
              if (!(file.uri in previous)) return previous;
              const updated = { ...previous };
              delete updated[file.uri];
              return updated;
            });

            if (!result) return;

            const res = await this.#dbService.saveEncFile(folderId, outpath, {
              isVideo: file.mimeType?.startsWith("video"),
              previewSourceUri: file.uri,
            });
            if (res?.lastInsertRowId) successes++;

            try {
              const tempFile = new FileSystem.File(file.uri);
              if (tempFile.exists) tempFile.delete();
            } catch {
              // ignore error
            }

            this.#setSlice("files", (previous) =>
              previous.filter((f) => f.uri !== file.uri),
            );

            await Timers.sleep(10);
          } catch (error) {
            logger.error("Error encrypting file:", error);
          }
        });

        if (successes > 0) {
          alerts.showAlert(
            "vault.encryptFilesSuccessTitle",
            tTyped("vault.encryptFilesSuccessMessage", {
              count: String(successes),
            }) as never,
            async () => {},
          );
          this.#functions.unlockFolder();
        }
      }
    },

    unlockFolder: async () => {
      const folderId =
        this.#state.currentFolderId || DEFAULT_VAULT_DATA.DEFAULT_FOLDER_NAME;

      const isLocked = this.#state.folders[folderId] === "locked";

      let password = "";

      if (!isLocked || REPLACERS.isDev) {
        const passwords = storageManagement.get("VAULT_PASSWORD");
        if (passwords) {
          const correctPassword = passwords[folderId];
          password = correctPassword || "";
        }
      }

      if (!password) {
        password = await new Promise<string>((resolve) => {
          let pass = "";
          let success = false;
          let verifying = false;

          modalRef.openModal?.(
            tTyped("vault.unlock"),
            <PasswordModalInput
              key={getRandomUUID()}
              onChange={(t) => (pass = t)}
            />,
            <Button
              label={tTyped("common.confirm")}
              handlePress={() => {
                if (verifying) return;
                verifying = true;

                const passwords = storageManagement.get(
                  "VAULT_PASSWORD",
                  {} as Record<string, string>,
                );
                const correctPassword = passwords[folderId];

                if (pass !== correctPassword) {
                  alerts.showAlert(
                    "common.error",
                    "auth.incorrectPassword",
                    async () => {},
                    { showCancelButton: false },
                  );
                  resolve("");
                } else {
                  success = true;
                  resolve(pass);
                }
                modalRef.closeModal?.();
              }}
            />,
            () => resolve(verifying && success ? pass : ""),
          );
        });
      }

      if (!password) return;

      const upsertProcessedFile = (
        file: FolderFiles[number],
        failed: boolean,
      ) => {
        const normalizedIncomingUri = normalizeVaultUri(file.originalUri);

        this.#setSlice("filesDecrypting", (previous) => {
          if (!(normalizedIncomingUri in previous)) return previous;
          const updated = { ...previous };
          delete updated[normalizedIncomingUri];
          return updated;
        });

        this.#setSlice("folders", (previous) => {
          const existingFiles = previous[folderId];
          const nextEntry: FolderFiles[number] = {
            ...file,
            decrypting: false,
            decryptError: failed,
          };

          if (!Array.isArray(existingFiles)) {
            return {
              ...previous,
              [folderId]: [nextEntry],
            };
          }

          const existingIndex = existingFiles.findIndex(
            (f) => normalizeVaultUri(f.originalUri) === normalizedIncomingUri,
          );

          if (existingIndex === -1) {
            return {
              ...previous,
              [folderId]: [...existingFiles, nextEntry],
            };
          }

          const updated = [...existingFiles];
          const previousFile = updated[existingIndex];
          if (previousFile.originalUri !== file.originalUri) {
            this.#dbService
              .renameEncFile(previousFile.originalUri, file.originalUri)
              .catch(() => {});
          }

          updated[existingIndex] = {
            ...previousFile,
            ...nextEntry,
            previewUri: previousFile.previewUri ?? file.previewUri,
          };

          return { ...previous, [folderId]: updated };
        });
      };

      try {
        if (REPLACERS.isWeb) {
          const files = await windowModule.vault.loadEncryptedFiles(
            folderId,
            password,
          );
          this.#setSlice("folders", (previous) => ({
            ...previous,
            [folderId]: files,
          }));
        } else {
          const dbFiles = await this.#dbService.getFolderFilesFromDB(folderId);
          this.#setSlice("folders", (previous) => ({
            ...previous,
            [folderId]: dbFiles,
          }));

          const directory = storageManagement.get("VAULT_DIRECTORY", "");
          const folderPath = new FileSystem.Directory(directory, folderId);

          const decryptedFiles = await decryptFolderFiles(
            folderPath.uri,
            password,
            (file) => upsertProcessedFile(file, false),
            (() => {
              const throttlers = new Map<string, (progress: number) => void>();

              return (originalUri: string, progress: number) => {
                const key = normalizeVaultUri(originalUri);
                if (!key) return;

                let emitProgress = throttlers.get(key);
                if (!emitProgress) {
                  emitProgress = createThrottledProgress((nextProgress) => {
                    this.#setSlice("filesDecrypting", (previous) => ({
                      ...previous,
                      [key]: nextProgress,
                    }));
                  });
                  throttlers.set(key, emitProgress);
                }

                emitProgress(progress);
              };
            })(),
            (file) => upsertProcessedFile(file, true),
          );

          this.#setSlice("filesDecrypting", {});

          this.#setSlice("folders", (previous) => {
            const existingFiles = previous[folderId];
            if (!Array.isArray(existingFiles)) {
              return {
                ...previous,
                [folderId]: decryptedFiles.map((file) => ({
                  ...file,
                  decrypting: false,
                  decryptError: !!file.decryptError,
                })),
              };
            }

            const decryptedByUri = decryptedFiles.reduce(
              (acc, file) => {
                acc[normalizeVaultUri(file.originalUri)] = file;
                return acc;
              },
              {} as Record<string, FolderFiles[number]>,
            );

            return {
              ...previous,
              [folderId]: existingFiles.map((file) => {
                const decrypted =
                  decryptedByUri[normalizeVaultUri(file.originalUri)];
                if (!decrypted) {
                  return {
                    ...file,
                    decrypting: false,
                    decryptError: file.decryptError ?? !file.uri,
                  };
                }

                return {
                  ...file,
                  ...decrypted,
                  decrypting: false,
                  decryptError: !!decrypted.decryptError,
                  previewUri: file.previewUri ?? decrypted.previewUri,
                };
              }),
            };
          });
        }
      } catch (error) {
        logger.error("Error while decrypting folder files", error);
      }
    },

    retryFailedFile: async (item) => {
      if (item.decrypting) return;

      const folderId =
        this.#state.currentFolderId || DEFAULT_VAULT_DATA.DEFAULT_FOLDER_NAME;

      const shouldTryDecrypt = await this.#promptConfirmModal(
        tTyped("vault.modal.decryptErrorTitle"),
        tTyped("vault.modal.retryDecryptPrompt", { name: item.name }),
      );
      if (!shouldTryDecrypt) return;

      const otherPassword = await this.#promptPasswordModal(
        tTyped("vault.modal.enterOtherPasswordTitle"),
        tTyped("vault.modal.enterOtherPasswordMessage", { name: item.name }),
      );
      if (!otherPassword) return;

      const decryptOne = async (targetItem: FolderFiles[number]) => {
        if (REPLACERS.isWeb) {
          return await windowModule.vault.decryptFile(
            folderId,
            targetItem,
            otherPassword,
          );
        }
        return await decryptSingleVaultFile(targetItem, otherPassword);
      };

      this.#updateFolderItem(folderId, item.originalUri, (f) => ({
        ...f,
        decrypting: true,
      }));

      const firstResult = await decryptOne(item);
      if (!firstResult.success || !firstResult.item) {
        this.#updateFolderItem(folderId, item.originalUri, (f) => ({
          ...f,
          decrypting: false,
          decryptError: true,
        }));
        await alerts.showAlert(
          "common.error",
          "auth.incorrectPassword",
          async () => {},
          { showCancelButton: false },
        );
        return;
      }

      const firstDecrypted: FolderFiles[number] = {
        ...firstResult.item,
        decrypting: false,
        decryptError: false,
        previewUri: item.previewUri ?? firstResult.item.previewUri,
      };
      this.#updateFolderItem(folderId, item.originalUri, () => firstDecrypted);

      const recoveredItems: FolderFiles = [firstDecrypted];
      const currentFolderFiles = this.#state.folders[folderId];
      const remainingFailed = Array.isArray(currentFolderFiles)
        ? currentFolderFiles.filter(
            (f) =>
              f.decryptError &&
              normalizeVaultUri(f.originalUri) !==
                normalizeVaultUri(item.originalUri),
          )
        : [];

      if (remainingFailed.length > 0) {
        const shouldRetryRemaining = await this.#promptConfirmModal(
          tTyped("vault.modal.retryRemainingFailedTitle"),
          tTyped("vault.modal.retryRemainingFailedMessage", {
            count: String(remainingFailed.length),
          }),
        );

        if (shouldRetryRemaining) {
          await Helper.Arrays.forEachQueue(
            2,
            remainingFailed,
            async (failedItem) => {
              this.#updateFolderItem(folderId, failedItem.originalUri, (f) => ({
                ...f,
                decrypting: true,
              }));

              const otherResult = await decryptOne(failedItem);
              if (otherResult.success && otherResult.item) {
                const decryptedItem: FolderFiles[number] = {
                  ...otherResult.item,
                  decrypting: false,
                  decryptError: false,
                  previewUri:
                    failedItem.previewUri ?? otherResult.item.previewUri,
                };
                this.#updateFolderItem(
                  folderId,
                  failedItem.originalUri,
                  () => decryptedItem,
                );
                recoveredItems.push(decryptedItem);
              } else {
                this.#updateFolderItem(
                  folderId,
                  failedItem.originalUri,
                  (f) => ({
                    ...f,
                    decrypting: false,
                    decryptError: true,
                  }),
                );
              }
            },
          );
        }
      }

      const updateMsg =
        recoveredItems.length === 1
          ? tTyped("vault.modal.updateFilePasswordSingleMessage", {
              name: recoveredItems[0].name,
            })
          : tTyped("vault.modal.updateFilePasswordMultipleMessage", {
              count: String(recoveredItems.length),
            });

      const shouldUpdatePassword = await this.#promptConfirmModal(
        tTyped("vault.modal.updateFilePasswordTitle"),
        updateMsg,
      );

      if (shouldUpdatePassword) {
        const enteredCurrentPassword = await this.#promptPasswordModal(
          tTyped("vault.modal.enterCurrentPasswordTitle"),
          tTyped("vault.modal.enterCurrentPasswordMessage", {
            folderName: folderId,
          }),
        );
        if (!enteredCurrentPassword) return;

        const passwords = storageManagement.get(
          "VAULT_PASSWORD",
          {} as Record<string, string>,
        );
        const currentFolderPassword = passwords[folderId];

        if (enteredCurrentPassword !== currentFolderPassword) {
          await alerts.showAlert(
            "common.error",
            "auth.incorrectPassword",
            async () => {},
            { showCancelButton: false },
          );
          return;
        }

        let updatedCount = 0;
        await Helper.Arrays.forEachQueue(2, recoveredItems, async (recItem) => {
          const ok = REPLACERS.isWeb
            ? await windowModule.vault.reencryptFile(
                recItem,
                enteredCurrentPassword,
              )
            : await reencryptVaultFile(
                recItem.uri,
                recItem.originalUri,
                enteredCurrentPassword,
              );
          if (ok) updatedCount++;
        });

        modalRef.openSnackBar?.(
          tTyped(
            updatedCount === recoveredItems.length
              ? "vault.modal.passwordUpdatedSuccess"
              : "vault.modal.passwordUpdateError",
          ),
        );
        return;
      }

      const deleteMsg =
        recoveredItems.length === 1
          ? tTyped("vault.modal.deleteDecryptedPromptMessage", {
              name: recoveredItems[0].name,
            })
          : tTyped("vault.modal.deleteMultipleDecryptedPromptMessage", {
              count: String(recoveredItems.length),
            });

      const shouldDelete = await this.#promptConfirmModal(
        tTyped("vault.modal.deleteTitle"),
        deleteMsg,
      );
      if (!shouldDelete) return;

      recoveredItems.forEach((recItem) =>
        this.#functions.deleteFile(recItem, folderId),
      );
    },

    deleteFile: (file, targetFolderId) => {
      const folderId =
        targetFolderId ||
        this.#state.currentFolderId ||
        DEFAULT_VAULT_DATA.DEFAULT_FOLDER_NAME;

      const folderFiles = this.#state.folders[folderId];
      if (!folderFiles || folderFiles === "locked") return;

      const currentKey = getFileSelectionKey(file);

      this.#setSlice("folders", (previous) => {
        const currentFiles = previous[folderId];
        if (!Array.isArray(currentFiles)) return previous;

        return {
          ...previous,
          [folderId]: currentFiles.filter(
            (f) => f.originalUri !== file.originalUri,
          ),
        };
      });

      this.#setSlice("filesSelected", (previous) => {
        const updated = cloneDeep(previous);
        if (!updated.files[folderId]) return previous;

        delete updated.files[folderId][currentKey];
        if (!Object.keys(updated.files[folderId]).length)
          delete updated.files[folderId];
        if (!Object.keys(updated.files).length) updated.selecting = false;

        return updated;
      });

      if (REPLACERS.isWeb) {
        [file.uri, file.originalUri, file.previewUri].forEach((uri) => {
          if (!uri) return;
          void windowModule.file.remove(uri);
        });
      } else {
        [file.uri, file.originalUri, file.previewUri].forEach((uri) => {
          if (!uri) return;
          try {
            new FileSystem.File(uri).delete();
          } catch {
            // ignore error
          }
        });

        void (async () => {
          const result = await this.#dbService.deleteByUri(file.originalUri);
          if (!result.deletedRow?.video) return;

          try {
            new FileSystem.File(result.deletedRow.video).delete();
          } catch {
            // ignore error
          }
        })();
      }
    },

    actionWithFile: (action, item, folderId) => {
      const currentFolderId =
        this.#state.currentFolderId || DEFAULT_VAULT_DATA.DEFAULT_FOLDER_NAME;

      const directory = storageManagement.get("VAULT_DIRECTORY", "");
      const targetDir = new FileSystem.Directory(directory, folderId);
      const targetOriginalUri = new FileSystem.File(targetDir, item.name).uri;
      const nextItem = {
        ...item,
        originalUri: targetOriginalUri,
      };

      this.#setSlice("folders", (previous) => ({
        ...previous,
        ...(action === "copy"
          ? {}
          : {
              [currentFolderId]:
                previous[currentFolderId] === "locked"
                  ? "locked"
                  : previous[currentFolderId].filter(
                      (f) => f.originalUri !== item.originalUri,
                    ),
            }),
        [folderId]:
          previous[folderId] === "locked"
            ? "locked"
            : [...previous[folderId], nextItem],
      }));

      if (REPLACERS.isWeb) {
        windowModule.vault.actionWithItem(action, item, folderId);
      } else {
        void (async () => {
          const result = await actionWithVaultItem(action, item, folderId);
          if (!result.success) return;

          if (action === "move") {
            await this.#dbService.moveEncFile(
              item.originalUri,
              targetOriginalUri,
              folderId,
            );
          } else {
            await this.#dbService.saveEncFile(folderId, targetOriginalUri, {
              isVideo: item.mimeType?.startsWith("video"),
              previewSourceUri: item.uri,
            });
          }
        })();
      }
    },

    renameFile: (file, newName) => {
      const folderId =
        this.#state.currentFolderId || DEFAULT_VAULT_DATA.DEFAULT_FOLDER_NAME;

      const folderFiles = this.#state.folders[folderId];
      if (!folderFiles || folderFiles === "locked") return;

      const nextOriginalUri = getEncryptedUriByName(file.originalUri, newName);

      this.#setSlice("folders", (previous) => ({
        ...previous,
        [folderId]: folderFiles.map((f) =>
          f.originalUri === file.originalUri
            ? { ...f, name: newName, originalUri: nextOriginalUri }
            : f,
        ),
      }));

      if (REPLACERS.isWeb) {
        windowModule.vault.renameItem(file, newName);
      } else {
        void (async () => {
          const result = await renameVaultItem(file, newName);
          if (!result.success) return;

          await this.#dbService.renameEncFile(
            file.originalUri,
            nextOriginalUri,
          );
        })();
      }
    },

    getTypeModalData: (
      mimeType: DownloadableMimeType | Falsy,
    ): ModalData["type"] => {
      if (!mimeType || mimeType === "none") return "none";

      let typeMain = mimeType.split("/")[0] as ModalData["type"];

      switch (typeMain) {
        case "audio":
        case "image":
        case "video":
          break;
        default:
          if (mimeType === "application/pdf") typeMain = "pdf";
          break;
      }

      return typeMain;
    },

    selectFile: async (item) => {
      const currentFolderId =
        this.#state.currentFolderId || DEFAULT_VAULT_DATA.DEFAULT_FOLDER_NAME;
      const fileKey = getFileSelectionKey(item);
      const isSelected =
        !!this.#state.filesSelected.files[currentFolderId]?.[fileKey];

      if (isSelected) {
        this.#setSlice("filesSelected", (previous) => {
          const updated = cloneDeep(previous);
          delete updated.files[currentFolderId][fileKey];
          if (!Object.keys(updated.files[currentFolderId]).length) {
            delete updated.files[currentFolderId];
          }

          if (!Object.keys(updated.files).length) updated.selecting = false;

          return updated;
        });
      } else {
        this.#setSlice("filesSelected", (previous) => {
          if (this.#state.folders[currentFolderId] === "locked")
            return previous;

          const updated = cloneDeep(previous);
          if (!updated.files[currentFolderId])
            updated.files[currentFolderId] = {};
          updated.selecting = true;
          updated.lastIndex =
            this.#state.folders[currentFolderId].indexOf(item) ?? null;
          updated.files[currentFolderId][fileKey] = true;
          return updated;
        });
      }
    },

    renameFolder: async (folderId, newName) => {
      this.#setSlice("folders", (previous) => {
        const updatedFolders = cloneDeep(previous);
        updatedFolders[newName] = cloneDeep(updatedFolders[folderId]);
        delete updatedFolders[folderId];
        return updatedFolders;
      });

      if (this.#state.currentFolderId === folderId) {
        this.#setSlice("currentFolderId", newName);
      }

      if (REPLACERS.isWeb) {
        windowModule.vault.renameFolder(folderId, newName);
      } else {
        const directory = storageManagement.get("VAULT_DIRECTORY", "");
        const oldFolderPath = new FileSystem.Directory(directory, folderId);
        try {
          oldFolderPath.rename(newName);
        } catch {
          // ignore error
        }

        void this.#dbService.renameFolderId(folderId, newName);
      }
    },

    deleteFolder: async (folderId) => {
      this.#setSlice("filesSelected", (previous) => {
        const updated = cloneDeep(previous);
        delete updated.files[folderId];
        if (!Object.keys(updated.files).length) updated.selecting = false;
        return updated;
      });

      this.#setSlice("folders", (previous) => {
        const updatedFolders = cloneDeep(previous);
        delete updatedFolders[folderId];
        return updatedFolders;
      });

      if (this.#state.currentFolderId === folderId) {
        const nextFolder = Object.keys(this.#state.folders)[0] || "";
        this.#setSlice("currentFolderId", nextFolder);
      }

      if (REPLACERS.isWeb) {
        windowModule.vault.deleteFolder(folderId);
      } else {
        const deletedRows = await this.#dbService.deleteByFolderId(folderId);
        deletedRows.deletedRows.forEach((row) => {
          [row.uri, row.video].forEach((uri) => {
            if (!uri) return;
            try {
              new FileSystem.File(uri).delete();
            } catch {
              // ignore error
            }
          });
        });
        if (folderId === DEFAULT_VAULT_DATA.DEFAULT_FOLDER_NAME) return;

        const directory = storageManagement.get("VAULT_DIRECTORY", "");
        try {
          const folderPath = new FileSystem.Directory(directory, folderId);
          folderPath.delete();
        } catch {
          // ignore error
        }
      }
    },

    saveTextFile: async (item, content) => {
      try {
        const folderId =
          this.#state.currentFolderId || DEFAULT_VAULT_DATA.DEFAULT_FOLDER_NAME;

        const passwords = storageManagement.get(
          "VAULT_PASSWORD",
          {} as Record<string, string>,
        );
        const password = passwords[folderId];
        if (!password) {
          modalRef.openSnackBar?.(tTyped("vault.textEditor.saveError"));
          return false;
        }

        let success = false;
        if (REPLACERS.isWeb) {
          success = await windowModule.vault.saveTextFile(
            item,
            content,
            password,
          );
        } else {
          const written = await writeVaultTextFile(item.uri, content);
          if (written) {
            success = await encryptFile(item.uri, item.originalUri, password);
          }
        }

        if (success) {
          const nextSize = new Blob([content]).size;
          this.#setSlice("folders", (previous) => {
            const folderList = previous[folderId];
            if (!Array.isArray(folderList)) return previous;

            return {
              ...previous,
              [folderId]: folderList.map((f) =>
                f.originalUri === item.originalUri
                  ? { ...f, size: nextSize }
                  : f,
              ),
            };
          });
        }

        modalRef.openSnackBar?.(
          tTyped(
            success
              ? "vault.textEditor.saveSuccess"
              : "vault.textEditor.saveError",
          ),
        );
        return success;
      } catch (error) {
        logger.error("Error saving vault text file:", error);
        modalRef.openSnackBar?.(tTyped("vault.textEditor.saveError"));
        return false;
      }
    },

    exportBackup: async (onProgress): Promise<VaultBackupExportResult> => {
      try {
        const zipPassword = await this.#promptBackupPasswordModal();
        if (!zipPassword) return { success: false, canceled: true };

        const passwords = storageManagement.get(
          "VAULT_PASSWORD",
          {} as Record<string, string>,
        );
        const settings = this.#state.settings;

        if (REPLACERS.isWeb) {
          onProgress?.(0.2);
          const result = await windowModule.vault.exportBackup(
            zipPassword,
            passwords,
            settings,
          );
          if (result.success) onProgress?.(1);
          return result;
        }

        return await exportVaultBackupNative(
          zipPassword,
          passwords,
          settings,
          this.#dbService,
          onProgress,
        );
      } catch (error) {
        logger.error("Error exporting vault backup:", error);
        return {
          success: false,
          error: error instanceof Error ? error.message : String(error),
        };
      }
    },

    importBackup: async (onProgress): Promise<VaultBackupImportResult> => {
      let tempDirToClean = "";
      try {
        const zipPath = REPLACERS.isWeb
          ? await windowModule.vault.pickBackupFile()
          : await pickBackupZipNative();

        if (!zipPath) return { success: false, canceled: true };

        const zipPassword = await this.#promptPasswordModal(
          tTyped("vault.backup.enterImportPasswordTitle"),
          tTyped("vault.backup.enterImportPasswordMessage"),
        );

        if (!zipPassword) return { success: false, canceled: true };

        onProgress?.(0.15);
        const inspectResult = REPLACERS.isWeb
          ? await windowModule.vault.inspectBackup(zipPath, zipPassword)
          : await inspectVaultBackupNative(zipPath, zipPassword);

        if (
          !inspectResult.success ||
          !inspectResult.tempDir ||
          !inspectResult.manifest
        ) {
          return {
            success: false,
            wrongPassword: inspectResult.wrongPassword,
            error: inspectResult.error,
          };
        }

        tempDirToClean = inspectResult.tempDir;

        const mode = await this.#promptImportModeModal(
          inspectResult.manifest.folders.length,
          inspectResult.manifest.database.encryptedFiles.length,
        );

        if (!mode) {
          if (REPLACERS.isWeb) {
            await windowModule.vault.cleanupTempBackup(tempDirToClean);
          } else {
            await cleanupTempBackupNative(tempDirToClean);
          }
          tempDirToClean = "";
          return { success: false, canceled: true };
        }

        const existingPasswords = storageManagement.get(
          "VAULT_PASSWORD",
          {} as Record<string, string>,
        );
        const existingSettings = this.#state.settings;

        const importResult = REPLACERS.isWeb
          ? await windowModule.vault.applyImportedBackup(
              tempDirToClean,
              mode,
              existingPasswords,
              existingSettings,
            )
          : await applyImportedVaultBackupNative(
              tempDirToClean,
              mode,
              existingPasswords,
              existingSettings,
              this.#dbService,
              (p) => onProgress?.(0.2 + p * 0.8),
            );

        tempDirToClean = "";

        if (!importResult.success) return importResult;

        if (importResult.nextPasswords) {
          storageManagement.save("VAULT_PASSWORD", importResult.nextPasswords);
        }
        if (importResult.nextSettings) {
          storageManagement.save("VAULT_SETTINGS", importResult.nextSettings);
        }

        if (REPLACERS.isWeb) {
          await windowModule.vault.clearDecryptedFolder();
        } else {
          await clearDecryptedFolderDirectory();
        }

        const restoredFolderNames = Object.keys(
          importResult.nextPasswords ??
            storageManagement.get("VAULT_PASSWORD", {}),
        );
        const finalFolderNames = restoredFolderNames.length
          ? restoredFolderNames
          : [DEFAULT_VAULT_DATA.DEFAULT_FOLDER_NAME];

        this.#setState((previous) => ({
          ...previous,
          files: [],
          filesSelected: defaultFilesSelected,
          filesUploading: {},
          filesDecrypting: {},
          settings: importResult.nextSettings ?? previous.settings,
          currentFolderId: finalFolderNames.includes(previous.currentFolderId)
            ? previous.currentFolderId
            : finalFolderNames[0],
          folders: finalFolderNames.reduce(
            (acc, folder) => {
              acc[folder] = "locked";
              return acc;
            },
            {} as VaultDomainState["folders"],
          ),
        }));

        onProgress?.(1);
        return importResult;
      } catch (error) {
        logger.error("Error importing vault backup:", error);
        return {
          success: false,
          error: error instanceof Error ? error.message : String(error),
        };
      } finally {
        if (tempDirToClean) {
          if (REPLACERS.isWeb) {
            await windowModule.vault
              .cleanupTempBackup(tempDirToClean)
              .catch(() => {});
          } else {
            await cleanupTempBackupNative(tempDirToClean).catch(() => {});
          }
        }
      }
    },
  };

  public getFunctions = (): VaultFunctions => this.#functions;

  constructor() {
    super();

    registerVaultFunctionsGetter(() => this.getFunctions());
  }
}

export const vaultDomainServiceManager = new InstanceManager(
  () => new VaultDomainService(),
  5 * 60 * 1000,
  () => {
    notificationsManager.sendNotification({
      type: "info",
      title: tTyped("vault.lock"),
      message: tTyped("vault.lockMessage"),
      channelId: "vaultNotifications",
      reasonNotification: "vaultNotifications",
    });
  },
);
