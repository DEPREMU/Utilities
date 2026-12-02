package com.package.name.keyboard

import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings
import android.view.inputmethod.InputMethodManager
import com.facebook.react.bridge.Arguments
import com.facebook.react.bridge.JavaOnlyArray
import com.facebook.react.bridge.JavaOnlyMap
import com.facebook.react.bridge.Promise
import com.facebook.react.bridge.ReactApplicationContext
import com.facebook.react.bridge.ReactContextBaseJavaModule
import com.facebook.react.bridge.ReactMethod
import com.facebook.react.bridge.ReadableArray
import com.facebook.react.bridge.ReadableMap
import com.facebook.react.bridge.ReadableType
import com.facebook.react.bridge.WritableArray
import com.facebook.react.bridge.WritableMap
import com.package.name.keyboard.contracts.KeyboardCommandRepository
import com.package.name.keyboard.engine.BigramEntry
import com.package.name.keyboard.engine.KeyboardSuggestionCoordinator
import com.package.name.keyboard.engine.LanguagePackManager
import com.package.name.keyboard.engine.LanguagePackMetadata
import com.package.name.keyboard.engine.TrigramEntry
import com.package.name.keyboard.state.ClipboardRepository
import com.package.name.keyboard.state.KeyboardSettingsRepository
import com.package.name.keyboard.state.KeyboardTelemetryTracker
import com.package.name.keyboard.ui.KeyboardThemeManager
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

class KeyboardModule(
    reactContext: ReactApplicationContext,
) : ReactContextBaseJavaModule(reactContext) {
    private val settingsRepo by lazy { KeyboardSettingsRepository(reactApplicationContext) }
    private val themeManager by lazy { KeyboardThemeManager(reactApplicationContext) }
    private val languagePackManager by lazy { LanguagePackManager(reactApplicationContext.filesDir) }

    private companion object {
        private const val MAX_LAYOUT_ROWS = 8
        private const val MAX_LAYOUT_KEYS_PER_ROW = 24
        private const val BACKUP_SCHEMA_VERSION = 1
        private val VALID_INPUT_MODES = setOf("letters", "symbols", "special", "editing", "media")
    }

    override fun getName(): String = "KeyboardModule"

    @ReactMethod
    fun sendKey(
        key: String,
        promise: Promise,
    ) {
        KeyboardCommandRepository.sendCommand(KeyboardCommandRepository.Command.CommitText(key))
        promise.resolve("Key sent: $key")
    }

    @ReactMethod
    fun backspace(promise: Promise) {
        KeyboardCommandRepository.sendCommand(KeyboardCommandRepository.Command.Delete)
        promise.resolve(true)
    }

    @ReactMethod
    fun enter(promise: Promise) {
        KeyboardCommandRepository.sendCommand(KeyboardCommandRepository.Command.Enter)
        promise.resolve(true)
    }

    @ReactMethod
    fun setLayout(
        layout: ReadableArray,
        promise: Promise,
    ) {
        try {
            val parsedLayout = parseLayout(layout)
            if (parsedLayout.isEmpty()) {
                promise.reject("ERROR_SET_LAYOUT", "Layout cannot be empty")
                return
            }
            KeyboardCommandRepository.sendCommand(KeyboardCommandRepository.Command.SetLayout(parsedLayout))
            promise.resolve(true)
        } catch (e: Exception) {
            promise.reject("ERROR_SET_LAYOUT", e)
        }
    }

    @ReactMethod
    fun resetLayout(promise: Promise) {
        KeyboardCommandRepository.sendCommand(KeyboardCommandRepository.Command.ResetLayout)
        promise.resolve(true)
    }

    @ReactMethod
    fun setClipboardSuggestions(
        list: ReadableArray,
        promise: Promise,
    ) {
        try {
            val seenContent = HashSet<String>(minOf(list.size(), ClipboardRepository.MAX_CLIPBOARD_ITEMS))
            val items = ArrayList<ClipboardRepository.ClipboardEntry>(
                minOf(list.size(), ClipboardRepository.MAX_CLIPBOARD_ITEMS),
            )
            for (i in 0 until list.size()) {
                if (items.size >= ClipboardRepository.MAX_CLIPBOARD_ITEMS) break
                val entry = when (list.getType(i)) {
                    ReadableType.String -> {
                        list.getString(i)?.trim()?.takeIf { it.isNotEmpty() }?.let { content ->
                            ClipboardRepository.ClipboardEntry(id = null, content = content)
                        }
                    }
                    ReadableType.Map -> parseClipboardItem(list.getMap(i))
                    else -> null
                } ?: continue

                if (seenContent.add(entry.content)) {
                    items.add(entry)
                }
            }
            CustomKeyboard.setClipboardSuggestionsFromModule(items)
            promise.resolve(true)
        } catch (e: Exception) {
            promise.reject("ERROR_CLIPBOARD_SUGGESTIONS", e)
        }
    }

    @ReactMethod
    fun setInputMode(
        mode: String,
        promise: Promise,
    ) {
        val normalized = mode.trim().lowercase(Locale.ROOT)
        if (normalized !in VALID_INPUT_MODES) {
            promise.reject("ERROR_SET_INPUT_MODE", "Unsupported input mode: $mode")
            return
        }
        KeyboardCommandRepository.sendCommand(KeyboardCommandRepository.Command.SetInputMode(normalized))
        promise.resolve(true)
    }

    @ReactMethod
    fun getKeyboardSettings(promise: Promise) {
        try {
            val snapshot = settingsRepo.exportSettingsSnapshot(themeManager)
            promise.resolve(mapToWritableMap(snapshot))
        } catch (e: Exception) {
            promise.reject("ERROR_GET_SETTINGS", e)
        }
    }

    @ReactMethod
    fun updateKeyboardSettings(
        patch: ReadableMap,
        promise: Promise,
    ) {
        try {
            val kotlinPatch = readableMapToKotlinMap(patch)
            settingsRepo.applySettingsPatch(kotlinPatch, themeManager, replaceMode = false)
            KeyboardCommandRepository.sendCommand(KeyboardCommandRepository.Command.ReloadSettings)
            if (kotlinPatch["activeLanguagePacks"] != null) {
                KeyboardCommandRepository.sendCommand(KeyboardCommandRepository.Command.ReloadLanguagePacks)
            }
            promise.resolve(true)
        } catch (e: Exception) {
            promise.reject("ERROR_UPDATE_SETTINGS", e)
        }
    }

    @ReactMethod
    fun resetKeyboardSettings(promise: Promise) {
        try {
            settingsRepo.resetSettingsPreservingDictionary()
            themeManager.loadPreferences()
            KeyboardCommandRepository.sendCommand(KeyboardCommandRepository.Command.ReloadSettings)
            KeyboardCommandRepository.sendCommand(KeyboardCommandRepository.Command.ReloadLanguagePacks)
            promise.resolve(true)
        } catch (e: Exception) {
            promise.reject("ERROR_RESET_SETTINGS", e)
        }
    }

    @ReactMethod
    fun exportDictionaryAndNgrams(promise: Promise) {
        try {
            KeyboardSuggestionCoordinator.getActiveInstanceOrNull()?.flushLearnedBackupNow()

            val words = settingsRepo.loadUserDictionary().sorted()
            val learned = settingsRepo.loadLearnedBackup()
            val settings = settingsRepo.exportSettingsSnapshot(themeManager)

            val wordsArray = newWritableArray().apply {
                words.forEach { pushString(it) }
            }
            val bigramsArray = newWritableArray().apply {
                learned.bigrams.forEach { entry ->
                    pushMap(
                        newWritableMap().apply {
                            putString("prev", entry.prev)
                            putString("next", entry.next)
                            putInt("count", entry.count)
                        },
                    )
                }
            }
            val trigramsArray = newWritableArray().apply {
                learned.trigrams.forEach { entry ->
                    pushMap(
                        newWritableMap().apply {
                            putString("w1", entry.w1)
                            putString("w2", entry.w2)
                            putString("w3", entry.w3)
                            putInt("count", entry.count)
                        },
                    )
                }
            }
            val emojiArray = newWritableArray().apply {
                learned.emojiFrequencies.forEach { (emoji, count) ->
                    pushMap(
                        newWritableMap().apply {
                            putString("emoji", emoji)
                            putInt("count", count)
                        },
                    )
                }
            }

            val formatter = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US).apply {
                timeZone = TimeZone.getTimeZone("UTC")
            }

            val bundle = newWritableMap().apply {
                putInt("schemaVersion", BACKUP_SCHEMA_VERSION)
                putString("exportedAtIso", formatter.format(Date()))
                putArray("personalWords", wordsArray)
                putArray("learnedBigrams", bigramsArray)
                putArray("learnedTrigrams", trigramsArray)
                putArray("emojiFrequencies", emojiArray)
                putMap("settings", mapToWritableMap(settings))
            }
            promise.resolve(bundle)
        } catch (e: Exception) {
            promise.reject("ERROR_EXPORT_DICTIONARY", e)
        }
    }

    @ReactMethod
    fun importDictionaryAndNgrams(
        bundle: ReadableMap,
        mode: String,
        promise: Promise,
    ) {
        try {
            val normalizedMode = mode.trim().lowercase(Locale.ROOT)
            if (normalizedMode != "merge" && normalizedMode != "replace") {
                promise.reject("ERROR_IMPORT_DICTIONARY", "Invalid import mode: $mode")
                return
            }

            val schemaVersion = if (bundle.hasKey("schemaVersion") && bundle.getType("schemaVersion") == ReadableType.Number) {
                bundle.getDouble("schemaVersion").toInt()
            } else {
                -1
            }
            if (schemaVersion != BACKUP_SCHEMA_VERSION) {
                promise.reject("ERROR_IMPORT_DICTIONARY", "Unsupported backup schemaVersion: $schemaVersion")
                return
            }

            val replace = normalizedMode == "replace"
            val incomingWords = parsePersonalWords(bundle)
            val mergedWords = if (replace) {
                incomingWords.toMutableSet()
            } else {
                settingsRepo.loadUserDictionary().apply { addAll(incomingWords) }
            }
            settingsRepo.saveUserDictionary(mergedWords)

            val incomingBigrams = parseBigramEntries(bundle)
            val incomingTrigrams = parseTrigramEntries(bundle)
            val incomingEmojis = parseEmojiFrequencies(bundle)
            val (appliedBigrams, appliedTrigrams, appliedEmojis) = settingsRepo.mergeOrReplaceLearnedBackup(
                incomingBigrams = incomingBigrams,
                incomingTrigrams = incomingTrigrams,
                incomingEmojis = incomingEmojis,
                replace = replace,
            )

            var appliedSettings = false
            val settingsMap = if (bundle.hasKey("settings") && bundle.getType("settings") == ReadableType.Map) {
                bundle.getMap("settings")
            } else {
                null
            }
            if (settingsMap != null) {
                val patch = readableMapToKotlinMap(settingsMap).filterValues { it != null }
                if (replace || patch.isNotEmpty()) {
                    settingsRepo.applySettingsPatch(patch, themeManager, replaceMode = replace)
                    appliedSettings = true
                }
            } else if (replace) {
                settingsRepo.resetSettingsPreservingDictionary()
                themeManager.loadPreferences()
                appliedSettings = true
            }

            KeyboardCommandRepository.sendCommand(KeyboardCommandRepository.Command.ReloadDictionaries)
            if (appliedSettings) {
                KeyboardCommandRepository.sendCommand(KeyboardCommandRepository.Command.ReloadSettings)
                val shouldReloadPacks = replace || (settingsMap?.hasKey("activeLanguagePacks") == true)
                if (shouldReloadPacks) {
                    KeyboardCommandRepository.sendCommand(KeyboardCommandRepository.Command.ReloadLanguagePacks)
                }
            }

            val result = newWritableMap().apply {
                putInt("importedWords", incomingWords.size)
                putInt("importedBigrams", appliedBigrams)
                putInt("importedTrigrams", appliedTrigrams)
                putInt("importedEmojis", appliedEmojis)
                putBoolean("appliedSettings", appliedSettings)
            }
            promise.resolve(result)
        } catch (e: Exception) {
            promise.reject("ERROR_IMPORT_DICTIONARY", e)
        }
    }

    @ReactMethod
    fun openKeyboardSystemSettings(promise: Promise) {
        val launched = runCatching {
            val intent = Intent(Settings.ACTION_INPUT_METHOD_SETTINGS).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            reactApplicationContext.startActivity(intent)
            true
        }.getOrDefault(false)
        promise.resolve(launched)
    }

    @ReactMethod
    fun showInputMethodPicker(promise: Promise) {
        val shown = runCatching {
            val imm = reactApplicationContext.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
            if (imm == null) {
                false
            } else {
                imm.showInputMethodPicker()
                true
            }
        }.getOrDefault(false)
        promise.resolve(shown)
    }

    @ReactMethod
    fun installLanguagePack(request: ReadableMap, promise: Promise) {
        try {
            val code = getOptionalString(request, "code").orEmpty()
            val localArchivePath = getOptionalString(request, "localArchivePath").orEmpty()
            val expectedSha256 = getOptionalString(request, "expectedSha256")
            val activateOnInstall = if (
                request.hasKey("activateOnInstall") &&
                request.getType("activateOnInstall") == ReadableType.Boolean
            ) {
                request.getBoolean("activateOnInstall")
            } else {
                true
            }

            val currentActive = settingsRepo.loadActiveLanguagePacks()
            val result = languagePackManager.installPack(
                code = code,
                localArchivePath = localArchivePath,
                expectedSha256 = expectedSha256,
                activeCodes = currentActive,
                context = reactApplicationContext,
                activateOnInstall = activateOnInstall,
            )

            var finalPack = result.pack
            if (result.success) {
                if (activateOnInstall) {
                    val updatedActive = (currentActive + result.code).distinct()
                    settingsRepo.saveActiveLanguagePacks(updatedActive)
                    finalPack = finalPack?.copy(isActive = true)
                }
                KeyboardCommandRepository.sendCommand(KeyboardCommandRepository.Command.ReloadLanguagePacks)
            }

            val out = newWritableMap().apply {
                putBoolean("success", result.success)
                putString("code", result.code)
                if (result.error != null) {
                    putString("error", result.error)
                } else {
                    putNull("error")
                }
                if (finalPack != null) {
                    putMap("pack", packMetaToWritableMap(finalPack))
                } else {
                    putNull("pack")
                }
            }
            promise.resolve(out)
        } catch (e: Exception) {
            promise.reject("ERROR_INSTALL_LANGUAGE_PACK", e)
        }
    }

    @ReactMethod
    fun removeLanguagePack(langCode: String, promise: Promise) {
        try {
            val normalizedCode = LanguagePackManager.normalizeCode(langCode) ?: run {
                promise.resolve(false)
                return
            }
            val removed = languagePackManager.removePack(normalizedCode)
            if (removed) {
                if (normalizedCode != "en" && normalizedCode != "es") {
                    val updatedActive = settingsRepo.loadActiveLanguagePacks()
                        .filterNot { it == normalizedCode }
                        .ifEmpty { listOf("en", "es") }
                    settingsRepo.saveActiveLanguagePacks(updatedActive)
                }
                KeyboardCommandRepository.sendCommand(KeyboardCommandRepository.Command.ReloadLanguagePacks)
            }
            promise.resolve(removed)
        } catch (e: Exception) {
            promise.reject("ERROR_REMOVE_LANGUAGE_PACK", e)
        }
    }

    @ReactMethod
    fun listInstalledLanguagePacks(promise: Promise) {
        try {
            val activeCodes = settingsRepo.loadActiveLanguagePacks()
            val packs = languagePackManager.listPacks(activeCodes)
            val array = newWritableArray()
            for (pack in packs) {
                array.pushMap(packMetaToWritableMap(pack))
            }
            promise.resolve(array)
        } catch (e: Exception) {
            promise.reject("ERROR_LIST_LANGUAGE_PACKS", e)
        }
    }

    private fun packMetaToWritableMap(pack: LanguagePackMetadata): WritableMap {
        return newWritableMap().apply {
            putString("code", pack.code)
            putString("displayName", pack.displayName)
            putInt("version", pack.version)
            putBoolean("isBuiltIn", pack.isBuiltIn)
            putBoolean("isInstalled", pack.isInstalled)
            putBoolean("isActive", pack.isActive)
            putDouble("sizeBytes", pack.sizeBytes.toDouble())
            putString("sha256", pack.sha256)
            putBoolean("hasNeuralModel", pack.hasNeuralModel)
            putBoolean("hasInkModel", pack.hasInkModel)
            if (pack.installedAtIso != null) {
                putString("installedAtIso", pack.installedAtIso)
            } else {
                putNull("installedAtIso")
            }
        }
    }

    @ReactMethod
    fun getKeyboardStatus(promise: Promise) {
        try {
            val coordinator = KeyboardSuggestionCoordinator.getActiveInstanceOrNull()
            coordinator?.flushLearnedBackupNow()
            val imm = reactApplicationContext.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
            val packageName = reactApplicationContext.packageName
            val packagePrefix = "$packageName/"
            val isImeEnabled = runCatching {
                imm?.enabledInputMethodList?.any { info ->
                    info.packageName == packageName || info.id.startsWith(packagePrefix)
                } == true
            }.getOrDefault(false)
            val defaultIme = runCatching {
                Settings.Secure.getString(
                    reactApplicationContext.contentResolver,
                    Settings.Secure.DEFAULT_INPUT_METHOD,
                )
            }.getOrNull()
            val isImeSelected = defaultIme?.startsWith(packagePrefix) == true
            val learned = settingsRepo.loadLearnedBackup()
            val telemetry = KeyboardTelemetryTracker.shared.snapshot()
            val activePackCodes = settingsRepo.loadActiveLanguagePacks().ifEmpty { listOf("en", "es") }
            val activePackArray = newWritableArray().apply {
                for (code in activePackCodes) {
                    pushString(code)
                }
            }
            val telemetryMap = newWritableMap().apply {
                putDouble("keyLatencyP50Ms", telemetry.keyLatencyP50Ms)
                putDouble("keyLatencyP95Ms", telemetry.keyLatencyP95Ms)
                putDouble("glideDecodeP50Ms", telemetry.glideDecodeP50Ms)
                putDouble("glideDecodeP95Ms", telemetry.glideDecodeP95Ms)
                putInt("autocorrectAcceptedCount", telemetry.autocorrectAcceptedCount)
                putInt("autocorrectRevertedCount", telemetry.autocorrectRevertedCount)
                putDouble("autocorrectAcceptanceRate", telemetry.autocorrectAcceptanceRate)
                putDouble("dictionaryMemoryBytes", telemetry.dictionaryMemoryBytes.toDouble())
                putDouble("ngramMemoryBytes", telemetry.ngramMemoryBytes.toDouble())
                putDouble("neuralModelMemoryBytes", telemetry.neuralModelMemoryBytes.toDouble())
                putDouble("totalMemoryBytes", telemetry.totalMemoryBytes.toDouble())
                putInt("sampleWindowCount", telemetry.sampleWindowCount)
            }

            val dynamicColorSource = themeManager.resolveDeviceDynamicColorSource()
            val supportsDynamicColors = dynamicColorSource != KeyboardThemeManager.DynamicColorSource.FALLBACK
            val supportsInlineAutofill = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R
            val autofillMode = if (supportsInlineAutofill) "inline" else "legacy_popup_with_otp"
            val supportsOtpQuickPaste = !supportsInlineAutofill

            val status = newWritableMap().apply {
                putBoolean("isImeEnabled", isImeEnabled)
                putBoolean("isImeSelected", isImeSelected)
                putBoolean("supportsInlineAutofill", supportsInlineAutofill)
                putString("autofillMode", autofillMode)
                putBoolean("supportsOtpQuickPaste", supportsOtpQuickPaste)
                putBoolean("supportsDynamicColors", supportsDynamicColors)
                putString("dynamicColorSource", dynamicColorSource.prefValue)
                val runtimeSettings = settingsRepo.loadRuntimeSettings(themeManager)
                putBoolean(
                    "supportsStylusHandwriting",
                    Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && runtimeSettings.stylusHandwritingEnabled,
                )
                putBoolean("neuralModelLoaded", coordinator?.isNeuralModelLoaded() == true)
                putArray("activeLanguagePackCodes", activePackArray)
                putInt("personalDictionaryCount", settingsRepo.loadUserDictionary().size)
                putInt("learnedBigramCount", learned.bigrams.size)
                putInt("learnedTrigramCount", learned.trigrams.size)
                putMap("telemetry", telemetryMap)
            }
            promise.resolve(status)
        } catch (e: Exception) {
            promise.reject("ERROR_GET_KEYBOARD_STATUS", e)
        }
    }

    private fun newWritableMap(): WritableMap {
        return runCatching { Arguments.createMap() }.getOrElse { JavaOnlyMap() }
    }

    private fun newWritableArray(): WritableArray {
        return runCatching { Arguments.createArray() }.getOrElse { JavaOnlyArray() }
    }

    private fun mapToWritableMap(source: Map<String, Any>): WritableMap {
        val out = newWritableMap()
        for ((key, value) in source) {
            when (value) {
                is Boolean -> out.putBoolean(key, value)
                is Int -> out.putInt(key, value)
                is Long -> out.putDouble(key, value.toDouble())
                is Float -> out.putDouble(key, value.toDouble())
                is Double -> out.putDouble(key, value)
                is String -> out.putString(key, value)
                is List<*> -> {
                    val arr = newWritableArray()
                    value.forEach { item ->
                        when (item) {
                            is String -> arr.pushString(item)
                            is Boolean -> arr.pushBoolean(item)
                            is Int -> arr.pushInt(item)
                            is Number -> arr.pushDouble(item.toDouble())
                        }
                    }
                    out.putArray(key, arr)
                }
            }
        }
        return out
    }

    private fun readableMapToKotlinMap(source: ReadableMap): Map<String, Any?> {
        val out = LinkedHashMap<String, Any?>()
        val iterator = source.keySetIterator()
        while (iterator.hasNextKey()) {
            val key = iterator.nextKey()
            when (source.getType(key)) {
                ReadableType.Null -> out[key] = null
                ReadableType.Boolean -> out[key] = source.getBoolean(key)
                ReadableType.Number -> out[key] = source.getDouble(key)
                ReadableType.String -> out[key] = source.getString(key)
                ReadableType.Array -> {
                    val arr = source.getArray(key)
                    if (arr != null) {
                        out[key] = buildList(arr.size()) {
                            for (i in 0 until arr.size()) {
                                when (arr.getType(i)) {
                                    ReadableType.String -> arr.getString(i)?.let { add(it) }
                                    ReadableType.Number -> add(arr.getDouble(i))
                                    ReadableType.Boolean -> add(arr.getBoolean(i))
                                    else -> Unit
                                }
                            }
                        }
                    }
                }
                else -> Unit
            }
        }
        return out
    }

    private fun getOptionalString(map: ReadableMap, key: String): String? {
        if (!map.hasKey(key) || map.getType(key) != ReadableType.String) return null
        return map.getString(key)?.trim()?.takeIf { it.isNotEmpty() }
    }

    private fun parsePersonalWords(bundle: ReadableMap): List<String> {
        if (!bundle.hasKey("personalWords") || bundle.getType("personalWords") != ReadableType.Array) {
            return emptyList()
        }
        val array = bundle.getArray("personalWords") ?: return emptyList()
        return buildList(array.size()) {
            for (i in 0 until array.size()) {
                if (array.getType(i) != ReadableType.String) continue
                val word = array.getString(i)?.trim()?.lowercase(Locale.ROOT)
                if (!word.isNullOrEmpty() && word.any { it.isLetter() }) {
                    add(word)
                }
            }
        }
    }

    private fun parseBigramEntries(bundle: ReadableMap): List<BigramEntry> {
        if (!bundle.hasKey("learnedBigrams") || bundle.getType("learnedBigrams") != ReadableType.Array) {
            return emptyList()
        }
        val array = bundle.getArray("learnedBigrams") ?: return emptyList()
        return buildList(array.size()) {
            for (i in 0 until array.size()) {
                if (array.getType(i) != ReadableType.Map) continue
                val item = array.getMap(i) ?: continue
                val prev = getOptionalString(item, "prev")?.lowercase(Locale.ROOT) ?: continue
                val next = getOptionalString(item, "next")?.lowercase(Locale.ROOT) ?: continue
                val count = if (item.hasKey("count") && item.getType("count") == ReadableType.Number) {
                    item.getDouble("count").toInt()
                } else {
                    0
                }
                if (count > 0) {
                    add(BigramEntry(prev = prev, next = next, count = count))
                }
            }
        }
    }

    private fun parseTrigramEntries(bundle: ReadableMap): List<TrigramEntry> {
        if (!bundle.hasKey("learnedTrigrams") || bundle.getType("learnedTrigrams") != ReadableType.Array) {
            return emptyList()
        }
        val array = bundle.getArray("learnedTrigrams") ?: return emptyList()
        return buildList(array.size()) {
            for (i in 0 until array.size()) {
                if (array.getType(i) != ReadableType.Map) continue
                val item = array.getMap(i) ?: continue
                val w1 = getOptionalString(item, "w1")?.lowercase(Locale.ROOT) ?: continue
                val w2 = getOptionalString(item, "w2")?.lowercase(Locale.ROOT) ?: continue
                val w3 = getOptionalString(item, "w3")?.lowercase(Locale.ROOT) ?: continue
                val count = if (item.hasKey("count") && item.getType("count") == ReadableType.Number) {
                    item.getDouble("count").toInt()
                } else {
                    0
                }
                if (count > 0) {
                    add(TrigramEntry(w1 = w1, w2 = w2, w3 = w3, count = count))
                }
            }
        }
    }

    private fun parseEmojiFrequencies(bundle: ReadableMap): Map<String, Int> {
        if (!bundle.hasKey("emojiFrequencies") || bundle.getType("emojiFrequencies") != ReadableType.Array) {
            return emptyMap()
        }
        val array = bundle.getArray("emojiFrequencies") ?: return emptyMap()
        val out = LinkedHashMap<String, Int>(array.size())
        for (i in 0 until array.size()) {
            if (array.getType(i) != ReadableType.Map) continue
            val item = array.getMap(i) ?: continue
            val emoji = getOptionalString(item, "emoji") ?: continue
            val count = if (item.hasKey("count") && item.getType("count") == ReadableType.Number) {
                item.getDouble("count").toInt()
            } else {
                0
            }
            if (count > 0) {
                out[emoji] = count
            }
        }
        return out
    }

    private fun parseClipboardItem(item: ReadableMap?): ClipboardRepository.ClipboardEntry? {
        if (item == null) return null

        val contentRaw = when {
            item.hasKey("content") && item.getType("content") == ReadableType.String -> item.getString("content")
            item.hasKey("text") && item.getType("text") == ReadableType.String -> item.getString("text")
            else -> null
        }

        val content = contentRaw?.trim()?.takeIf { it.isNotEmpty() } ?: return null

        val id = if (item.hasKey("id") && item.getType("id") == ReadableType.String) {
            item.getString("id")?.trim()?.takeIf { it.isNotEmpty() }
        } else {
            null
        }

        return ClipboardRepository.ClipboardEntry(id = id, content = content)
    }

    private fun parseLayout(layout: ReadableArray): List<List<String>> {
        val totalRows = minOf(layout.size(), MAX_LAYOUT_ROWS)
        return buildList(totalRows) {
            for (i in 0 until totalRows) {
                if (layout.getType(i) != ReadableType.Array) continue
                val row = layout.getArray(i) ?: continue
                val keyCount = minOf(row.size(), MAX_LAYOUT_KEYS_PER_ROW)
                val keys = buildList(keyCount) {
                    for (j in 0 until keyCount) {
                        if (row.getType(j) == ReadableType.String) {
                            row.getString(j)?.trim()?.takeIf { it.isNotEmpty() }?.let { add(it) }
                        }
                    }
                }
                if (keys.isNotEmpty()) {
                    add(keys)
                }
            }
        }
    }
}
