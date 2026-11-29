package com.package.name.tests

import com.package.name.backgroundservice.ClipboardConfig
import com.package.name.backgroundservice.ForegroundConfig
import com.package.name.backgroundservice.NotificationContent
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

            // Multi-chunk (> 4 MiB)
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
}
