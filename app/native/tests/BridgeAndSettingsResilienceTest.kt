package com.package.name.tests

import android.app.Application
import android.app.WallpaperColors
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Color
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.view.View
import android.view.inputmethod.EditorInfo
import androidx.test.core.app.ApplicationProvider
import com.facebook.react.bridge.Callback
import com.facebook.react.bridge.CatalystInstance
import com.facebook.react.bridge.JavaScriptContextHolder
import com.facebook.react.bridge.JavaScriptModule
import com.facebook.react.bridge.NativeModule
import com.facebook.react.bridge.Promise
import com.facebook.react.bridge.ReactApplicationContext
import com.facebook.react.bridge.ReadableArray
import com.facebook.react.bridge.ReadableMap
import com.facebook.react.bridge.ReadableMapKeySetIterator
import com.facebook.react.bridge.ReadableType
import com.facebook.react.bridge.RuntimeExecutor
import com.facebook.react.bridge.UIManager
import com.facebook.react.turbomodule.core.interfaces.CallInvokerHolder
import com.package.name.keyboard.CustomKeyboard
import com.package.name.keyboard.KeyboardModule
import com.package.name.keyboard.contracts.KeyboardCommandRepository
import com.package.name.keyboard.engine.BigramEntry
import com.package.name.keyboard.engine.KeyboardSuggestionCoordinator
import com.package.name.keyboard.engine.LanguageCode
import com.package.name.keyboard.models.KeyboardColorUtils
import com.package.name.keyboard.models.KeyboardLayoutConfig
import com.package.name.keyboard.models.LayoutStyle
import com.package.name.keyboard.state.ClipboardRepository
import com.package.name.keyboard.state.KeyboardRuntimeSettings
import com.package.name.keyboard.state.KeyboardSettingsRepository
import com.package.name.keyboard.state.KeyboardTelemetryTracker
import com.package.name.keyboard.state.OtpQuickPasteDetector
import com.package.name.keyboard.ui.KeyboardSettingsDialogs
import com.package.name.keyboard.ui.KeyboardThemeManager
import java.io.File
import java.lang.reflect.Proxy
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class BridgeAndSettingsResilienceTest {
    private data class CapturedPromiseResult(
        var resolved: Any? = null,
        var rejectedCode: String? = null,
        var rejectedMessage: String? = null,
        var wasResolved: Boolean = false,
        var wasRejected: Boolean = false,
    )

    private fun createPromise(out: AtomicReference<CapturedPromiseResult>): Promise {
        val state = CapturedPromiseResult()
        out.set(state)
        return Proxy.newProxyInstance(
            Promise::class.java.classLoader,
            arrayOf(Promise::class.java),
        ) { _, method, args ->
            when (method.name) {
                "resolve" -> {
                    state.wasResolved = true
                    state.resolved = args?.getOrNull(0)
                }
                "reject" -> {
                    state.wasRejected = true
                    state.rejectedCode = args?.getOrNull(0) as? String
                    state.rejectedMessage = args?.getOrNull(1)?.toString()
                }
            }
            null
        } as Promise
    }

    private fun readableTypeOf(value: Any?): ReadableType {
        return when (value) {
            null -> ReadableType.Null
            is Boolean -> ReadableType.Boolean
            is Number -> ReadableType.Number
            is String -> ReadableType.String
            is ReadableArray -> ReadableType.Array
            is ReadableMap -> ReadableType.Map
            else -> ReadableType.Null
        }
    }

    private fun createReadableArray(items: List<Any?>): ReadableArray {
        return Proxy.newProxyInstance(
            ReadableArray::class.java.classLoader,
            arrayOf(ReadableArray::class.java),
        ) { _, method, args ->
            val index = args?.getOrNull(0) as? Int ?: 0
            when (method.name) {
                "size" -> items.size
                "isNull" -> items.getOrNull(index) == null
                "getType" -> readableTypeOf(items.getOrNull(index))
                "getString" -> items.getOrNull(index) as? String
                "getArray" -> items.getOrNull(index) as? ReadableArray
                "getMap" -> items.getOrNull(index) as? ReadableMap
                "getBoolean" -> items.getOrNull(index) as? Boolean ?: false
                "getDouble" -> (items.getOrNull(index) as? Number)?.toDouble() ?: 0.0
                "getInt" -> (items.getOrNull(index) as? Number)?.toInt() ?: 0
                else -> null
            }
        } as ReadableArray
    }

    private fun createReadableMap(entries: Map<String, Any?>): ReadableMap {
        return Proxy.newProxyInstance(
            ReadableMap::class.java.classLoader,
            arrayOf(ReadableMap::class.java),
        ) { _, method, args ->
            val key = args?.getOrNull(0) as? String
            when (method.name) {
                "hasKey" -> key != null && entries.containsKey(key)
                "isNull" -> key == null || entries[key] == null
                "getType" -> readableTypeOf(entries[key])
                "getString" -> entries[key] as? String
                "getArray" -> entries[key] as? ReadableArray
                "getMap" -> entries[key] as? ReadableMap
                "getBoolean" -> entries[key] as? Boolean ?: false
                "getDouble" -> (entries[key] as? Number)?.toDouble() ?: 0.0
                "getInt" -> (entries[key] as? Number)?.toInt() ?: 0
                "keySetIterator" -> {
                    val iter = entries.keys.iterator()
                    object : ReadableMapKeySetIterator {
                        override fun hasNextKey(): Boolean = iter.hasNext()
                        override fun nextKey(): String = iter.next()
                    }
                }
                else -> null
            }
        } as ReadableMap
    }

    @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
    private fun createTestReactContext(context: Context): ReactApplicationContext {
        return object : ReactApplicationContext(context) {
            override fun <T : JavaScriptModule> getJSModule(jsInterface: Class<T>): T {
                throw UnsupportedOperationException("No JS module in test")
            }

            override fun <T : NativeModule> hasNativeModule(nativeModuleInterface: Class<T>): Boolean = false

            override fun getNativeModules(): Collection<NativeModule> = emptyList()

            override fun <T : NativeModule> getNativeModule(nativeModuleInterface: Class<T>): T? = null

            override fun getNativeModule(moduleName: String): NativeModule? = null

            override fun getCatalystInstance(): CatalystInstance {
                throw UnsupportedOperationException("No CatalystInstance in test")
            }

            override fun hasActiveCatalystInstance(): Boolean = false

            override fun hasActiveReactInstance(): Boolean = false

            override fun hasCatalystInstance(): Boolean = false

            override fun hasReactInstance(): Boolean = false

            override fun getRuntimeExecutor(): RuntimeExecutor? = null

            override fun destroy() {}

            override fun handleException(e: Exception) {
                throw e
            }

            override fun isBridgeless(): Boolean = true

            override fun getJavaScriptContextHolder(): JavaScriptContextHolder? = null

            override fun getJSCallInvokerHolder(): CallInvokerHolder? = null

            override fun getFabricUIManager(): UIManager? = null

            override fun getSourceURL(): String? = null

            override fun registerSegment(segmentId: Int, path: String, callback: Callback) {}
        }
    }

    @Test
    fun keyboardModuleRejectsEmptyOrMalformedLayoutsAndBoundsOversizedPayloads() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val module = KeyboardModule(createTestReactContext(context))

        val emptyPromiseRef = AtomicReference<CapturedPromiseResult>()
        module.setLayout(createReadableArray(emptyList()), createPromise(emptyPromiseRef))
        assertTrue(emptyPromiseRef.get().wasRejected)
        assertEquals("ERROR_SET_LAYOUT", emptyPromiseRef.get().rejectedCode)

        val nestedEmptyRef = AtomicReference<CapturedPromiseResult>()
        val malformedLayout = createReadableArray(
            listOf(
                createReadableArray(emptyList()),
                createReadableArray(listOf(123, null, "   ")),
                "not-an-array",
            ),
        )
        module.setLayout(malformedLayout, createPromise(nestedEmptyRef))
        assertTrue(nestedEmptyRef.get().wasRejected)
        assertEquals("ERROR_SET_LAYOUT", nestedEmptyRef.get().rejectedCode)

        val validRef = AtomicReference<CapturedPromiseResult>()
        val validLayout = createReadableArray(
            listOf(
                createReadableArray(listOf("q", "w", "e")),
                createReadableArray(listOf("a", "s", "d")),
            ),
        )
        module.setLayout(validLayout, createPromise(validRef))
        assertTrue(validRef.get().wasResolved)
        assertEquals(true, validRef.get().resolved)

        val hugeRef = AtomicReference<CapturedPromiseResult>()
        val hugeLayout = createReadableArray(
            List(12) { createReadableArray(List(30) { idx -> "k$idx" }) },
        )
        module.setLayout(hugeLayout, createPromise(hugeRef))
        assertTrue(hugeRef.get().wasResolved)
        assertEquals(true, hugeRef.get().resolved)
    }

    @Test
    fun layoutWeightsAndHexColorsSanitizeInvalidAndNonFiniteInputs() {
        assertNull(KeyboardLayoutConfig.parseLayoutString(null))
        assertNull(KeyboardLayoutConfig.parseLayoutString("   ;\n  ; , "))
        assertEquals(
            listOf(listOf("q", "w"), listOf("a", "s")),
            KeyboardLayoutConfig.parseLayoutString(" ; q, , w ; \n a , s ; "),
        )

        val weights = KeyboardLayoutConfig.parseKeyWeights(
            "space=0; a=-2.5; b=NaN; c=Infinity; d=-Infinity; malformed; =2.0; q=1.75",
        )
        assertEquals(mapOf("q" to 1.75f), weights)
        assertEquals(1.75f, KeyboardLayoutConfig.defaultKeyWeight("q", weights))
        assertEquals(
            3f,
            KeyboardLayoutConfig.defaultKeyWeight("space", mapOf("space" to 0f, "enter" to -1f)),
        )
        assertEquals(
            1.2f,
            KeyboardLayoutConfig.defaultKeyWeight("enter", mapOf("enter" to Float.NaN)),
        )

        assertNull(KeyboardColorUtils.parseHexColorOrNull(""))
        assertNull(KeyboardColorUtils.parseHexColorOrNull("123456"))
        assertNull(KeyboardColorUtils.parseHexColorOrNull("#12"))
        assertNull(KeyboardColorUtils.parseHexColorOrNull("#ZZZZZZ"))
        assertNull(KeyboardColorUtils.parseHexColorOrNull("#+12345"))
        assertNull(KeyboardColorUtils.parseHexColorOrNull("#-12345"))
        assertNotNull(KeyboardColorUtils.parseHexColorOrNull("#112233"))
        assertNotNull(KeyboardColorUtils.parseHexColorOrNull("#80112233"))
    }

    @Test
    fun clipboardModuleAndRepositorySanitizeDuplicatesOversizedListsAndSurviveConcurrentRaces() {
        try {
            val context = ApplicationProvider.getApplicationContext<Context>()
            val module = KeyboardModule(createTestReactContext(context))

            val fuzzEntries = buildList<Any?> {
                add("   ")
                add(null)
                add(42)
                add(createReadableMap(mapOf("id" to "1", "content" to "  alpha  ")))
                add("alpha")
                add(createReadableMap(mapOf("id" to "2", "text" to "beta")))
                for (i in 0 until 200) {
                    add("item-$i")
                }
            }

            val promiseRef = AtomicReference<CapturedPromiseResult>()
            module.setClipboardSuggestions(createReadableArray(fuzzEntries), createPromise(promiseRef))
            assertTrue(promiseRef.get().wasResolved)
            assertEquals(true, promiseRef.get().resolved)

            val stored = ClipboardRepository.clipboardItems.value
            assertEquals(ClipboardRepository.MAX_CLIPBOARD_ITEMS, stored.size)
            assertEquals("alpha", stored.first().content)
            assertEquals(stored.map { it.content }.distinct().size, stored.size)

            val executor = Executors.newFixedThreadPool(4)
            val startLatch = CountDownLatch(1)
            val errors = mutableListOf<Throwable>()

            val futures = List(4) { threadIdx ->
                executor.submit {
                    startLatch.await()
                    try {
                        for (iter in 0 until 150) {
                            when (threadIdx % 3) {
                                0 -> CustomKeyboard.setClipboardSuggestionsFromModule(
                                    listOf(
                                        ClipboardRepository.ClipboardEntry("id-$iter", "entry-$iter"),
                                        ClipboardRepository.ClipboardEntry("id-dup", "entry-$iter"),
                                        ClipboardRepository.ClipboardEntry("id-keep", "stable-entry"),
                                    ),
                                )
                                1 -> ClipboardRepository.removeEntry("id-$iter", "entry-$iter")
                                else -> ClipboardRepository.prependEntry("prepended-${iter % 10}", "p-$iter")
                            }
                        }
                    } catch (t: Throwable) {
                        synchronized(errors) { errors.add(t) }
                    }
                }
            }

            startLatch.countDown()
            futures.forEach { it.get(15, TimeUnit.SECONDS) }
            executor.shutdown()
            assertTrue(executor.awaitTermination(5, TimeUnit.SECONDS))

            assertTrue("Expected zero concurrency errors, got: $errors", errors.isEmpty())
            val finalItems = ClipboardRepository.clipboardItems.value
            assertTrue(finalItems.size <= ClipboardRepository.MAX_CLIPBOARD_ITEMS)
            assertEquals(finalItems.map { it.content }.distinct().size, finalItems.size)
            assertFalse(finalItems.any { it.content.isBlank() })
        } finally {
            ClipboardRepository.setClipboardItems(emptyList())
        }
    }

    @Test
    fun keyboardModuleSetInputModeSettingsClampingAndResetPreserveDictionary() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val repo = KeyboardSettingsRepository(context)
        repo.prefs.edit().clear().commit()
        val module = KeyboardModule(createTestReactContext(context))

        for (validMode in listOf("letters", "symbols", "special", "editing", "media")) {
            val modeRef = AtomicReference<CapturedPromiseResult>()
            module.setInputMode(validMode, createPromise(modeRef))
            assertTrue("Expected $validMode to resolve", modeRef.get().wasResolved)
            assertEquals(true, modeRef.get().resolved)
        }
        val badModeRef = AtomicReference<CapturedPromiseResult>()
        module.setInputMode("hologram", createPromise(badModeRef))
        assertTrue(badModeRef.get().wasRejected)
        assertEquals("ERROR_SET_INPUT_MODE", badModeRef.get().rejectedCode)

        repo.saveUserDictionary(setOf("keepword", "offlinefirst"))

        val badPatchRef = AtomicReference<CapturedPromiseResult>()
        module.updateKeyboardSettings(
            createReadableMap(mapOf("customAccentColor" to "not-a-color")),
            createPromise(badPatchRef),
        )
        assertTrue(badPatchRef.get().wasRejected)
        assertEquals("ERROR_UPDATE_SETTINGS", badPatchRef.get().rejectedCode)

        val patchRef = AtomicReference<CapturedPromiseResult>()
        module.updateKeyboardSettings(
            createReadableMap(
                mapOf(
                    "keyboardHeightFactor" to 9.5,
                    "oneHandedWidthFactor" to 0.25,
                    "maxSuggestions" to 42,
                    "cornerRadiusDp" to 99,
                    "oneHandedMode" to "left",
                    "showNumberRow" to true,
                    "themePreset" to "amoled_dark",
                ),
            ),
            createPromise(patchRef),
        )
        assertTrue(patchRef.get().wasResolved)

        val getRef = AtomicReference<CapturedPromiseResult>()
        module.getKeyboardSettings(createPromise(getRef))
        assertTrue(getRef.get().wasResolved)
        val settingsMap = getRef.get().resolved as ReadableMap
        assertEquals(1.6, settingsMap.getDouble("keyboardHeightFactor"), 0.001)
        assertEquals(0.65, settingsMap.getDouble("oneHandedWidthFactor"), 0.001)
        assertEquals(8, settingsMap.getInt("maxSuggestions"))
        assertEquals(24, settingsMap.getInt("cornerRadiusDp"))
        assertEquals("left", settingsMap.getString("oneHandedMode"))
        assertEquals(true, settingsMap.getBoolean("showNumberRow"))
        assertEquals("amoled_dark", settingsMap.getString("themePreset"))

        val resetRef = AtomicReference<CapturedPromiseResult>()
        module.resetKeyboardSettings(createPromise(resetRef))
        assertTrue(resetRef.get().wasResolved)
        assertEquals(setOf("keepword", "offlinefirst"), repo.loadUserDictionary())

        val afterResetRef = AtomicReference<CapturedPromiseResult>()
        module.getKeyboardSettings(createPromise(afterResetRef))
        val resetMap = afterResetRef.get().resolved as ReadableMap
        assertEquals(false, resetMap.getBoolean("showNumberRow"))
        assertEquals("off", resetMap.getString("oneHandedMode"))
        assertEquals(1.0, resetMap.getDouble("keyboardHeightFactor"), 0.001)
    }

    @Test
    fun keyboardModuleBackupExportImportMergeReplaceStickersAndStatus() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val repo = KeyboardSettingsRepository(context)
        repo.prefs.edit().clear().commit()
        File(context.filesDir, KeyboardSettingsRepository.LEARNED_BACKUP_FILE).delete()
        val module = KeyboardModule(createTestReactContext(context))

        repo.saveUserDictionary(setOf("seedword"))
        module.updateKeyboardSettings(
            createReadableMap(mapOf("showNumberRow" to true, "maxSuggestions" to 4)),
            createPromise(AtomicReference()),
        )

        val bundleMerge = createReadableMap(
            mapOf(
                "schemaVersion" to 1,
                "personalWords" to createReadableArray(listOf("customword", "miapp")),
                "learnedBigrams" to createReadableArray(
                    listOf(createReadableMap(mapOf("prev" to "good", "next" to "morning", "count" to 4))),
                ),
                "learnedTrigrams" to createReadableArray(
                    listOf(
                        createReadableMap(mapOf("w1" to "see", "w2" to "you", "w3" to "soon", "count" to 3)),
                    ),
                ),
                "emojiFrequencies" to createReadableArray(
                    listOf(createReadableMap(mapOf("emoji" to "\uD83D\uDE80", "count" to 7))),
                ),
                "settings" to createReadableMap(
                    mapOf(
                        "oneHandedMode" to "right",
                        "maxSuggestions" to null,
                    ),
                ),
            ),
        )

        val mergeRef = AtomicReference<CapturedPromiseResult>()
        module.importDictionaryAndNgrams(bundleMerge, "merge", createPromise(mergeRef))
        assertTrue(mergeRef.get().wasResolved)
        val mergeRes = mergeRef.get().resolved as ReadableMap
        assertEquals(2, mergeRes.getInt("importedWords"))
        assertEquals(1, mergeRes.getInt("importedBigrams"))
        assertEquals(1, mergeRes.getInt("importedTrigrams"))
        assertEquals(1, mergeRes.getInt("importedEmojis"))
        assertEquals(true, mergeRes.getBoolean("appliedSettings"))

        assertEquals(setOf("seedword", "customword", "miapp"), repo.loadUserDictionary())
        val mergedSettingsRef = AtomicReference<CapturedPromiseResult>()
        module.getKeyboardSettings(createPromise(mergedSettingsRef))
        val mergedSettings = mergedSettingsRef.get().resolved as ReadableMap
        assertEquals(true, mergedSettings.getBoolean("showNumberRow"))
        assertEquals(4, mergedSettings.getInt("maxSuggestions"))
        assertEquals("right", mergedSettings.getString("oneHandedMode"))

        val exportRef = AtomicReference<CapturedPromiseResult>()
        module.exportDictionaryAndNgrams(createPromise(exportRef))
        assertTrue(exportRef.get().wasResolved)
        val exported = exportRef.get().resolved as ReadableMap
        assertEquals(1, exported.getInt("schemaVersion"))
        assertEquals(3, exported.getArray("personalWords")?.size())
        assertEquals(1, exported.getArray("learnedBigrams")?.size())
        assertEquals(1, exported.getArray("learnedTrigrams")?.size())
        assertEquals(1, exported.getArray("emojiFrequencies")?.size())

        val badImportModeRef = AtomicReference<CapturedPromiseResult>()
        module.importDictionaryAndNgrams(bundleMerge, "overwrite_invalid", createPromise(badImportModeRef))
        assertTrue(badImportModeRef.get().wasRejected)
        assertEquals("ERROR_IMPORT_DICTIONARY", badImportModeRef.get().rejectedCode)

        val badVersionRef = AtomicReference<CapturedPromiseResult>()
        module.importDictionaryAndNgrams(createReadableMap(mapOf("schemaVersion" to 99)), "merge", createPromise(badVersionRef))
        assertTrue(badVersionRef.get().wasRejected)
        assertEquals("ERROR_IMPORT_DICTIONARY", badVersionRef.get().rejectedCode)

        val bundleReplace = createReadableMap(
            mapOf(
                "schemaVersion" to 1,
                "personalWords" to createReadableArray(listOf("onlyword")),
                "learnedBigrams" to createReadableArray(emptyList()),
                "learnedTrigrams" to createReadableArray(emptyList()),
                "emojiFrequencies" to createReadableArray(emptyList()),
                "settings" to createReadableMap(mapOf("themePreset" to "minimal_light")),
            ),
        )
        val replaceRef = AtomicReference<CapturedPromiseResult>()
        module.importDictionaryAndNgrams(bundleReplace, "replace", createPromise(replaceRef))
        assertTrue(replaceRef.get().wasResolved)
        assertEquals(setOf("onlyword"), repo.loadUserDictionary())
        assertTrue(repo.loadLearnedBackup().bigrams.isEmpty())
        assertTrue(repo.loadLearnedBackup().trigrams.isEmpty())

        val postReplaceSettingsRef = AtomicReference<CapturedPromiseResult>()
        module.getKeyboardSettings(createPromise(postReplaceSettingsRef))
        val postReplace = postReplaceSettingsRef.get().resolved as ReadableMap
        assertEquals(false, postReplace.getBoolean("showNumberRow"))
        assertEquals("minimal_light", postReplace.getString("themePreset"))

        val statusRef = AtomicReference<CapturedPromiseResult>()
        module.getKeyboardStatus(createPromise(statusRef))
        assertTrue(statusRef.get().wasResolved)
        val statusMap = statusRef.get().resolved as ReadableMap
        assertEquals(1, statusMap.getInt("personalDictionaryCount"))
        assertEquals(0, statusMap.getInt("learnedBigramCount"))
        assertEquals(0, statusMap.getInt("learnedTrigramCount"))
        assertTrue(statusMap.getBoolean("supportsInlineAutofill"))
        assertTrue(statusMap.getBoolean("supportsDynamicColors"))
        assertTrue(statusMap.hasKey("supportsStylusHandwriting"))
        assertTrue(statusMap.hasKey("neuralModelLoaded"))
        assertTrue(statusMap.hasKey("activeLanguagePackCodes"))
        assertTrue(statusMap.hasKey("telemetry"))
    }

    @Test
    fun keyboardStatusExposesTelemetrySnapshotAndPackAndErgonomicBridgeMethodsClampCleanly() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        KeyboardTelemetryTracker.shared.resetForTesting()
        KeyboardTelemetryTracker.shared.recordKeyLatencyMs(1.25, isPrivateSession = false)
        KeyboardTelemetryTracker.shared.recordGlideDecodeLatencyMs(4.5, isPrivateSession = false)
        KeyboardTelemetryTracker.shared.recordAutocorrectAccepted(isPrivateSession = false)
        KeyboardTelemetryTracker.shared.updateMemoryFootprint(4096L, 2048L, 1024L)

        val module = KeyboardModule(createTestReactContext(context))

        val patchRef = AtomicReference<CapturedPromiseResult>()
        val patch = createReadableMap(
            mapOf(
                "floatingModeEnabled" to true,
                "floatingX" to 1.8,
                "floatingY" to -0.4,
                "floatingOpacity" to 0.1,
                "splitMode" to "always",
                "splitGapDp" to 999,
                "stylusHandwritingEnabled" to false,
            ),
        )
        module.updateKeyboardSettings(patch, createPromise(patchRef))
        assertEquals(true, patchRef.get().resolved)

        val settingsRef = AtomicReference<CapturedPromiseResult>()
        module.getKeyboardSettings(createPromise(settingsRef))
        val settingsMap = settingsRef.get().resolved as ReadableMap
        assertTrue(settingsMap.getBoolean("floatingModeEnabled"))
        assertEquals(1.0, settingsMap.getDouble("floatingX"), 0.001)
        assertEquals(0.0, settingsMap.getDouble("floatingY"), 0.001)
        assertEquals(0.40, settingsMap.getDouble("floatingOpacity"), 0.01)
        assertEquals("always", settingsMap.getString("splitMode"))
        assertEquals(160, settingsMap.getInt("splitGapDp"))
        assertFalse(settingsMap.getBoolean("stylusHandwritingEnabled"))

        val listPacksRef = AtomicReference<CapturedPromiseResult>()
        module.listInstalledLanguagePacks(createPromise(listPacksRef))
        val packsArray = listPacksRef.get().resolved as ReadableArray
        assertTrue(packsArray.size() >= 2)

        val removeBuiltInRef = AtomicReference<CapturedPromiseResult>()
        module.removeLanguagePack("en", createPromise(removeBuiltInRef))
        assertEquals(false, removeBuiltInRef.get().resolved)

        val statusRef = AtomicReference<CapturedPromiseResult>()
        module.getKeyboardStatus(createPromise(statusRef))
        val statusMap = statusRef.get().resolved as ReadableMap
        val telemetryMap = statusMap.getMap("telemetry")
        assertNotNull(telemetryMap)
        assertEquals(1.25, telemetryMap!!.getDouble("keyLatencyP50Ms"), 0.01)
        assertEquals(4.5, telemetryMap.getDouble("glideDecodeP50Ms"), 0.01)
        assertEquals(1, telemetryMap.getInt("autocorrectAcceptedCount"))
        assertEquals(7168.0, telemetryMap.getDouble("totalMemoryBytes"), 0.1)
        assertEquals(2, telemetryMap.getInt("sampleWindowCount"))

        KeyboardTelemetryTracker.shared.resetForTesting()
    }

    @Test
    fun activeCoordinatorStatusAndExportFlushInMemoryLearnedStateConsistently() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val repo = KeyboardSettingsRepository(context)
        repo.prefs.edit().clear().commit()
        val backupFile = File(context.filesDir, KeyboardSettingsRepository.LEARNED_BACKUP_FILE)
        backupFile.delete()

        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        val themeManager = KeyboardThemeManager(context)
        val ic = FakeInputConnection("")
        val coordinator = KeyboardSuggestionCoordinator(
            assets = context.assets,
            uiHandler = Handler(Looper.getMainLooper()),
            serviceScope = scope,
            settingsRepo = repo,
            themeManager = themeManager,
            getSettings = { KeyboardRuntimeSettings() },
            getInputConnection = { ic },
            isPrivateMode = { false },
            areSuggestionsEnabled = { true },
            shouldAutoCapitalizeNextChar = { false },
            onRenderSuggestions = { _, _, _ -> },
            onUpdateLanguageBadge = {},
            onSuggestionsUpdated = {},
        )
        coordinator.registerAsActiveCoordinator()
        val module = KeyboardModule(createTestReactContext(context))

        try {
            val snap = coordinator.buildSnapshotForTesting(
                sequenceOf("coffee 100", "morning 100", "please 100", "today 100"),
            )
            coordinator.applySnapshotForTesting(LanguageCode.EN, snap)
            coordinator.learnFromCommittedText("coffee morning please today 🚀")

            val statusRef = AtomicReference<CapturedPromiseResult>()
            module.getKeyboardStatus(createPromise(statusRef))
            assertTrue(statusRef.get().wasResolved)
            val statusMap = statusRef.get().resolved as ReadableMap
            assertEquals(3, statusMap.getInt("learnedBigramCount"))
            assertEquals(2, statusMap.getInt("learnedTrigramCount"))

            val exportRef = AtomicReference<CapturedPromiseResult>()
            module.exportDictionaryAndNgrams(createPromise(exportRef))
            assertTrue(exportRef.get().wasResolved)
            val exported = exportRef.get().resolved as ReadableMap
            assertEquals(3, exported.getArray("learnedBigrams")?.size())
            assertEquals(2, exported.getArray("learnedTrigrams")?.size())
            assertEquals(1, exported.getArray("emojiFrequencies")?.size())

            val executor = Executors.newFixedThreadPool(3)
            val latch = CountDownLatch(1)
            val errors = mutableListOf<Throwable>()
            val futures = (0 until 3).map { worker ->
                executor.submit {
                    latch.await()
                    try {
                        for (i in 0 until 25) {
                            when (worker) {
                                0 -> repo.saveLearnedBackup(
                                    KeyboardSettingsRepository.LearnedBackupSnapshot(
                                        bigrams = listOf(BigramEntry("hello", "world$i", i + 1)),
                                    ),
                                )
                                1 -> repo.loadLearnedBackup()
                                else -> {
                                    val pRef = AtomicReference<CapturedPromiseResult>()
                                    module.exportDictionaryAndNgrams(createPromise(pRef))
                                    assertTrue(pRef.get().wasResolved)
                                }
                            }
                        }
                    } catch (t: Throwable) {
                        synchronized(errors) { errors.add(t) }
                    }
                }
            }
            latch.countDown()
            futures.forEach { it.get(15, TimeUnit.SECONDS) }
            executor.shutdown()
            assertTrue("Expected zero concurrency errors, got: $errors", errors.isEmpty())
        } finally {
            coordinator.unregisterAsActiveCoordinator()
            coordinator.destroy()
            scope.cancel()
            backupFile.delete()
        }
    }

    @Test
    fun keyboardStatusReportsSystemDynamicColorSourceOnApi34() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val module = KeyboardModule(createTestReactContext(context))
        val statusRef = AtomicReference<CapturedPromiseResult>()
        module.getKeyboardStatus(createPromise(statusRef))
        assertTrue(statusRef.get().wasResolved)
        val statusMap = statusRef.get().resolved as ReadableMap
        assertTrue(statusMap.getBoolean("supportsDynamicColors"))
        assertEquals("system", statusMap.getString("dynamicColorSource"))
        assertTrue(statusMap.getBoolean("supportsInlineAutofill"))
        assertEquals("inline", statusMap.getString("autofillMode"))
        assertFalse(statusMap.getBoolean("supportsOtpQuickPaste"))
    }

    @Test
    @Config(sdk = [29])
    fun keyboardStatusReportsWallpaperAndFallbackDynamicColorSourceOnApi29() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val module = KeyboardModule(createTestReactContext(context))
        var wallpaper: WallpaperColors? = WallpaperColors(
            Color.valueOf(0xFF00695C.toInt()),
            Color.valueOf(0xFF00897B.toInt()),
            Color.valueOf(0xFFFFB74D.toInt()),
        )
        KeyboardThemeManager.wallpaperColorsProviderForTesting = { wallpaper }
        try {
            val wallpaperRef = AtomicReference<CapturedPromiseResult>()
            module.getKeyboardStatus(createPromise(wallpaperRef))
            val wpMap = wallpaperRef.get().resolved as ReadableMap
            assertTrue(wpMap.getBoolean("supportsDynamicColors"))
            assertEquals("wallpaper", wpMap.getString("dynamicColorSource"))
            assertFalse(wpMap.getBoolean("supportsInlineAutofill"))
            assertEquals("legacy_popup_with_otp", wpMap.getString("autofillMode"))
            assertTrue(wpMap.getBoolean("supportsOtpQuickPaste"))

            wallpaper = null
            val fallbackRef = AtomicReference<CapturedPromiseResult>()
            module.getKeyboardStatus(createPromise(fallbackRef))
            val fbMap = fallbackRef.get().resolved as ReadableMap
            assertFalse(fbMap.getBoolean("supportsDynamicColors"))
            assertEquals("fallback", fbMap.getString("dynamicColorSource"))
            assertFalse(fbMap.getBoolean("supportsInlineAutofill"))
            assertEquals("legacy_popup_with_otp", fbMap.getString("autofillMode"))
            assertTrue(fbMap.getBoolean("supportsOtpQuickPaste"))
        } finally {
            KeyboardThemeManager.wallpaperColorsProviderForTesting = null
        }
    }

    @Test
    @Config(sdk = [30])
    fun keyboardStatusReportsWallpaperAndInlineAutofillOnApi30() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val module = KeyboardModule(createTestReactContext(context))
        val wallpaper = WallpaperColors(
            Color.valueOf(0xFF1565C0.toInt()),
            Color.valueOf(0xFF1976D2.toInt()),
            Color.valueOf(0xFFFFB74D.toInt()),
        )
        KeyboardThemeManager.wallpaperColorsProviderForTesting = { wallpaper }
        try {
            val statusRef = AtomicReference<CapturedPromiseResult>()
            module.getKeyboardStatus(createPromise(statusRef))
            assertTrue(statusRef.get().wasResolved)
            val statusMap = statusRef.get().resolved as ReadableMap
            assertTrue(statusMap.getBoolean("supportsDynamicColors"))
            assertEquals("wallpaper", statusMap.getString("dynamicColorSource"))
            assertTrue(statusMap.getBoolean("supportsInlineAutofill"))
            assertEquals("inline", statusMap.getString("autofillMode"))
            assertFalse(statusMap.getBoolean("supportsOtpQuickPaste"))
        } finally {
            KeyboardThemeManager.wallpaperColorsProviderForTesting = null
        }
    }

    @Test
    fun otpQuickPasteDetectorExtractsValidCodesAndRejectsNonOtpsAndExpiredItems() {
        val copiedAt = 10_000L
        assertEquals(
            "482910",
            OtpQuickPasteDetector.extractOtp("482910", copiedAt, copiedAt + 5_000L, null)?.code,
        )
        assertEquals(
            "G4K9P2",
            OtpQuickPasteDetector.extractOtp("  G4K9P2  ", copiedAt, copiedAt + 1_000L, null)?.code,
        )
        assertEquals(
            "123456",
            OtpQuickPasteDetector.extractOtp("123-456", copiedAt, copiedAt + 1_000L, null)?.code,
        )
        assertEquals(
            "918273",
            OtpQuickPasteDetector.extractOtp("Your verification code is 918273", copiedAt, copiedAt + 1_000L, null)?.code,
        )
        assertEquals(
            "7420",
            OtpQuickPasteDetector.extractOtp("Tu código de verificación: 7420", copiedAt, copiedAt + 1_000L, null)?.code,
        )

        assertNull(OtpQuickPasteDetector.extractOtp("verification", copiedAt, copiedAt + 1_000L, null))
        assertNull(OtpQuickPasteDetector.extractOtp("https://example.com/123456", copiedAt, copiedAt + 1_000L, null))
        assertNull(OtpQuickPasteDetector.extractOtp("user@1234.com", copiedAt, copiedAt + 1_000L, null))
        assertNull(OtpQuickPasteDetector.extractOtp("Meeting tomorrow at 1030 in room 204", copiedAt, copiedAt + 1_000L, null))
        assertNull(OtpQuickPasteDetector.extractOtp("1234567890123", copiedAt, copiedAt + 1_000L, null))
        assertNull(OtpQuickPasteDetector.extractOtp("123", copiedAt, copiedAt + 1_000L, null))

        assertNull(OtpQuickPasteDetector.extractOtp("482910", copiedAt, copiedAt + 1_000L, "482910"))
        assertNull(
            OtpQuickPasteDetector.extractOtp(
                "482910",
                copiedAt,
                copiedAt + OtpQuickPasteDetector.OTP_EXPIRY_MS,
                null,
            ),
        )
    }

    @Test
    @Config(sdk = [29])
    fun legacyOsOtpChipSurfacesCommitsPreservesClipboardAndAutoExpires() {
        val controller = Robolectric.buildService(CustomKeyboard::class.java).create()
        val keyboard = controller.get()
        try {
            val clipboard = keyboard.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            clipboard.setPrimaryClip(ClipData.newPlainText("otp", "482910"))

            keyboard.onCreateInputView()
            val ic = FakeInputConnection("")
            keyboard.inputConnectionOverrideForTesting = ic
            keyboard.onStartInputView(EditorInfo().apply { inputType = InputType.TYPE_CLASS_NUMBER }, restarting = false)
            ShadowLooper.idleMainLooper()

            val autofill = keyboard.getAutofillControllerForTesting()
            val layout = keyboard.getLayoutManagerForTesting()
            assertTrue(autofill.currentState.isVisible)
            assertEquals("482910", autofill.currentState.activeOtpCode)
            assertEquals(View.VISIBLE, layout.autofillChipsScroll?.visibility)

            autofill.currentState.chips.first().performClick()
            ShadowLooper.idleMainLooper()
            assertEquals("482910", ic.currentText())
            assertFalse(autofill.currentState.isVisible)
            assertNull(autofill.currentState.activeOtpCode)
            assertEquals("482910", clipboard.primaryClip?.getItemAt(0)?.text?.toString())

            keyboard.onStartInputView(EditorInfo().apply { inputType = InputType.TYPE_CLASS_TEXT }, restarting = false)
            ShadowLooper.idleMainLooper()
            assertFalse(autofill.currentState.isVisible)

            clipboard.setPrimaryClip(ClipData.newPlainText("otp2", "773311"))
            ShadowLooper.idleMainLooper()
            assertTrue(autofill.currentState.isVisible)
            assertEquals("773311", autofill.currentState.activeOtpCode)

            ShadowLooper.idleMainLooper(OtpQuickPasteDetector.OTP_EXPIRY_MS + 1_000L, TimeUnit.MILLISECONDS)
            assertFalse(autofill.currentState.isVisible)
            assertNull(autofill.currentState.activeOtpCode)
        } finally {
            keyboard.onDestroy()
        }
    }

    @Test
    fun settingsValidationRejectsNaNAndBoundedStringsCompanionDeepLinkAndStylusStatusGating() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val repo = KeyboardSettingsRepository(context)
        val theme = KeyboardThemeManager(context).apply { loadPreferences() }
        repo.resetSettingsPreservingDictionary()

        val invalidPatches = listOf(
            mapOf("keyboardHeightFactor" to Float.NaN.toDouble()),
            mapOf("floatingOpacity" to Double.POSITIVE_INFINITY),
            mapOf("animationInterpolator" to "invalid_interpolator_value"),
            mapOf("vibrationPattern" to "abc,not_numbers"),
            mapOf("lettersLayoutCustom" to "x".repeat(9000)),
        )
        for (invalidPatch in invalidPatches) {
            val result = runCatching {
                repo.applySettingsPatch(invalidPatch, themeManager = theme, replaceMode = false)
            }
            assertTrue("Expected invalid patch $invalidPatch to fail validation", result.isFailure)
        }
        theme.loadPreferences()
        val runtime = repo.loadRuntimeSettings(theme)
        assertTrue(runtime.keyboardHeightFactor.isFinite())
        assertEquals(1.0f, runtime.keyboardHeightFactor, 0.001f)
        assertTrue(runtime.floatingOpacity.isFinite())
        assertEquals("accelerateDecelerate", theme.animationInterpolator)
        assertNull(runtime.vibrationPattern)

        val module = KeyboardModule(createTestReactContext(context))
        val patchRef = AtomicReference<CapturedPromiseResult>()
        module.updateKeyboardSettings(
            createReadableMap(
                mapOf(
                    "stylusHandwritingEnabled" to false,
                    "activeLanguagePacks" to listOf("en", "es"),
                ),
            ),
            createPromise(patchRef),
        )
        assertTrue(patchRef.get().wasResolved)

        val statusRef = AtomicReference<CapturedPromiseResult>()
        module.getKeyboardStatus(createPromise(statusRef))
        val status = statusRef.get().resolved as ReadableMap
        assertFalse(status.getBoolean("supportsStylusHandwriting"))

        val deepLink = KeyboardSettingsDialogs.buildCompanionSettingsDeepLinkIntent(context)
        assertEquals("utilities://keyboard-settings", deepLink.dataString)
        assertEquals(context.packageName, deepLink.`package`)
    }

    @Test
    fun hiddenImeReconcilesMissedCommandsAndSettingsPatchRejectsWrongTypesAndClampsDialogs() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val repo = KeyboardSettingsRepository(context)
        val theme = KeyboardThemeManager(context).apply { loadPreferences() }
        repo.resetSettingsPreservingDictionary()

        val wrongTyped = listOf(
            mapOf("keyboardHeightFactor" to "tall"),
            mapOf("showNumberRow" to "yes"),
            mapOf("maxSuggestions" to true),
            mapOf("autocompleteMode" to 123),
            mapOf("activeLanguagePacks" to "en"),
            mapOf("activeLanguagePacks" to listOf(42)),
            mapOf("languagePackManifestUrl" to "https://" + "a".repeat(600)),
        )
        for (bad in wrongTyped) {
            val res = runCatching { repo.applySettingsPatch(bad, themeManager = theme, replaceMode = false) }
            assertTrue("Wrong-typed patch $bad must throw", res.isFailure)
        }
        repo.applySettingsPatch(
            mapOf("customThemeEnabled" to true, "maxSuggestions" to null),
            themeManager = theme,
            replaceMode = false,
        )
        theme.loadPreferences()
        assertEquals(KeyboardThemeManager.ThemePreset.CUSTOM, theme.resolveThemePreset())

        val controller = Robolectric.buildService(CustomKeyboard::class.java).create()
        val keyboard = controller.get()
        val module = KeyboardModule(createTestReactContext(context))
        try {
            keyboard.onCreateInputView()
            keyboard.onStartInputView(EditorInfo().apply { inputType = InputType.TYPE_CLASS_TEXT }, restarting = false)
            ShadowLooper.idleMainLooper()

            keyboard.onWindowHidden()

            val updateRef = AtomicReference<CapturedPromiseResult>()
            module.updateKeyboardSettings(
                createReadableMap(mapOf("layoutStyle" to "azerty", "showNumberRow" to true)),
                createPromise(updateRef),
            )
            assertTrue(updateRef.get().wasResolved)

            val importBundle = createReadableMap(
                mapOf(
                    "schemaVersion" to 1,
                    "personalWords" to createReadableArray(listOf("reconciledword")),
                    "learnedBigrams" to createReadableArray(emptyList()),
                    "learnedTrigrams" to createReadableArray(emptyList()),
                    "emojiFrequencies" to createReadableArray(emptyList()),
                ),
            )
            val importRef = AtomicReference<CapturedPromiseResult>()
            module.importDictionaryAndNgrams(importBundle, "merge", createPromise(importRef))
            assertTrue(importRef.get().wasResolved)

            keyboard.onStartInputView(EditorInfo().apply { inputType = InputType.TYPE_CLASS_TEXT }, restarting = false)
            ShadowLooper.idleMainLooper()

            assertTrue(keyboard.getSuggestionCoordinatorForTesting().dictionaryContainsForTesting("reconciledword"))
            assertEquals(
                LayoutStyle.AZERTY,
                keyboard.getLayoutManagerForTesting().keyboardSurfaceView?.let {
                    repo.getOrInitSavedLayoutStyle()
                },
            )
            val grid = keyboard.getLayoutManagerForTesting().currentHitboxGrid()!!
            assertNotNull("Expected AZERTY layout with 'a' key", grid.findKey("a"))
            assertNotNull("Expected AZERTY layout number row after reconciliation", grid.findKey("1"))

            keyboard.windowTokenOverrideForTesting = android.os.Binder()
            val dialogs = keyboard.getSettingsDialogsForTesting()
            val openMethod = KeyboardSettingsDialogs::class.java.getDeclaredMethod("openTypingSpeedDialog")
            openMethod.isAccessible = true
            openMethod.invoke(dialogs)
            ShadowLooper.idleMainLooper()
            val dialog = org.robolectric.shadows.ShadowAlertDialog.getLatestAlertDialog()
            assertNotNull(dialog)
            val minSeek = dialog.findViewById<View>(android.R.id.content) ?: dialog.window?.decorView
            val seekBars = mutableListOf<android.widget.SeekBar>()
            fun collectSeekBars(v: View?) {
                if (v is android.widget.SeekBar) seekBars.add(v)
                else if (v is android.view.ViewGroup) {
                    for (i in 0 until v.childCount) collectSeekBars(v.getChildAt(i))
                }
            }
            collectSeekBars(minSeek)
            assertEquals(3, seekBars.size)
            assertEquals(
                KeyboardSettingsRepository.MAX_BACKSPACE_INITIAL_INTERVAL_MS.toInt() - KeyboardSettingsRepository.MIN_BACKSPACE_INITIAL_INTERVAL_MS.toInt(),
                seekBars[0].max,
            )
            assertEquals(
                KeyboardSettingsRepository.MAX_BACKSPACE_MIN_INTERVAL_MS.toInt() - KeyboardSettingsRepository.MIN_BACKSPACE_MIN_INTERVAL_MS.toInt(),
                seekBars[2].max,
            )
            dialog.dismiss()
        } finally {
            repo.resetSettingsPreservingDictionary()
            keyboard.onDestroy()
        }
    }
}

