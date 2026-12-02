package com.package.name.keyboard.engine

import android.content.Context
import android.net.Uri
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.ConcurrentHashMap
import java.util.zip.ZipInputStream
import org.json.JSONObject

internal data class LanguagePackMetadata(
    val code: String,
    val displayName: String,
    val version: Int,
    val isBuiltIn: Boolean,
    val isInstalled: Boolean,
    val isActive: Boolean,
    val sizeBytes: Long,
    val sha256: String,
    val hasNeuralModel: Boolean,
    val hasInkModel: Boolean,
    val installedAtIso: String?,
)

internal data class LanguagePackInstallResult(
    val success: Boolean,
    val code: String,
    val error: String?,
    val pack: LanguagePackMetadata?,
)

internal data class ResolvedPackResources(
    val code: String,
    val displayName: String,
    val dictFile: File?,
    val builtInDictAsset: String?,
    val bigramsFile: File?,
    val builtInBigramAsset: String?,
    val trigramsFile: File?,
    val builtInTrigramAsset: String?,
    val neuralModelFile: File?,
    val neuralVocabFile: File?,
    val neuralSha256: String?,
    val inkModelFile: File?,
)

internal class LanguagePackManager(
    filesDir: File?,
) {
    private data class DictValidationStamp(
        val length: Long,
        val lastModified: Long,
        val valid: Boolean,
    )

    private val packsRoot: File? = filesDir?.let { File(it, PACKS_DIR_NAME) }
    private val packLocks = ConcurrentHashMap<String, Any>()
    private val validatedDictCache = ConcurrentHashMap<String, DictValidationStamp>()

    private fun lockForCode(code: String): Any =
        synchronized(packLocks) { packLocks.getOrPut(code) { Any() } }

    private fun dictCacheKey(dictFile: File): String =
        runCatching { dictFile.canonicalPath }.getOrElse { dictFile.absolutePath }

    private fun isValidatedDictFile(dictFile: File): Boolean {
        if (!dictFile.isFile) return false
        val key = dictCacheKey(dictFile)
        val len = dictFile.length()
        val mod = dictFile.lastModified()
        val cached = validatedDictCache[key]
        if (cached != null && cached.length == len && cached.lastModified == mod) {
            return cached.valid
        }
        val valid = BinaryTrieDictionary.validateHeader(dictFile)
        validatedDictCache[key] = DictValidationStamp(length = len, lastModified = mod, valid = valid)
        return valid
    }

    private fun markDictFileValidated(dictFile: File) {
        if (!dictFile.isFile) return
        val key = dictCacheKey(dictFile)
        validatedDictCache[key] = DictValidationStamp(
            length = dictFile.length(),
            lastModified = dictFile.lastModified(),
            valid = true,
        )
    }

    private fun invalidateDictCache(packDir: File) {
        val dictFile = File(packDir, DICT_FILE_NAME)
        validatedDictCache.remove(dictFile.absolutePath)
        runCatching { validatedDictCache.remove(dictFile.canonicalPath) }
    }

    fun installPack(
        code: String,
        localArchivePath: String,
        expectedSha256: String? = null,
        activeCodes: List<String> = listOf("en", "es"),
        context: Context? = null,
        activateOnInstall: Boolean = true,
    ): LanguagePackInstallResult {
        val normalizedCode = normalizeCode(code)
        if (normalizedCode == null) {
            return LanguagePackInstallResult(
                success = false,
                code = code.trim().lowercase(Locale.ROOT),
                error = "INVALID_CODE",
                pack = null,
            )
        }
        val root = packsRoot ?: return LanguagePackInstallResult(
            success = false,
            code = normalizedCode,
            error = "STORAGE_UNAVAILABLE",
            pack = null,
        )
        if (!root.exists() && !root.mkdirs()) {
            return LanguagePackInstallResult(
                success = false,
                code = normalizedCode,
                error = "STORAGE_UNAVAILABLE",
                pack = null,
            )
        }

        val normalizedExpectedSha = expectedSha256?.trim()?.lowercase(Locale.ROOT).orEmpty()
        if (normalizedExpectedSha.isNotEmpty() && !SHA256_REGEX.matches(normalizedExpectedSha)) {
            return LanguagePackInstallResult(
                success = false,
                code = normalizedCode,
                error = "INVALID_SHA256_FORMAT",
                pack = null,
            )
        }

        return synchronized(lockForCode(normalizedCode)) {
            val stagingDir = File(root, ".staging-$normalizedCode-${System.nanoTime()}")
            var stagedCopyToDelete: File? = null
            try {
                val archiveFile = resolveArchiveToReadableFile(localArchivePath, stagingDir, context)
                if (archiveFile == null) {
                    return@synchronized LanguagePackInstallResult(
                        success = false,
                        code = normalizedCode,
                        error = "ARCHIVE_NOT_FOUND",
                        pack = null,
                    )
                }
                if (archiveFile.parentFile == stagingDir) {
                    stagedCopyToDelete = archiveFile
                }
                if (!archiveFile.exists() || !archiveFile.isFile) {
                    return@synchronized LanguagePackInstallResult(
                        success = false,
                        code = normalizedCode,
                        error = "ARCHIVE_NOT_FOUND",
                        pack = null,
                    )
                }

                val actualSha = computeSha256Hex(archiveFile)
                if (normalizedExpectedSha.isNotEmpty() && !constantTimeEquals(normalizedExpectedSha, actualSha)) {
                    return@synchronized LanguagePackInstallResult(
                        success = false,
                        code = normalizedCode,
                        error = "SHA256_MISMATCH",
                        pack = null,
                    )
                }

                if (!stagingDir.exists()) stagingDir.mkdirs()
                val canonicalStaging = stagingDir.canonicalFile

                val extractionError = extractArchiveSafely(archiveFile, canonicalStaging, stagedCopyToDelete)
                if (extractionError != null) {
                    return@synchronized LanguagePackInstallResult(
                        success = false,
                        code = normalizedCode,
                        error = extractionError,
                        pack = null,
                    )
                }

                stagedCopyToDelete?.delete()

                val manifestFile = File(canonicalStaging, MANIFEST_FILE_NAME)
                if (!manifestFile.exists() || !manifestFile.isFile) {
                    return@synchronized LanguagePackInstallResult(
                        success = false,
                        code = normalizedCode,
                        error = "MISSING_MANIFEST",
                        pack = null,
                    )
                }
                val manifestJson = runCatching { JSONObject(manifestFile.readText(Charsets.UTF_8)) }.getOrNull()
                    ?: return@synchronized LanguagePackInstallResult(
                        success = false,
                        code = normalizedCode,
                        error = "INVALID_MANIFEST",
                        pack = null,
                    )
                val schemaVersion = manifestJson.optInt("schemaVersion", 0)
                val manifestCode = manifestJson.optString("code", "").trim().lowercase(Locale.ROOT)
                if (schemaVersion != 1 || manifestCode != normalizedCode) {
                    return@synchronized LanguagePackInstallResult(
                        success = false,
                        code = normalizedCode,
                        error = "MANIFEST_MISMATCH",
                        pack = null,
                    )
                }

                val dictFile = File(canonicalStaging, DICT_FILE_NAME)
                if (!dictFile.exists() || !dictFile.isFile) {
                    return@synchronized LanguagePackInstallResult(
                        success = false,
                        code = normalizedCode,
                        error = "MISSING_DICTIONARY",
                        pack = null,
                    )
                }
                if (!BinaryTrieDictionary.validateHeader(dictFile)) {
                    return@synchronized LanguagePackInstallResult(
                        success = false,
                        code = normalizedCode,
                        error = "INVALID_UDICT2_HEADER",
                        pack = null,
                    )
                }

                val neuralFile = File(canonicalStaging, NEURAL_FILE_NAME)
                val hasNeuralFile = neuralFile.exists() && neuralFile.isFile
                if (hasNeuralFile && neuralFile.length() > NeuralLanguageModelEngine.MAX_MODEL_SIZE_BYTES) {
                    return@synchronized LanguagePackInstallResult(
                        success = false,
                        code = normalizedCode,
                        error = "NEURAL_MODEL_TOO_LARGE",
                        pack = null,
                    )
                }
                val vocabFile = File(canonicalStaging, NEURAL_VOCAB_FILE_NAME)
                if (hasNeuralFile && !hasValidNeuralVocab(vocabFile)) {
                    return@synchronized LanguagePackInstallResult(
                        success = false,
                        code = normalizedCode,
                        error = "MISSING_NEURAL_VOCAB",
                        pack = null,
                    )
                }
                val neuralSha = if (hasNeuralFile) computeSha256Hex(neuralFile) else ""

                val installedAtIso = formatIsoNow()
                val hasSupportedInk = INK_MODEL_RUNTIME_SUPPORTED &&
                    File(canonicalStaging, INK_FILE_NAME).let { it.exists() && it.isFile }
                val installMeta = JSONObject().apply {
                    put("code", normalizedCode)
                    put("displayName", manifestJson.optString("displayName", normalizedCode.uppercase(Locale.ROOT)))
                    put("version", manifestJson.optInt("version", 1).coerceAtLeast(1))
                    put("sha256", actualSha)
                    put("sizeBytes", archiveFile.length())
                    put("hasNeuralModel", hasNeuralFile)
                    put("neuralSha256", neuralSha)
                    put("hasInkModel", hasSupportedInk)
                    put("installedAtIso", installedAtIso)
                }
                File(canonicalStaging, INSTALLED_META_FILE_NAME).writeText(installMeta.toString(), Charsets.UTF_8)

                val targetDir = File(root, normalizedCode)
                if (!atomicSwapDirectory(canonicalStaging, targetDir, root, normalizedCode)) {
                    return@synchronized LanguagePackInstallResult(
                        success = false,
                        code = normalizedCode,
                        error = "ATOMIC_SWAP_FAILED",
                        pack = null,
                    )
                }

                markDictFileValidated(File(targetDir, DICT_FILE_NAME))
                val activeSet = activeCodes.mapNotNull { normalizeCode(it) }.toMutableSet()
                if (activateOnInstall) {
                    activeSet.add(normalizedCode)
                }
                val installedMeta = readInstalledPackMetadata(
                    dir = targetDir,
                    isActive = activeSet.contains(normalizedCode),
                    skipDictValidation = true,
                )
                    ?: return@synchronized LanguagePackInstallResult(
                        success = false,
                        code = normalizedCode,
                        error = "METADATA_READ_FAILED",
                        pack = null,
                    )

                LanguagePackInstallResult(
                    success = true,
                    code = normalizedCode,
                    error = null,
                    pack = installedMeta,
                )
            } catch (_: Exception) {
                LanguagePackInstallResult(
                    success = false,
                    code = normalizedCode,
                    error = "INSTALL_FAILED",
                    pack = null,
                )
            } finally {
                stagingDir.deleteRecursively()
            }
        }
    }

    fun removePack(code: String): Boolean {
        val normalizedCode = normalizeCode(code) ?: return false
        val root = packsRoot ?: return false
        return synchronized(lockForCode(normalizedCode)) {
            val targetDir = File(root, normalizedCode)
            invalidateDictCache(targetDir)
            if (!targetDir.exists()) {
                return@synchronized false
            }
            targetDir.deleteRecursively()
        }
    }

    fun listPacks(activeCodes: List<String> = listOf("en", "es")): List<LanguagePackMetadata> {
        val activeSet = activeCodes.mapNotNull { normalizeCode(it) }.ifEmpty { BUILT_IN_ORDER }.toSet()
        val byCode = LinkedHashMap<String, LanguagePackMetadata>()

        for (builtInCode in BUILT_IN_ORDER) {
            val overrideDir = packsRoot?.let { File(it, builtInCode) }?.takeIf { it.isDirectory }
            val overrideMeta = overrideDir?.let { readInstalledPackMetadata(it, activeSet.contains(builtInCode)) }
            if (overrideMeta != null) {
                byCode[builtInCode] = overrideMeta
            } else {
                byCode[builtInCode] = builtInMetadata(builtInCode, activeSet.contains(builtInCode))
            }
        }

        val dirs = packsRoot?.listFiles()?.sortedBy { it.name } ?: emptyList()
        for (dir in dirs) {
            if (!dir.isDirectory || dir.name.startsWith(".")) continue
            val normalizedCode = normalizeCode(dir.name) ?: continue
            if (byCode.containsKey(normalizedCode)) continue
            val meta = readInstalledPackMetadata(dir, activeSet.contains(normalizedCode)) ?: continue
            byCode[normalizedCode] = meta
        }

        val customSorted = byCode.values
            .filter { it.code !in BUILT_IN_ORDER }
            .sortedBy { it.code }
        return BUILT_IN_ORDER.mapNotNull { byCode[it] } + customSorted
    }

    fun resolveActivePacks(activeCodes: List<String>): List<ResolvedPackResources> {
        val normalizedList = activeCodes.mapNotNull { normalizeCode(it) }.distinct().ifEmpty { BUILT_IN_ORDER }
        val result = ArrayList<ResolvedPackResources>(normalizedList.size)
        for (code in normalizedList) {
            val packDir = packsRoot?.let { File(it, code) }?.takeIf { it.isDirectory }
            if (packDir != null) {
                val meta = readInstalledPackMetadata(packDir, isActive = true)
                val dictFile = File(packDir, DICT_FILE_NAME).takeIf { it.isFile }
                if (meta != null && dictFile != null) {
                    val installMeta = readInstallMetaJson(packDir)
                    val neuralVocabFile = File(packDir, NEURAL_VOCAB_FILE_NAME).takeIf { hasValidNeuralVocab(it) }
                    val neuralFile = if (neuralVocabFile != null) {
                        File(packDir, NEURAL_FILE_NAME).takeIf {
                            it.isFile && it.length() <= NeuralLanguageModelEngine.MAX_MODEL_SIZE_BYTES
                        }
                    } else {
                        null
                    }
                    result.add(
                        ResolvedPackResources(
                            code = code,
                            displayName = meta.displayName,
                            dictFile = dictFile,
                            builtInDictAsset = builtInDictAsset(code),
                            bigramsFile = File(packDir, BIGRAMS_FILE_NAME).takeIf { it.isFile },
                            builtInBigramAsset = builtInBigramAsset(code),
                            trigramsFile = File(packDir, TRIGRAMS_FILE_NAME).takeIf { it.isFile },
                            builtInTrigramAsset = builtInTrigramAsset(code),
                            neuralModelFile = neuralFile,
                            neuralVocabFile = neuralVocabFile,
                            neuralSha256 = installMeta?.optString("neuralSha256", "")?.takeIf { it.isNotBlank() },
                            inkModelFile = if (INK_MODEL_RUNTIME_SUPPORTED) {
                                File(packDir, INK_FILE_NAME).takeIf { it.isFile }
                            } else {
                                null
                            },
                        ),
                    )
                    continue
                }
            }
            if (code in BUILT_IN_ORDER) {
                result.add(
                    ResolvedPackResources(
                        code = code,
                        displayName = builtInDisplayName(code),
                        dictFile = null,
                        builtInDictAsset = builtInDictAsset(code),
                        bigramsFile = null,
                        builtInBigramAsset = builtInBigramAsset(code),
                        trigramsFile = null,
                        builtInTrigramAsset = builtInTrigramAsset(code),
                        neuralModelFile = null,
                        neuralVocabFile = null,
                        neuralSha256 = null,
                        inkModelFile = null,
                    ),
                )
            }
        }
        if (result.isEmpty()) {
            return BUILT_IN_ORDER.map { code ->
                ResolvedPackResources(
                    code = code,
                    displayName = builtInDisplayName(code),
                    dictFile = null,
                    builtInDictAsset = builtInDictAsset(code),
                    bigramsFile = null,
                    builtInBigramAsset = builtInBigramAsset(code),
                    trigramsFile = null,
                    builtInTrigramAsset = builtInTrigramAsset(code),
                    neuralModelFile = null,
                    neuralVocabFile = null,
                    neuralSha256 = null,
                    inkModelFile = null,
                )
            }
        }
        return result
    }

    private fun resolveArchiveToReadableFile(
        localArchivePath: String,
        stagingDir: File,
        context: Context?,
    ): File? {
        val trimmed = localArchivePath.trim()
        if (trimmed.isEmpty()) return null
        if (trimmed.startsWith("content://")) {
            val resolver = context?.contentResolver ?: return null
            if (!stagingDir.exists()) stagingDir.mkdirs()
            val tempArchive = File(stagingDir, ".import_source.zip")
            resolver.openInputStream(Uri.parse(trimmed))?.use { input ->
                FileOutputStream(tempArchive).use { output ->
                    copyLimited(input, output, MAX_UNCOMPRESSED_BYTES)
                }
            } ?: return null
            return tempArchive
        }
        val rawPath = if (trimmed.startsWith("file://")) {
            runCatching { Uri.parse(trimmed).path }.getOrNull() ?: trimmed.removePrefix("file://")
        } else {
            trimmed
        }
        val file = File(rawPath)
        return file.takeIf { it.exists() && it.isFile }
    }

    private fun extractArchiveSafely(
        archiveFile: File,
        canonicalStaging: File,
        excludeSourceFile: File?,
    ): String? {
        var totalBytes = 0L
        var entryCount = 0
        ZipInputStream(BufferedInputStream(FileInputStream(archiveFile))).use { zis ->
            val buffer = ByteArray(8192)
            while (true) {
                val entry = zis.nextEntry ?: break
                entryCount += 1
                if (entryCount > MAX_ZIP_ENTRIES) {
                    return "TOO_MANY_ARCHIVE_ENTRIES"
                }
                val name = entry.name
                if (name.isEmpty()) {
                    zis.closeEntry()
                    continue
                }
                if (name.startsWith("/") || name.startsWith("\\") || name.split('/', '\\').any { it == ".." }) {
                    return "ZIP_SLIP_REJECTED"
                }
                var normalizedRelative = name.replace('\\', '/')
                while (normalizedRelative.startsWith("./")) {
                    normalizedRelative = normalizedRelative.substring(2)
                }
                val outFile = File(canonicalStaging, normalizedRelative)
                val canonicalTarget = outFile.canonicalFile
                val canonicalPrefix = canonicalStaging.path.trimEnd(File.separatorChar) + File.separatorChar
                if (!canonicalTarget.path.startsWith(canonicalPrefix) && canonicalTarget.path != canonicalStaging.path) {
                    return "ZIP_SLIP_REJECTED"
                }
                if (excludeSourceFile != null && canonicalTarget == excludeSourceFile.canonicalFile) {
                    return "ZIP_SLIP_REJECTED"
                }
                if (entry.isDirectory) {
                    if (normalizedRelative.isNotEmpty() && normalizedRelative != ".") {
                        return "UNSUPPORTED_ARCHIVE_ENTRY"
                    }
                    zis.closeEntry()
                    continue
                }
                if (normalizedRelative.contains('/') || !ALLOWED_ARCHIVE_FILES.contains(normalizedRelative)) {
                    return "UNSUPPORTED_ARCHIVE_ENTRY"
                }
                canonicalTarget.parentFile?.mkdirs()
                BufferedOutputStream(FileOutputStream(canonicalTarget)).use { bos ->
                    while (true) {
                        val read = zis.read(buffer)
                        if (read <= 0) break
                        totalBytes += read
                        if (totalBytes > MAX_UNCOMPRESSED_BYTES) {
                            return "ARCHIVE_TOO_LARGE"
                        }
                        bos.write(buffer, 0, read)
                    }
                }
                zis.closeEntry()
            }
        }
        return null
    }

    private fun hasValidNeuralVocab(vocabFile: File): Boolean {
        if (!vocabFile.isFile || vocabFile.length() <= 0L) return false
        return runCatching {
            vocabFile.bufferedReader(Charsets.UTF_8).useLines { lines ->
                lines.any { it.isNotBlank() }
            }
        }.getOrDefault(false)
    }

    private fun atomicSwapDirectory(
        stagingDir: File,
        targetDir: File,
        root: File,
        code: String,
    ): Boolean {
        val backupDir = File(root, ".backup-$code-${System.nanoTime()}")
        var movedExistingToBackup = false
        return try {
            if (targetDir.exists()) {
                if (!targetDir.renameTo(backupDir)) {
                    targetDir.copyRecursively(backupDir, overwrite = true)
                    targetDir.deleteRecursively()
                }
                movedExistingToBackup = true
            }
            val swapped = if (stagingDir.renameTo(targetDir)) {
                true
            } else {
                stagingDir.copyRecursively(targetDir, overwrite = true)
            }
            if (!swapped) {
                if (movedExistingToBackup && backupDir.exists() && !targetDir.exists()) {
                    backupDir.renameTo(targetDir)
                }
                false
            } else {
                backupDir.deleteRecursively()
                true
            }
        } catch (_: Exception) {
            targetDir.deleteRecursively()
            if (movedExistingToBackup && backupDir.exists()) {
                backupDir.renameTo(targetDir)
            }
            false
        }
    }

    private fun readInstalledPackMetadata(
        dir: File,
        isActive: Boolean,
        skipDictValidation: Boolean = false,
    ): LanguagePackMetadata? {
        val manifestFile = File(dir, MANIFEST_FILE_NAME)
        val dictFile = File(dir, DICT_FILE_NAME)
        val hasValidDict = dictFile.isFile && (skipDictValidation || isValidatedDictFile(dictFile))
        if (!manifestFile.isFile || !hasValidDict) {
            return null
        }
        val manifestJson = runCatching { JSONObject(manifestFile.readText(Charsets.UTF_8)) }.getOrNull() ?: return null
        val code = normalizeCode(manifestJson.optString("code", dir.name)) ?: return null
        if (code != dir.name) return null
        val installMeta = readInstallMetaJson(dir)
        val neuralExists = File(dir, NEURAL_FILE_NAME).let {
            it.isFile && it.length() <= NeuralLanguageModelEngine.MAX_MODEL_SIZE_BYTES
        } && hasValidNeuralVocab(File(dir, NEURAL_VOCAB_FILE_NAME))
        val inkExists = INK_MODEL_RUNTIME_SUPPORTED && File(dir, INK_FILE_NAME).isFile
        val directorySize = installMeta?.optLong("sizeBytes", 0L)?.takeIf { it > 0L }
            ?: dir.listFiles()?.sumOf { if (it.isFile) it.length() else 0L }
            ?: 0L
        val sha = installMeta?.optString("sha256", "")?.ifBlank { manifestJson.optString("sha256", "") }
            ?: manifestJson.optString("sha256", "")

        return LanguagePackMetadata(
            code = code,
            displayName = manifestJson.optString("displayName", builtInDisplayName(code)),
            version = manifestJson.optInt("version", 1).coerceAtLeast(1),
            isBuiltIn = code in BUILT_IN_ORDER,
            isInstalled = true,
            isActive = isActive,
            sizeBytes = directorySize,
            sha256 = sha,
            hasNeuralModel = neuralExists,
            hasInkModel = inkExists,
            installedAtIso = installMeta?.optString("installedAtIso", "")?.ifBlank { null },
        )
    }

    private fun readInstallMetaJson(dir: File): JSONObject? {
        val metaFile = File(dir, INSTALLED_META_FILE_NAME)
        if (!metaFile.isFile) return null
        return runCatching { JSONObject(metaFile.readText(Charsets.UTF_8)) }.getOrNull()
    }

    private fun builtInMetadata(code: String, isActive: Boolean): LanguagePackMetadata {
        return LanguagePackMetadata(
            code = code,
            displayName = builtInDisplayName(code),
            version = 1,
            isBuiltIn = true,
            isInstalled = false,
            isActive = isActive,
            sizeBytes = 0L,
            sha256 = "",
            hasNeuralModel = false,
            hasInkModel = false,
            installedAtIso = null,
        )
    }

    private fun builtInDisplayName(code: String): String = when (code) {
        "en" -> "English"
        "es" -> "Español"
        else -> code.uppercase(Locale.ROOT)
    }

    private fun builtInDictAsset(code: String): String? = when (code) {
        "en" -> "en.dict"
        "es" -> "es.dict"
        else -> null
    }

    private fun builtInBigramAsset(code: String): String? = when (code) {
        "en" -> "bigrams_en.txt"
        "es" -> "bigrams_es.txt"
        else -> null
    }

    private fun builtInTrigramAsset(code: String): String? = when (code) {
        "en" -> "trigrams_en.txt"
        "es" -> "trigrams_es.txt"
        else -> null
    }

    private fun computeSha256Hex(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(8192)
        FileInputStream(file).use { fis ->
            while (true) {
                val read = fis.read(buffer)
                if (read <= 0) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString(separator = "") { "%02x".format(it) }
    }

    private fun constantTimeEquals(a: String, b: String): Boolean {
        if (a.length != b.length) return false
        var diff = 0
        for (i in a.indices) {
            diff = diff or (a[i].code xor b[i].code)
        }
        return diff == 0
    }

    private fun copyLimited(input: InputStream, output: FileOutputStream, maxBytes: Long) {
        val buf = ByteArray(8192)
        var total = 0L
        while (true) {
            val read = input.read(buf)
            if (read <= 0) break
            total += read
            if (total > maxBytes) {
                throw IllegalStateException("Archive exceeds size cap")
            }
            output.write(buf, 0, read)
        }
    }

    private fun formatIsoNow(): String {
        val sdf = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US)
        sdf.timeZone = TimeZone.getTimeZone("UTC")
        return sdf.format(Date())
    }

    internal companion object {
        private const val PACKS_DIR_NAME = "keyboard_packs"
        private const val MANIFEST_FILE_NAME = "manifest.json"
        private const val INSTALLED_META_FILE_NAME = ".installed_meta.json"
        private const val DICT_FILE_NAME = "dict.udict2"
        private const val BIGRAMS_FILE_NAME = "bigrams.txt"
        private const val TRIGRAMS_FILE_NAME = "trigrams.txt"
        private const val NEURAL_FILE_NAME = "neural.tflite"
        private const val NEURAL_VOCAB_FILE_NAME = "neural_vocab.txt"
        private const val INK_FILE_NAME = "ink_model.bin"
        private const val INK_MODEL_RUNTIME_SUPPORTED = false
        private const val MAX_ZIP_ENTRIES = 256
        private const val MAX_UNCOMPRESSED_BYTES = 64L * 1024L * 1024L
        private val ALLOWED_ARCHIVE_FILES = setOf(
            MANIFEST_FILE_NAME,
            DICT_FILE_NAME,
            BIGRAMS_FILE_NAME,
            TRIGRAMS_FILE_NAME,
            NEURAL_FILE_NAME,
            NEURAL_VOCAB_FILE_NAME,
            INK_FILE_NAME,
        )
        private val CODE_REGEX = Regex("^[a-z]{2,8}(-[a-z0-9]{2,8})?$")
        private val SHA256_REGEX = Regex("^[0-9a-f]{64}$")
        private val BUILT_IN_ORDER = listOf("en", "es")

        fun normalizeCode(raw: String?): String? {
            val cleaned = raw?.trim()?.lowercase(Locale.ROOT) ?: return null
            return cleaned.takeIf { CODE_REGEX.matches(it) }
        }
    }
}
