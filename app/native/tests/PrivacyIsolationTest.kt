package com.package.name.tests

import android.app.Application
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.text.InputType
import android.view.inputmethod.EditorInfo
import android.widget.Button
import com.package.name.keyboard.CustomKeyboard
import com.package.name.keyboard.engine.InputProcessor
import com.package.name.keyboard.state.ClipboardRepository
import com.package.name.keyboard.state.KeyboardSettingsRepository
import com.package.name.keyboard.state.KeyboardTelemetryTracker
import com.package.name.keyboard.ui.KeyboardThemeManager
import java.io.File
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class PrivacyIsolationTest {
    private data class PrivacyAuditSnapshot(
        val personalDictionaryWords: Set<String>,
        val persistedDictionaryPref: Set<String>,
        val bigramSamplePredictions: List<String>,
        val phraseSamplePredictions: List<String>,
        val emojiPredictions: List<String>,
    )

    private fun captureAuditSnapshot(keyboard: CustomKeyboard): PrivacyAuditSnapshot {
        val coordinator = keyboard.getSuggestionCoordinatorForTesting()
        val prefs = keyboard.getSharedPreferences(KeyboardThemeManager.PREFS_NAME, Context.MODE_PRIVATE)
        val savedWords = prefs.getStringSet(KeyboardSettingsRepository.PREF_KEY_USER_DICTIONARY, emptySet())
            ?.toSet()
            ?: emptySet()

        return PrivacyAuditSnapshot(
            personalDictionaryWords = coordinator.getUserDictionaryWords().toSet(),
            persistedDictionaryPref = savedWords,
            bigramSamplePredictions = coordinator.snapshotBigramPredictions("secretalpha", 5),
            phraseSamplePredictions = coordinator.snapshotPhrasePredictions("secretalpha", "secretbeta", 5),
            emojiPredictions = coordinator.snapshotEmojiPredictions("rocket", 5),
        )
    }

    @Test
    fun passwordAndNoSuggestionsModesBlockAllLearningWhileKeepingClipboardPasteFunctional() {
        val restrictedProfiles = listOf(
            "standard_password" to (InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD),
            "visible_password" to (InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD),
            "web_password" to (InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD),
            "numeric_password" to (InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD),
            "no_suggestions" to (InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS),
        )

        val controller = Robolectric.buildService(CustomKeyboard::class.java).create()
        val keyboard = controller.get()
        try {
            ClipboardRepository.setClipboardItems(
                listOf(ClipboardRepository.ClipboardEntry(id = "clip-secret", content = "PastedSecretToken")),
            )
            keyboard.onCreateInputView()
            ShadowLooper.idleMainLooper()

            val coordinator = keyboard.getSuggestionCoordinatorForTesting()
            coordinator.clearUserDictionary(clearLearnedHistory = true)

            val ic = FakeInputConnection()
            keyboard.inputConnectionOverrideForTesting = ic

            for ((profileName, inputTypeFlags) in restrictedProfiles) {
                ic.setTextAndSelection("")
                ClipboardRepository.setClipboardItems(
                    listOf(ClipboardRepository.ClipboardEntry(id = "clip-$profileName", content = "ClipPaste$profileName")),
                )

                val info = EditorInfo().apply {
                    inputType = inputTypeFlags
                }
                keyboard.onStartInputView(info, restarting = false)
                ShadowLooper.idleMainLooper()

                assertFalse(
                    "Suggestions must be disabled in $profileName",
                    keyboard.areSuggestionsEnabledForTesting(),
                )

                val beforeSnapshot = captureAuditSnapshot(keyboard)
                val adaptStore = coordinator.getGlideAdaptationStoreForTesting()
                adaptStore.clear()
                val retroCorrector = coordinator.getRetroactiveCorrectorForTesting()
                retroCorrector.clear()

                repeat(4) {
                    keyboard.commitText("ultrasecret$profileName ")
                    coordinator.recordCommittedWord("ultrasecret$profileName")
                }
                keyboard.commitText("esta bien ")
                coordinator.recordCommittedWord("esta")
                coordinator.recordCommittedWord("bien")
                assertEquals(null, retroCorrector.getLastCandidateForTesting())
                assertEquals("esta bien ", ic.currentText().takeLast("esta bien ".length))

                adaptStore.recordAlternativeSelection('h', 'o', 3, "secretglide$profileName")
                assertEquals(0, adaptStore.entryCount())
                assertEquals(0.0, adaptStore.getAdaptationBoost('h', 'o', 3, "secretglide$profileName"), 0.0)

                keyboard.commitText("secretalpha secretbeta secretgamma ")
                coordinator.learnFromCommittedText("secretalpha secretbeta secretgamma")
                keyboard.commitText("\uD83D\uDE80\uD83D\uDD10")
                coordinator.recordEmojiUsage("\uD83D\uDE80\uD83D\uDD10")
                keyboard.getInputProcessorForTesting().performEditingAction(
                    InputProcessor.EditingAction.DPAD_LEFT,
                )

                val chip = Button(keyboard).apply { text = "VaultPasswordChip" }
                keyboard.getAutofillControllerForTesting().applyChipsForTesting(listOf(chip))
                assertTrue(keyboard.getAutofillControllerForTesting().currentState.isVisible)

                val voice = keyboard.getVoiceControllerForTesting()
                voice.simulateStartForTesting()
                voice.simulateResultsForTesting("secretvoice$profileName")
                ShadowLooper.idleMainLooper()

                keyboard.getRichMediaDrawerForTesting()?.triggerEmojiSelection("\uD83E\uDD8A")

                val grid = keyboard.getLayoutManagerForTesting().currentHitboxGrid()
                val hKey = grid?.findKey("h")
                val eKey = grid?.findKey("e")
                if (hKey != null && eKey != null) {
                    val decoded = coordinator.decodeGlideTrajectory(
                        listOf(
                            com.package.name.keyboard.models.TrajectoryPoint(hKey.centerX, hKey.centerY, 0L),
                            com.package.name.keyboard.models.TrajectoryPoint(eKey.centerX, eKey.centerY, 30L),
                        ),
                        grid,
                        com.package.name.keyboard.models.LayoutStyle.QWERTY,
                    )
                    assertTrue(decoded.candidates.isEmpty())
                }

                val clipboardButton = keyboard.getLayoutManagerForTesting().clipboardContainer?.getChildAt(0)
                val pasteBefore = ic.currentText()
                val clicked = clipboardButton?.performClick() == true
                ShadowLooper.idleMainLooper()
                val pasteAfter = ic.currentText()

                val clipboardPasteSucceeded =
                    clicked &&
                        pasteAfter.length > pasteBefore.length &&
                        pasteAfter.contains("ClipPaste$profileName")

                assertTrue(
                    "Clipboard paste must remain functional in $profileName",
                    clipboardPasteSucceeded,
                )

                val afterSnapshot = captureAuditSnapshot(keyboard)
                assertEquals(
                    "Zero personal dictionary leakage in $profileName",
                    beforeSnapshot.personalDictionaryWords,
                    afterSnapshot.personalDictionaryWords,
                )
                assertEquals(
                    "Zero SharedPreferences leakage in $profileName",
                    beforeSnapshot.persistedDictionaryPref,
                    afterSnapshot.persistedDictionaryPref,
                )
                assertEquals(
                    "Zero bigram leakage in $profileName",
                    beforeSnapshot.bigramSamplePredictions,
                    afterSnapshot.bigramSamplePredictions,
                )
                assertEquals(
                    "Zero phrase/trigram leakage in $profileName",
                    beforeSnapshot.phraseSamplePredictions,
                    afterSnapshot.phraseSamplePredictions,
                )
                assertEquals(
                    "Zero emoji frequency leakage in $profileName",
                    beforeSnapshot.emojiPredictions,
                    afterSnapshot.emojiPredictions,
                )
                assertEquals(0, coordinator.pendingWordCountsSizeForTesting())
            }
        } finally {
            ClipboardRepository.setClipboardItems(emptyList())
            keyboard.onDestroy()
        }
    }

    @Test
    fun normalTextModeLearnsRepeatedWordsAndNgramsAsPositiveControl() {
        val controller = Robolectric.buildService(CustomKeyboard::class.java).create()
        val keyboard = controller.get()
        try {
            keyboard.onCreateInputView()
            ShadowLooper.idleMainLooper()

            val coordinator = keyboard.getSuggestionCoordinatorForTesting()
            coordinator.clearUserDictionary(clearLearnedHistory = true)

            val ic = FakeInputConnection()
            keyboard.inputConnectionOverrideForTesting = ic
            keyboard.onStartInputView(EditorInfo().apply { inputType = InputType.TYPE_CLASS_TEXT }, restarting = false)
            ShadowLooper.idleMainLooper()

            assertTrue(keyboard.areSuggestionsEnabledForTesting())
            assertFalse(keyboard.isPrivateModeActiveForTesting())

            repeat(3) {
                keyboard.commitText("customlearnedtoken ")
            }
            keyboard.commitText("alphaomega nextwordtoken ")

            assertTrue(coordinator.isWordInUserDictionary("customlearnedtoken"))
        } finally {
            keyboard.getSuggestionCoordinatorForTesting().clearUserDictionary(clearLearnedHistory = true)
            keyboard.onDestroy()
        }
    }

    @Test
    fun privateAndNoSuggestionsTypingNeverTriggersBackgroundLearningPersistence() {
        val controller = Robolectric.buildService(CustomKeyboard::class.java).create()
        val keyboard = controller.get()
        val backupFile = File(keyboard.filesDir, KeyboardSettingsRepository.LEARNED_BACKUP_FILE)
        val tmpFile = File(keyboard.filesDir, "${KeyboardSettingsRepository.LEARNED_BACKUP_FILE}.tmp")
        backupFile.delete()
        tmpFile.delete()

        try {
            keyboard.onCreateInputView()
            ShadowLooper.idleMainLooper()

            val coordinator = keyboard.getSuggestionCoordinatorForTesting()
            val snap = coordinator.buildSnapshotForTesting(
                sequenceOf("alpha 100", "beta 100", "gamma 100", "delta 100", "epsilon 100", "zeta 100"),
            )
            coordinator.applySnapshotForTesting(com.package.name.keyboard.engine.LanguageCode.EN, snap)

            val ic = FakeInputConnection()
            keyboard.inputConnectionOverrideForTesting = ic

            val restrictedTypes = listOf(
                InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD,
                InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS,
            )

            for (flags in restrictedTypes) {
                keyboard.onStartInputView(EditorInfo().apply { inputType = flags }, restarting = false)
                ShadowLooper.idleMainLooper()

                coordinator.learnFromCommittedText("alpha beta gamma delta epsilon zeta 🚀 🎉")
                coordinator.recordEmojiUsage("🔥 💯")
                coordinator.recordCommittedWord("alpha")
                coordinator.recordCommittedWord("beta")

                assertFalse(coordinator.isLearnedDirtyForTesting())
                assertEquals(0, coordinator.dirtyLearnedEventCountForTesting())

                ShadowLooper.idleMainLooper(2_500L, TimeUnit.MILLISECONDS)
                keyboard.onFinishInputView(finishingInput = true)
                ShadowLooper.idleMainLooper()

                assertFalse("Private typing must never write learned backup", backupFile.exists())
                assertFalse("Private typing must never stage temp backup", tmpFile.exists())
            }
        } finally {
            keyboard.onDestroy()
            backupFile.delete()
            tmpFile.delete()
        }
    }

    @Test
    @Config(sdk = [29])
    fun otpChipInsertionInSensitiveFieldsLeavesZeroTraceInLearnedHistoryOrTelemetry() {
        KeyboardTelemetryTracker.shared.resetForTesting()
        val controller = Robolectric.buildService(CustomKeyboard::class.java).create()
        val keyboard = controller.get()
        val backupFile = File(keyboard.filesDir, KeyboardSettingsRepository.LEARNED_BACKUP_FILE)
        backupFile.delete()

        try {
            val clipboard = keyboard.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            keyboard.onCreateInputView()
            val coordinator = keyboard.getSuggestionCoordinatorForTesting()
            coordinator.clearUserDictionary(clearLearnedHistory = true)
            backupFile.delete()

            val ic = FakeInputConnection("")
            keyboard.inputConnectionOverrideForTesting = ic
            val sensitiveTypes = listOf(
                InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD,
                InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD,
                InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS,
            )

            for ((idx, flags) in sensitiveTypes.withIndex()) {
                val code = "84920$idx"
                ic.setTextAndSelection("")
                clipboard.setPrimaryClip(ClipData.newPlainText("otp", code))
                keyboard.onStartInputView(EditorInfo().apply { inputType = flags }, restarting = false)
                ShadowLooper.idleMainLooper()

                val autofill = keyboard.getAutofillControllerForTesting()
                assertTrue("OTP chip must surface in sensitive input $idx", autofill.currentState.isVisible)
                assertEquals(code, autofill.currentState.activeOtpCode)
                val beforeAudit = captureAuditSnapshot(keyboard)

                autofill.currentState.chips.first().performClick()
                ShadowLooper.idleMainLooper()

                assertEquals(code, ic.currentText())
                assertFalse(autofill.currentState.isVisible)
                assertEquals(beforeAudit, captureAuditSnapshot(keyboard))
                assertFalse(coordinator.isLearnedDirtyForTesting())
                assertFalse(backupFile.exists())
                val telemetry = KeyboardTelemetryTracker.shared.snapshot()
                assertEquals(0, telemetry.sampleWindowCount)
                assertEquals(0, telemetry.autocorrectAcceptedCount)
            }
        } finally {
            keyboard.onDestroy()
            backupFile.delete()
            KeyboardTelemetryTracker.shared.resetForTesting()
        }
    }
}

