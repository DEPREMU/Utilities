package com.package.name.tests

import com.package.name.backgroundservice.ClipboardConfig
import com.package.name.backgroundservice.ForegroundConfig
import com.package.name.backgroundservice.NotificationContent
import com.package.name.keyboard.engine.BigramEntry
import com.package.name.keyboard.engine.BigramModel
import com.package.name.keyboard.engine.EmojiPredictorEngine
import com.package.name.keyboard.engine.PersonalDictionaryStore
import com.package.name.keyboard.engine.PhrasePredictionEngine
import com.package.name.keyboard.engine.TrigramEntry
import com.package.name.keyboard.engine.TrigramModel
import com.package.name.keyboard.models.KeyboardColorUtils
import com.package.name.nativefunctions.FileCryptoManager
import com.package.name.nativefunctions.FileOperationsHelper
import com.package.name.notifications.NotificationReasonTracker
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NativeCoreUnitTest {
    @Test
    fun fileCryptoRoundTripSmallAndMultiChunk() = runBlocking {
        val tempDir = Files.createTempDirectory("crypto_test").toFile()
        try {
            val crypto = FileCryptoManager()
            val smallInput = File(tempDir, "small.bin")
            val smallEnc = File(tempDir, "small.enc")
            val smallDec = File(tempDir, "small.dec")
            val smallPayload = "Sensitive vault payload 12345!".repeat(200).toByteArray()
            smallInput.writeBytes(smallPayload)

            val encProgress = mutableListOf<Int>()
            crypto.encryptFile(smallInput, smallEnc, "secret-pass") { encProgress.add(it) }
            assertTrue(smallEnc.exists() && smallEnc.length() > smallPayload.size)
            assertEquals(0, encProgress.first())
            assertEquals(100, encProgress.last())
            assertTrue(encProgress.zipWithNext().all { (a, b) -> a <= b })

            val decProgress = mutableListOf<Int>()
            crypto.decryptFile(smallEnc, smallDec, "secret-pass") { decProgress.add(it) }
            assertArrayEquals(smallPayload, smallDec.readBytes())
            assertEquals(0, decProgress.first())
            assertEquals(100, decProgress.last())

            val multiInput = File(tempDir, "multi.bin")
            val multiEnc = File(tempDir, "multi.enc")
            val multiDec = File(tempDir, "multi.dec")
            val multiPayload = ByteArray(FileCryptoManager.CHUNK_SIZE + 512 * 1024) { idx ->
                (idx * 31 and 0xFF).toByte()
            }
            multiInput.writeBytes(multiPayload)

            crypto.encryptFile(multiInput, multiEnc, "multi-pass") {}
            crypto.decryptFile(multiEnc, multiDec, "multi-pass") {}
            assertArrayEquals(multiPayload, multiDec.readBytes())
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun fileCryptoWrongPasswordAndInvalidInputsFailCleanly() = runBlocking {
        val tempDir = Files.createTempDirectory("crypto_fail_test").toFile()
        try {
            val crypto = FileCryptoManager()
            val input = File(tempDir, "in.txt").apply { writeText("hello world") }
            val enc = File(tempDir, "in.enc")
            val dec = File(tempDir, "out.txt")

            crypto.encryptFile(input, enc, "right-password") {}

            val wrongPassError = runCatching {
                crypto.decryptFile(enc, dec, "wrong-password") {}
            }.exceptionOrNull()
            assertTrue(wrongPassError != null)
            assertFalse("Partial output must be deleted on failure", dec.exists())

            val blankPassError = runCatching {
                crypto.encryptFile(input, enc, "   ") {}
            }.exceptionOrNull()
            assertTrue(blankPassError is IllegalArgumentException)

            val samePathError = runCatching {
                crypto.encryptFile(input, input, "pass") {}
            }.exceptionOrNull()
            assertTrue(samePathError is IllegalArgumentException)
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun fileOperationsPureHelpersHandleEdgeCases() {
        val tempDir = Files.createTempDirectory("file_ops_test").toFile()
        try {
            assertEquals("/storage/emulated/0/a.apk", FileOperationsHelper.cleanFilePath("file:///storage/emulated/0/a.apk"))
            assertEquals("/tmp/plain.txt", FileOperationsHelper.cleanFilePath("/tmp/plain.txt"))

            File(tempDir, "report.pdf").writeText("1")
            val uniqueWithExt = FileOperationsHelper.resolveUniqueTargetFile(tempDir, "report.pdf")
            assertEquals("report (1).pdf", uniqueWithExt.name)

            File(tempDir, "README").writeText("1")
            val uniqueNoExt = FileOperationsHelper.resolveUniqueTargetFile(tempDir, "README")
            assertEquals("README (1)", uniqueNoExt.name)
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun notificationReasonTrackerTracksOverridesAndClears() {
        val tracker = NotificationReasonTracker()
        assertEquals(10, tracker.resolveNotificationId("cryptos", 10, overrideExisting = false))
        tracker.record("cryptos", 10)
        assertEquals(10, tracker.getNotificationId("cryptos"))
        assertEquals(10, tracker.resolveNotificationId("cryptos", 99, overrideExisting = true))
        assertEquals(99, tracker.resolveNotificationId("cryptos", 99, overrideExisting = false))

        tracker.clear("cryptos")
        assertNull(tracker.getNotificationId("cryptos"))

        tracker.record("streamers", 21)
        tracker.record("batteryAlerts", 22)
        tracker.clearAll()
        assertNull(tracker.getNotificationId("streamers"))
        assertNull(tracker.getNotificationId("batteryAlerts"))
    }

    @Test
    fun foregroundConfigMergePreservesAndOverridesFields() {
        val base = ForegroundConfig(
            notification = NotificationContent(title = "Old", message = "Msg"),
            clipboard = ClipboardConfig(enabled = true),
            wasConfigured = true,
        )
        val merged = ForegroundConfig.merge(
            title = "New",
            message = null,
            enableClipboard = null,
            existing = base,
        )
        assertEquals("New", merged.notification.title)
        assertEquals("Msg", merged.notification.message)
        assertTrue(merged.clipboard.enabled)
        assertTrue(merged.wasConfigured)
    }

    @Test
    fun keyboardColorUtilsParsesBlendsAndChecksLuminance() {
        assertEquals(0xFF112233.toInt(), KeyboardColorUtils.parseHexColorOrNull("#112233"))
        assertEquals(0x80112233.toInt(), KeyboardColorUtils.parseHexColorOrNull("#80112233"))
        assertNull(KeyboardColorUtils.parseHexColorOrNull("not-a-color"))
        assertEquals("#112233", KeyboardColorUtils.formatHexColor(0xFF112233.toInt()))
        assertEquals("", KeyboardColorUtils.formatHexColor(0, emptyIfZero = true))
        assertTrue(KeyboardColorUtils.isColorDark(0xFF000000.toInt()))
        assertFalse(KeyboardColorUtils.isColorDark(0xFFFFFFFF.toInt()))
    }

    @Test
    fun personalDictionaryNormalizationAddEditAndRemovePersistCleanly() {
        assertEquals("café", PersonalDictionaryStore.normalizeWord("  Café! 123 "))
        assertEquals("niño", PersonalDictionaryStore.normalizeWord("Niño-2026"))
        assertEquals("", PersonalDictionaryStore.normalizeWord("   "))
        assertEquals("", PersonalDictionaryStore.normalizeWord("12345!"))

        var persisted = setOf("Árbol", "  ")
        var saveCount = 0
        var changeCount = 0
        val store = PersonalDictionaryStore(
            loadWords = { persisted },
            saveWords = { updated ->
                persisted = updated
                saveCount += 1
            },
            onDictionaryChanged = { changeCount += 1 },
        )

        assertEquals(listOf("árbol"), store.getWords())
        assertTrue(store.contains("ÁRBOL"))

        assertTrue(store.addOrUpdate(null, "  Hola! "))
        assertEquals(setOf("árbol", "hola"), persisted)
        assertEquals(1, saveCount)
        assertEquals(1, changeCount)

        assertFalse(store.addOrUpdate(null, "1234!"))
        assertEquals(1, saveCount)
        assertEquals(1, changeCount)

        assertTrue(store.addOrUpdate(null, "alpha"))
        assertEquals(listOf("alpha", "hola", "árbol"), store.getWords())

        assertTrue(store.addOrUpdate("hola", "  Adiós! "))
        assertFalse(store.contains("hola"))
        assertTrue(store.contains("adiós"))
        assertEquals(setOf("adiós", "alpha", "árbol"), persisted)

        assertFalse(store.addOrUpdate("adiós", "  !!! "))
        assertTrue(store.contains("adiós"))

        val savesBeforeNoOp = saveCount
        val changesBeforeNoOp = changeCount
        assertTrue(store.addOrUpdate("adiós", "ADIÓS"))
        assertEquals(savesBeforeNoOp, saveCount)
        assertEquals(changesBeforeNoOp, changeCount)

        assertTrue(store.remove("alpha"))
        assertFalse(store.contains("alpha"))
        assertEquals(setOf("adiós", "árbol"), persisted)

        val savesBeforeMissing = saveCount
        assertFalse(store.remove("missing"))
        assertEquals(savesBeforeMissing, saveCount)

        store.clearInMemory()
        assertEquals(listOf("adiós", "árbol"), store.getWords())
    }

    @Test
    fun personalDictionaryClearSelectivelyResetsLearnedPhraseAndEmojiHistory() {
        var persisted = setOf("customword", "miapp")
        val bigram = BigramModel()
        val trigram = TrigramModel()
        val phraseEngine = PhrasePredictionEngine(trigram)
        val emojiEngine = EmojiPredictorEngine()

        bigram.add("good", "morning", 5)
        trigram.add("how", "are", "friends", 10)
        emojiEngine.recordEmojiUsage("\uD83D\uDE80")

        val store = PersonalDictionaryStore(
            loadWords = { persisted },
            saveWords = { updated -> persisted = updated },
            onResetLearnedHistory = {
                bigram.clear()
                trigram.clear()
                emojiEngine.clear()
            },
        )

        assertEquals(listOf("customword", "miapp"), store.getWords())

        store.clear(clearLearnedHistory = false)
        assertTrue(store.getWords().isEmpty())
        assertTrue(persisted.isEmpty())
        assertTrue(bigram.suggestNext("good", 2).contains("morning"))
        assertEquals("are friends", phraseEngine.suggestPhrases("how", "are", 2).first())
        assertTrue(emojiEngine.predict(null, 2).contains("\uD83D\uDE80"))

        assertTrue(store.addOrUpdate(null, "otra"))
        store.clear(clearLearnedHistory = true)
        assertTrue(store.getWords().isEmpty())
        assertTrue(persisted.isEmpty())
        assertTrue(bigram.suggestNext("good", 2).isEmpty())
        assertTrue(trigram.suggestThird("how", "are", 2).isEmpty())
        assertTrue(emojiEngine.predict(null, 2).isEmpty())
    }

    @Test
    fun learnedModelsSupportMergeAndReplaceImportExportContracts() {
        val bigram = BigramModel()
        val trigram = TrigramModel()
        val emoji = EmojiPredictorEngine()

        bigram.add("existing", "pair", 2)
        trigram.add("old", "phrase", "tail", 2)
        emoji.recordEmojiUsage("\uD83D\uDE00")

        bigram.importLearned(listOf(BigramEntry("merged", "next", 5)), replace = false)
        trigram.importLearned(listOf(TrigramEntry("new", "three", "words", 4)), replace = false)
        emoji.importFrequencies(mapOf("\uD83D\uDE80" to 3), replace = false)

        assertEquals(2, bigram.exportLearned().size)
        assertEquals(2, trigram.exportLearned().size)
        assertEquals(2, emoji.exportFrequencies().size)

        bigram.importLearned(listOf(BigramEntry("fresh", "start", 6)), replace = true)
        trigram.importLearned(listOf(TrigramEntry("clean", "slate", "now", 7)), replace = true)
        emoji.importFrequencies(mapOf("\u2728" to 9), replace = true)

        assertEquals(listOf(BigramEntry("fresh", "start", 6)), bigram.exportLearned())
        assertEquals(listOf(TrigramEntry("clean", "slate", "now", 7)), trigram.exportLearned())
        assertEquals(mapOf("\u2728" to 9), emoji.exportFrequencies())
    }
}
