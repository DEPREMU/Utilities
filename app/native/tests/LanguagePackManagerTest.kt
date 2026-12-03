package com.package.name.tests

import android.app.Application
import com.package.name.keyboard.engine.BinaryTrieDictionary
import com.package.name.keyboard.engine.LanguagePackManager
import com.package.name.keyboard.engine.NeuralLanguageModelEngine
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class LanguagePackManagerTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun buildMinimalValidUdict2Bytes(): ByteArray {
        val totalSize = 48
        val buffer = ByteBuffer.allocate(totalSize).order(ByteOrder.LITTLE_ENDIAN)
        buffer.put("UDICT2".toByteArray(Charsets.US_ASCII))
        buffer.put(6, 2.toByte())
        buffer.putInt(8, 1)
        buffer.putInt(12, 1)
        buffer.putShort(16, 4.toShort())
        buffer.putInt(20, 32)
        buffer.putInt(24, 48)
        buffer.putInt(28, 48)
        return buffer.array()
    }

    private fun createZip(entries: List<Pair<String, ByteArray>>): Pair<File, String> {
        val zipFile = tempFolder.newFile("pack_${System.nanoTime()}.zip")
        val baos = ByteArrayOutputStream()
        ZipOutputStream(baos).use { zos ->
            for ((name, content) in entries) {
                zos.putNextEntry(ZipEntry(name))
                zos.write(content)
                zos.closeEntry()
            }
        }
        val bytes = baos.toByteArray()
        zipFile.writeBytes(bytes)
        val sha256 = MessageDigest.getInstance("SHA-256")
            .digest(bytes)
            .joinToString("") { "%02x".format(it) }
        return zipFile to sha256
    }

    @Test
    fun installPackValidatesSha256AndUdict2AndPersistsAcrossRestarts() {
        val filesDir = tempFolder.newFolder("files")
        val manager = LanguagePackManager(filesDir)

        val validDict = buildMinimalValidUdict2Bytes()
        val manifest = """{"schemaVersion":1,"code":"fr","displayName":"Français","version":2,"hasNeuralModel":false,"hasInkModel":false}"""
        val (zipFile, sha256) = createZip(
            listOf(
                "manifest.json" to manifest.toByteArray(Charsets.UTF_8),
                "dict.udict2" to validDict,
                "bigrams.txt" to "bonjour monde 120\n".toByteArray(Charsets.UTF_8),
                "trigrams.txt" to "je suis la 90\n".toByteArray(Charsets.UTF_8),
            ),
        )

        assertTrue(BinaryTrieDictionary.validateHeader(ByteBuffer.wrap(validDict)))

        val result = manager.installPack(
            code = "fr",
            localArchivePath = "file://${zipFile.absolutePath}",
            expectedSha256 = sha256,
            activeCodes = listOf("en", "es"),
        )

        assertTrue(result.success)
        assertEquals("fr", result.code)
        assertNotNull(result.pack)
        assertEquals("Français", result.pack?.displayName)
        assertTrue(result.pack?.isInstalled == true)
        assertFalse(result.pack?.isBuiltIn == true)

        val restartedManager = LanguagePackManager(filesDir)
        val listed = restartedManager.listPacks(listOf("en", "es", "fr"))
        assertTrue(listed.any { it.code == "en" && it.isBuiltIn && !it.isInstalled })
        assertTrue(listed.any { it.code == "es" && it.isBuiltIn && !it.isInstalled })
        assertTrue(listed.any { it.code == "fr" && it.isInstalled && it.isActive && it.sha256 == sha256 })

        val resolved = restartedManager.resolveActivePacks(listOf("en", "fr"))
        val frRes = resolved.first { it.code == "fr" }
        assertTrue(frRes.dictFile?.exists() == true)
        assertTrue(frRes.bigramsFile?.exists() == true)
        assertTrue(frRes.trigramsFile?.exists() == true)

        assertTrue(restartedManager.removePack("fr"))
        assertFalse(restartedManager.removePack("en"))
        assertFalse(restartedManager.listPacks(listOf("en", "es")).any { it.code == "fr" })
    }

    @Test
    fun installPackRejectsZipSlipBadChecksumCorruptHeaderAndOversizedNeuralModel() {
        val filesDir = tempFolder.newFolder("files_reject")
        val manager = LanguagePackManager(filesDir)
        val validDict = buildMinimalValidUdict2Bytes()
        val manifest = """{"schemaVersion":1,"code":"de","displayName":"Deutsch","version":1}"""

        val (zipSlipFile, _) = createZip(
            listOf(
                "../evil.txt" to "pwned".toByteArray(),
                "manifest.json" to manifest.toByteArray(),
                "dict.udict2" to validDict,
            ),
        )
        val zipSlipRes = manager.installPack("de", zipSlipFile.absolutePath)
        assertFalse(zipSlipRes.success)
        assertEquals("ZIP_SLIP_REJECTED", zipSlipRes.error)

        val (validZip, _) = createZip(
            listOf(
                "manifest.json" to manifest.toByteArray(),
                "dict.udict2" to validDict,
            ),
        )
        val badShaRes = manager.installPack(
            code = "de",
            localArchivePath = validZip.absolutePath,
            expectedSha256 = "0".repeat(64),
        )
        assertFalse(badShaRes.success)
        assertEquals("SHA256_MISMATCH", badShaRes.error)

        val (corruptZip, _) = createZip(
            listOf(
                "manifest.json" to manifest.toByteArray(),
                "dict.udict2" to "NOT_UDICT".toByteArray(),
            ),
        )
        val corruptRes = manager.installPack("de", corruptZip.absolutePath)
        assertFalse(corruptRes.success)
        assertEquals("INVALID_UDICT2_HEADER", corruptRes.error)

        val (oversizedZip, _) = createZip(
            listOf(
                "manifest.json" to manifest.toByteArray(),
                "dict.udict2" to validDict,
                "neural.tflite" to ByteArray((NeuralLanguageModelEngine.MAX_MODEL_SIZE_BYTES + 1024L).toInt()),
            ),
        )
        val oversizedRes = manager.installPack("de", oversizedZip.absolutePath)
        assertFalse(oversizedRes.success)
        assertEquals("NEURAL_MODEL_TOO_LARGE", oversizedRes.error)
    }

    @Test
    fun builtInOverrideCanBeRemovedToRestoreBuiltInFallback() {
        val filesDir = tempFolder.newFolder("files_override")
        val manager = LanguagePackManager(filesDir)
        val validDict = buildMinimalValidUdict2Bytes()
        val manifest = """{"schemaVersion":1,"code":"en","displayName":"English Custom","version":2}"""
        val (overrideZip, _) = createZip(
            listOf(
                "manifest.json" to manifest.toByteArray(),
                "dict.udict2" to validDict,
            ),
        )

        val res = manager.installPack("en", overrideZip.absolutePath)
        assertTrue(res.success)
        assertTrue(manager.listPacks(listOf("en", "es")).first { it.code == "en" }.isInstalled)

        assertTrue(manager.removePack("en"))
        val enAfter = manager.listPacks(listOf("en", "es")).first { it.code == "en" }
        assertTrue(enAfter.isBuiltIn)
        assertFalse(enAfter.isInstalled)
        assertFalse(manager.removePack("en"))
    }

    @Test
    fun installPackRejectsTooManyEntriesNestedPathsMissingNeuralVocabAndMalformedUdict2() {
        val filesDir = tempFolder.newFolder("files_security")
        val manager = LanguagePackManager(filesDir)
        val validDict = buildMinimalValidUdict2Bytes()
        val manifest = """{"schemaVersion":1,"code":"it","displayName":"Italiano","version":1}"""

        val tooManyEntries = (0 until 260).map { idx ->
            val prefix = "./".repeat(idx)
            "${prefix}manifest.json" to manifest.toByteArray()
        }
        val (entryBombZip, _) = createZip(tooManyEntries)
        val bombRes = manager.installPack("it", entryBombZip.absolutePath)
        assertFalse(bombRes.success)
        assertEquals("TOO_MANY_ARCHIVE_ENTRIES", bombRes.error)

        val (nestedZip, _) = createZip(
            listOf(
                "manifest.json" to manifest.toByteArray(),
                "dict.udict2" to validDict,
                "nested/extra.txt" to "payload".toByteArray(),
            ),
        )
        val nestedRes = manager.installPack("it", nestedZip.absolutePath)
        assertFalse(nestedRes.success)
        assertEquals("UNSUPPORTED_ARCHIVE_ENTRY", nestedRes.error)

        val (noVocabZip, _) = createZip(
            listOf(
                "manifest.json" to manifest.toByteArray(),
                "dict.udict2" to validDict,
                "neural.tflite" to ByteArray(64) { 1 },
            ),
        )
        val noVocabRes = manager.installPack("it", noVocabZip.absolutePath)
        assertFalse(noVocabRes.success)
        assertEquals("MISSING_NEURAL_VOCAB", noVocabRes.error)

        val outOfBoundsEdges = buildMinimalValidUdict2Bytes().also { bytes ->
            val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            buf.putInt(24, 128)
            buf.putInt(28, 128)
        }
        assertFalse(BinaryTrieDictionary.validateHeader(ByteBuffer.wrap(outOfBoundsEdges)))
        assertEquals(null, BinaryTrieDictionary.fromByteBuffer(ByteBuffer.wrap(outOfBoundsEdges)))

        val oobTargetBuffer = ByteBuffer.allocate(54).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("UDICT2".toByteArray(Charsets.US_ASCII))
            put(6, 2.toByte())
            putInt(8, 1)
            putInt(12, 1)
            putShort(16, 4.toShort())
            putInt(20, 32)
            putInt(24, 48)
            putInt(28, 54)

            putInt(32 + 4, -1)
            putInt(32 + 10, 0)
            putShort(32 + 14, 1.toShort())

            putShort(48, 'a'.code.toShort())
            putInt(50, 99)
        }
        assertFalse(BinaryTrieDictionary.validateHeader(oobTargetBuffer))

        val selfCycleBuffer = ByteBuffer.allocate(54).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("UDICT2".toByteArray(Charsets.US_ASCII))
            put(6, 2.toByte())
            putInt(8, 1)
            putInt(12, 1)
            putShort(16, 4.toShort())
            putInt(20, 32)
            putInt(24, 48)
            putInt(28, 54)
            putInt(32 + 4, -1)
            putInt(32 + 10, 0)
            putShort(32 + 14, 1.toShort())
            putShort(48, 'a'.code.toShort())
            putInt(50, 0)
        }
        assertFalse(BinaryTrieDictionary.validateHeader(selfCycleBuffer))

        val unsortedEdgesBuffer = ByteBuffer.allocate(76).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("UDICT2".toByteArray(Charsets.US_ASCII))
            put(6, 2.toByte())
            putInt(8, 2)
            putInt(12, 3)
            putShort(16, 2.toShort())
            putInt(20, 32)
            putInt(24, 64)
            putInt(28, 76)

            putInt(32 + 4, -1)
            putInt(32 + 10, 0)
            putShort(32 + 14, 2.toShort())

            put(48, 1.toByte())
            putInt(48 + 4, -1)

            put(54, 1.toByte())
            putInt(54 + 4, -1)

            putShort(64, 'z'.code.toShort())
            putInt(66, 1)
            putShort(70, 'a'.code.toShort())
            putInt(72, 2)
        }
        assertFalse(BinaryTrieDictionary.validateHeader(unsortedEdgesBuffer))
        assertEquals(null, BinaryTrieDictionary.fromByteBuffer(unsortedEdgesBuffer))
    }

    @Test
    fun installPackWithActivateOnInstallFalseReportsInactiveMetadata() {
        val filesDir = tempFolder.newFolder("files_inactive_install")
        val manager = LanguagePackManager(filesDir)
        val validDict = buildMinimalValidUdict2Bytes()
        val manifest = """{"schemaVersion":1,"code":"pt","displayName":"Português","version":1}"""
        val (zipFile, sha256) = createZip(
            listOf(
                "manifest.json" to manifest.toByteArray(Charsets.UTF_8),
                "dict.udict2" to validDict,
            ),
        )

        val result = manager.installPack(
            code = "pt",
            localArchivePath = zipFile.absolutePath,
            expectedSha256 = sha256,
            activeCodes = listOf("en", "es"),
            activateOnInstall = false,
        )
        assertTrue(result.success)
        assertNotNull(result.pack)
        assertFalse(result.pack!!.isActive)
        assertFalse(manager.listPacks(listOf("en", "es")).first { it.code == "pt" }.isActive)
    }
}
