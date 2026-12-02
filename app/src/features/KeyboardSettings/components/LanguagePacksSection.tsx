import Button from "@components/Button/screens";
import { View } from "react-native";
import { File, Paths } from "expo-file-system";
import { useLanguage } from "@context/LanguageContext";
import { keyboardModule } from "@modules";
import * as DocumentPicker from "expo-document-picker";
import { Logger, memoDeep } from "@utils";
import { KeyboardLanguagePackInfo } from "@types";
import { toggleActiveLanguagePack } from "../utils/keyboardSettingsHelpers";
import useStylesKeyboardSettingsScreen from "../styles/useStylesKeyboardSettingsScreen";
import { Chip, Switch, Text, TextInput } from "react-native-paper";
import React, { useCallback, useEffect, useState } from "react";

const logger = new Logger("KeyboardLanguagePacksSection");

const SHA256_REGEX = /^[0-9a-f]{64}$/;
const PACK_CODE_REGEX = /^[a-z]{2,8}(-[a-z0-9]{2,8})?$/;

type RemoteManifestPack = {
  code: string;
  sha256: string;
  version: number;
  sizeBytes: number;
  downloadUrl: string;
  displayName: string;
  hasInkModel: boolean;
  hasNeuralModel: boolean;
};

type LanguagePacksSectionProps = {
  manifestUrl: string;
  activeLanguagePacks: string[];
  onUpdateManifestUrl: (nextUrl: string) => void;
  onActivePacksChanged: (nextPacks: string[]) => Promise<void>;
  onPacksUpdated?: () => Promise<void>;
};

const formatInstalledPackTitle = (pack: KeyboardLanguagePackInfo): string =>
  `${pack.displayName} (${pack.code.toUpperCase()})`;

const formatAvailablePackTitle = (pack: RemoteManifestPack): string =>
  `${pack.displayName} (${pack.code.toUpperCase()} - ${Math.max(1, Math.round(pack.sizeBytes / 1024))} KB)`;

const isValidRemotePack = (value: unknown): value is RemoteManifestPack => {
  if (!value || typeof value !== "object") return false;
  const candidate = value as Partial<RemoteManifestPack>;
  return (
    typeof candidate.code === "string" &&
    PACK_CODE_REGEX.test(candidate.code.trim().toLowerCase()) &&
    typeof candidate.displayName === "string" &&
    typeof candidate.version === "number" &&
    typeof candidate.downloadUrl === "string" &&
    typeof candidate.sizeBytes === "number" &&
    typeof candidate.sha256 === "string" &&
    typeof candidate.hasNeuralModel === "boolean" &&
    typeof candidate.hasInkModel === "boolean"
  );
};

const LanguagePacksSection: React.FC<LanguagePacksSectionProps> = ({
  manifestUrl,
  activeLanguagePacks,
  onUpdateManifestUrl,
  onActivePacksChanged,
  onPacksUpdated,
}) => {
  const { t } = useLanguage();
  const { styles } = useStylesKeyboardSettingsScreen();

  const [installedPacks, setInstalledPacks] = useState<
    KeyboardLanguagePackInfo[]
  >([]);
  const [availablePacks, setAvailablePacks] = useState<RemoteManifestPack[]>(
    [],
  );
  const [isBusy, setIsBusy] = useState<boolean>(false);
  const [feedbackText, setFeedbackText] = useState<string>("");
  const [manualPackCode, setManualPackCode] = useState<string>("");

  const loadInstalledPacks = useCallback(async () => {
    try {
      const packs = await keyboardModule.listInstalledLanguagePacks();
      setInstalledPacks(packs);
    } catch (error) {
      logger.error("Failed listing installed language packs:", error);
    }
  }, []);

  const handleFetchManifest = useCallback(async () => {
    const trimmed = manifestUrl.trim();
    if (!trimmed.toLowerCase().startsWith("https://")) {
      setFeedbackText(t("keyboardSettings.packs.invalidHttpsUrl"));
      return;
    }

    setIsBusy(true);
    setFeedbackText("");
    try {
      const response = await fetch(trimmed);
      if (!response.ok) {
        setFeedbackText(
          t("keyboardSettings.packs.installError", {
            error: `HTTP ${response.status}`,
          }),
        );
        return;
      }
      const parsed: unknown = await response.json();
      if (
        !parsed ||
        typeof parsed !== "object" ||
        !Array.isArray((parsed as { packs?: unknown }).packs)
      ) {
        setFeedbackText(
          t("keyboardSettings.packs.installError", {
            error: "INVALID_MANIFEST",
          }),
        );
        return;
      }
      const validPacks = (parsed as { packs: unknown[] }).packs.filter(
        isValidRemotePack,
      );
      setAvailablePacks(validPacks);
    } catch (error) {
      logger.error("Failed fetching language pack manifest:", error);
      setFeedbackText(
        t("keyboardSettings.packs.installError", {
          error: error instanceof Error ? error.message : String(error),
        }),
      );
    } finally {
      setIsBusy(false);
    }
  }, [t, manifestUrl]);

  const handleDownloadInstall = useCallback(
    async (pack: RemoteManifestPack) => {
      const normalizedSha = pack.sha256.trim().toLowerCase();
      if (!pack.downloadUrl.trim().toLowerCase().startsWith("https://")) {
        setFeedbackText(t("keyboardSettings.packs.invalidHttpsUrl"));
        return;
      }
      if (!SHA256_REGEX.test(normalizedSha)) {
        setFeedbackText(t("keyboardSettings.packs.checksumMismatch"));
        return;
      }

      setIsBusy(true);
      setFeedbackText(t("keyboardSettings.packs.installing"));
      const tempFile = new File(
        Paths.cache,
        `kb_pack_${pack.code}_${Date.now()}.zip`,
      );
      try {
        const task = File.createDownloadTask(pack.downloadUrl, tempFile);
        const downloaded = await task.downloadAsync();
        if (!downloaded || !downloaded.exists || downloaded.size <= 0) {
          setFeedbackText(
            t("keyboardSettings.packs.installError", {
              error: "EMPTY_DOWNLOAD",
            }),
          );
          return;
        }

        const result = await keyboardModule.installLanguagePack({
          code: pack.code,
          localArchivePath: downloaded.uri,
          expectedSha256: normalizedSha,
          activateOnInstall: true,
        });
        if (!result.success) {
          setFeedbackText(
            result.error === "SHA256_MISMATCH"
              ? t("keyboardSettings.packs.checksumMismatch")
              : t("keyboardSettings.packs.installError", {
                  error: result.error ?? "UNKNOWN",
                }),
          );
          return;
        }

        await loadInstalledPacks();
        if (onPacksUpdated) await onPacksUpdated();
        setFeedbackText(
          t("keyboardSettings.packs.installSuccess", { code: result.code }),
        );
      } catch (error) {
        logger.error("Failed downloading language pack:", error);
        setFeedbackText(
          t("keyboardSettings.packs.installError", {
            error: error instanceof Error ? error.message : String(error),
          }),
        );
      } finally {
        try {
          if (tempFile.exists) {
            tempFile.delete();
          }
        } catch {
          // Ignore temp file cleanup failure
        }
        setIsBusy(false);
      }
    },
    [t, loadInstalledPacks, onPacksUpdated],
  );

  const handleImportArchive = useCallback(async () => {
    setIsBusy(true);
    setFeedbackText(t("keyboardSettings.packs.installing"));
    try {
      const picked = await DocumentPicker.getDocumentAsync({
        type: ["application/zip", "application/octet-stream"],
        copyToCacheDirectory: true,
      });
      if (picked.canceled || !picked.assets || picked.assets.length === 0) {
        setFeedbackText("");
        return;
      }
      const asset = picked.assets[0];
      const fromName = asset.name
        ? asset.name.split(/[-_.]/)[0]?.trim().toLowerCase()
        : "";
      const targetCode = (manualPackCode.trim().toLowerCase() || fromName)
        .trim()
        .toLowerCase();
      if (!PACK_CODE_REGEX.test(targetCode)) {
        setFeedbackText(
          t("keyboardSettings.packs.installError", { error: "INVALID_CODE" }),
        );
        return;
      }

      const result = await keyboardModule.installLanguagePack({
        code: targetCode,
        localArchivePath: asset.uri,
        activateOnInstall: true,
      });
      if (!result.success) {
        setFeedbackText(
          result.error === "SHA256_MISMATCH"
            ? t("keyboardSettings.packs.checksumMismatch")
            : t("keyboardSettings.packs.installError", {
                error: result.error ?? "UNKNOWN",
              }),
        );
        return;
      }

      await loadInstalledPacks();
      if (onPacksUpdated) await onPacksUpdated();
      setFeedbackText(
        t("keyboardSettings.packs.installSuccess", { code: result.code }),
      );
    } catch (error) {
      logger.error("Failed importing local language pack archive:", error);
      setFeedbackText(
        t("keyboardSettings.packs.installError", {
          error: error instanceof Error ? error.message : String(error),
        }),
      );
    } finally {
      setIsBusy(false);
    }
  }, [t, manualPackCode, loadInstalledPacks, onPacksUpdated]);

  const handleToggleActive = useCallback(
    async (pack: KeyboardLanguagePackInfo, nextVal: boolean) => {
      const safeList = toggleActiveLanguagePack(
        activeLanguagePacks,
        pack.code,
        nextVal,
      );
      await onActivePacksChanged(safeList);
      await loadInstalledPacks();
    },
    [loadInstalledPacks, activeLanguagePacks, onActivePacksChanged],
  );

  const handleRemovePack = useCallback(
    async (code: string) => {
      setIsBusy(true);
      try {
        const removed = await keyboardModule.removeLanguagePack(code);
        if (removed) {
          await loadInstalledPacks();
          if (onPacksUpdated) await onPacksUpdated();

          setFeedbackText(t("keyboardSettings.packs.removeSuccess", { code }));
        }
      } catch (error) {
        logger.error("Failed removing language pack:", error);
        setFeedbackText(
          t("keyboardSettings.packs.installError", {
            error: error instanceof Error ? error.message : String(error),
          }),
        );
      } finally {
        setIsBusy(false);
      }
    },
    [t, loadInstalledPacks, onPacksUpdated],
  );

  useEffect(() => {
    loadInstalledPacks().catch(() => {});
  }, [loadInstalledPacks, activeLanguagePacks]);

  return (
    <View style={styles.section}>
      <Text style={styles.subtitle}>{t("keyboardSettings.packs.title")}</Text>

      <TextInput
        mode="outlined"
        label={t("keyboardSettings.packs.manifestUrl")}
        value={manifestUrl}
        onChangeText={onUpdateManifestUrl}
        autoCapitalize="none"
        autoCorrect={false}
      />

      <TextInput
        mode="outlined"
        label={t("keyboardSettings.packs.packCodeLabel")}
        value={manualPackCode}
        onChangeText={setManualPackCode}
        autoCapitalize="none"
        autoCorrect={false}
      />

      <View style={styles.rowBetween}>
        <View style={styles.flexItem}>
          <Button
            label={t("keyboardSettings.packs.fetchManifest")}
            handlePress={() => void handleFetchManifest()}
            disabled={isBusy}
            customStyles={{
              button: styles.button,
              textButton: styles.buttonLabel,
            }}
          />
        </View>
        <View style={styles.flexItem}>
          <Button
            label={t("keyboardSettings.packs.importArchive")}
            handlePress={() => void handleImportArchive()}
            disabled={isBusy}
            customStyles={{
              button: styles.button,
              textButton: styles.buttonLabel,
            }}
          />
        </View>
      </View>

      {feedbackText.length > 0 && (
        <Text style={styles.statsText}>{feedbackText}</Text>
      )}

      <Text style={styles.sliderHeader}>
        {t("keyboardSettings.packs.installedSection")}
      </Text>

      {installedPacks.length === 0 ? (
        <Text style={styles.statsText}>
          {t("keyboardSettings.packs.emptyPacks")}
        </Text>
      ) : (
        installedPacks.map((pack) => (
          <View key={pack.code} style={styles.packCard}>
            <View style={styles.rowBetween}>
              <Text style={styles.rowLabel}>
                {formatInstalledPackTitle(pack)}
              </Text>
              <Switch
                value={pack.isActive}
                onValueChange={(nextVal) =>
                  void handleToggleActive(pack, nextVal)
                }
              />
            </View>
            <View style={styles.chipsWrap}>
              {pack.isBuiltIn && !pack.isInstalled && (
                <Chip>{t("keyboardSettings.packs.builtInBadge")}</Chip>
              )}
              {pack.hasNeuralModel && (
                <Chip>{t("keyboardSettings.packs.neuralBadge")}</Chip>
              )}
              {pack.hasInkModel && (
                <Chip>{t("keyboardSettings.packs.inkBadge")}</Chip>
              )}
              {pack.isActive && (
                <Chip>{t("keyboardSettings.packs.activeToggle")}</Chip>
              )}
            </View>
            {pack.isInstalled && (
              <Button
                label={t("keyboardSettings.packs.removePack")}
                handlePress={() => void handleRemovePack(pack.code)}
                disabled={isBusy}
                customStyles={{
                  button: styles.button,
                  textButton: styles.buttonLabel,
                }}
              />
            )}
          </View>
        ))
      )}

      {availablePacks.length > 0 && (
        <>
          <Text style={styles.sliderHeader}>
            {t("keyboardSettings.packs.availableSection")}
          </Text>
          {availablePacks.map((pack) => (
            <View key={pack.code} style={styles.packCard}>
              <Text style={styles.rowLabel}>
                {formatAvailablePackTitle(pack)}
              </Text>
              <View style={styles.chipsWrap}>
                {pack.hasNeuralModel && (
                  <Chip>{t("keyboardSettings.packs.neuralBadge")}</Chip>
                )}
                {pack.hasInkModel && (
                  <Chip>{t("keyboardSettings.packs.inkBadge")}</Chip>
                )}
              </View>
              <Button
                label={t("keyboardSettings.packs.downloadInstall")}
                handlePress={() => void handleDownloadInstall(pack)}
                disabled={isBusy}
                customStyles={{
                  button: styles.button,
                  textButton: styles.buttonLabel,
                }}
              />
            </View>
          ))}
        </>
      )}
    </View>
  );
};

export default memoDeep(LanguagePacksSection);
