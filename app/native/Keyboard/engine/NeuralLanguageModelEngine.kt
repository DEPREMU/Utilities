package com.package.name.keyboard.engine

import java.io.Closeable
import java.io.File
import java.io.FileInputStream
import java.nio.MappedByteBuffer
import java.nio.channels.FileChannel
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.locks.ReentrantReadWriteLock
import kotlin.concurrent.read
import kotlin.concurrent.write
import org.tensorflow.lite.Interpreter

internal data class NeuralLanguageModelState(
    val modelId: String,
    val modelFilePath: String,
    val vocabFilePath: String,
    val fileSizeBytes: Long,
    val sha256: String,
    val isLoaded: Boolean,
)

internal interface NeuralRuntimeAdapter : Closeable {
    fun predictTopK(
        contextIds: IntArray,
        maxCandidates: Int,
        shouldCancel: () -> Boolean = { false },
    ): List<Pair<Int, Double>>
}

internal class LiteRtRuntimeAdapter(
    private val mappedBuffer: MappedByteBuffer,
    private val vocabSize: Int,
) : NeuralRuntimeAdapter {
    private val rwLock = ReentrantReadWriteLock()

    @Volatile
    private var isClosed: Boolean = false

    private val interpreter: Interpreter = Interpreter(
        mappedBuffer,
        Interpreter.Options().apply { setNumThreads(2) },
    )

    override fun predictTopK(
        contextIds: IntArray,
        maxCandidates: Int,
        shouldCancel: () -> Boolean,
    ): List<Pair<Int, Double>> {
        if (vocabSize <= 2 || maxCandidates <= 0 || isClosed || shouldCancel()) return emptyList()
        return rwLock.read {
            if (isClosed || shouldCancel()) return@read emptyList()
            val input = Array(1) { IntArray(CONTEXT_WINDOW_SIZE) }
            for (i in 0 until CONTEXT_WINDOW_SIZE) {
                input[0][i] = contextIds.getOrElse(i) { PAD_ID }
            }
            val output = Array(1) { FloatArray(vocabSize) }
            runCatching {
                if (shouldCancel()) return@read emptyList()
                interpreter.run(input, output)
                val logits = output[0]
                logits.indices
                    .asSequence()
                    .filter { idx -> idx > UNK_ID }
                    .map { idx -> idx to logits[idx].toDouble() }
                    .sortedByDescending { it.second }
                    .take(maxCandidates)
                    .toList()
            }.getOrElse { emptyList() }
        }
    }

    override fun close() {
        rwLock.write {
            if (isClosed) return
            isClosed = true
            runCatching { interpreter.close() }
        }
    }

    companion object {
        const val CONTEXT_WINDOW_SIZE = 4
        const val PAD_ID = 0
        const val UNK_ID = 1
    }
}

internal class NeuralLanguageModelEngine(
    private val runtimeFactory: ((MappedByteBuffer, List<String>) -> NeuralRuntimeAdapter)? = null,
) {
    private val rwLock = ReentrantReadWriteLock()

    @Volatile
    var isLoaded: Boolean = false
        private set

    @Volatile
    var modelMemoryBytes: Long = 0L
        private set

    @Volatile
    var currentState: NeuralLanguageModelState? = null
        private set

    private var loadedModelDirPath: String? = null
    private var vocabTokens: List<String> = emptyList()
    private var tokenToId: Map<String, Int> = emptyMap()
    private var mappedBuffer: MappedByteBuffer? = null
    private var backingChannel: FileChannel? = null
    private var backingStream: FileInputStream? = null
    private var runtimeAdapter: NeuralRuntimeAdapter? = null
    internal var runtimeFactoryOverrideForTesting: ((MappedByteBuffer, List<String>) -> NeuralRuntimeAdapter)? = null

    fun isDirectoryLoaded(modelDirPath: String): Boolean {
        return rwLock.read {
            isLoaded && loadedModelDirPath == modelDirPath
        }
    }

    fun loadFromDirectory(
        modelDirPath: String,
        expectedSha256: String? = null,
        shouldCancel: () -> Boolean = { false },
    ): Boolean {
        if (shouldCancel()) return false
        val dir = File(modelDirPath)
        val modelFile = File(dir, MODEL_FILENAME)
        val vocabFile = File(dir, VOCAB_FILENAME)
        if (!modelFile.exists() || !modelFile.isFile || !vocabFile.exists() || !vocabFile.isFile) {
            if (!shouldCancel()) unload()
            return false
        }

        val sizeBytes = modelFile.length()
        if (sizeBytes !in 1L..MAX_MODEL_SIZE_BYTES) {
            if (!shouldCancel()) unload()
            return false
        }

        if (shouldCancel()) return false
        val actualSha256 = computeSha256(modelFile) ?: run {
            if (!shouldCancel()) unload()
            return false
        }
        if (!expectedSha256.isNullOrBlank() &&
            !actualSha256.equals(expectedSha256.trim(), ignoreCase = true)
        ) {
            if (!shouldCancel()) unload()
            return false
        }

        if (shouldCancel()) return false
        val parsedVocab = runCatching {
            vocabFile.readLines(Charsets.UTF_8).map { it.trim().lowercase(Locale.ROOT) }
        }.getOrElse {
            if (!shouldCancel()) unload()
            return false
        }
        if (parsedVocab.size <= 2) {
            if (!shouldCancel()) unload()
            return false
        }

        val vocabLookup = HashMap<String, Int>(parsedVocab.size * 2)
        parsedVocab.forEachIndexed { idx, token ->
            if (token.isNotEmpty() && !vocabLookup.containsKey(token)) {
                vocabLookup[token] = idx
            }
        }

        return rwLock.write {
            if (shouldCancel()) return@write false
            unloadLocked()
            val stream = runCatching { FileInputStream(modelFile) }.getOrNull() ?: return@write false
            val channel = stream.channel
            val mapped = runCatching {
                channel.map(FileChannel.MapMode.READ_ONLY, 0L, sizeBytes)
            }.getOrNull()
            if (mapped == null || shouldCancel()) {
                runCatching { channel.close() }
                runCatching { stream.close() }
                return@write false
            }

            val activeFactory = runtimeFactoryOverrideForTesting ?: runtimeFactory
            val adapter = try {
                if (activeFactory != null) {
                    activeFactory.invoke(mapped, parsedVocab)
                } else {
                    LiteRtRuntimeAdapter(mapped, parsedVocab.size)
                }
            } catch (_: Throwable) {
                runCatching { channel.close() }
                runCatching { stream.close() }
                return@write false
            }

            backingStream = stream
            backingChannel = channel
            mappedBuffer = mapped
            runtimeAdapter = adapter
            loadedModelDirPath = dir.absolutePath
            vocabTokens = parsedVocab
            tokenToId = vocabLookup
            modelMemoryBytes = sizeBytes
            isLoaded = true
            currentState = NeuralLanguageModelState(
                modelId = dir.name,
                modelFilePath = modelFile.absolutePath,
                vocabFilePath = vocabFile.absolutePath,
                fileSizeBytes = sizeBytes,
                sha256 = actualSha256,
                isLoaded = true,
            )
            true
        }
    }

    fun scoreNextWords(
        contextTokensLower: List<String>,
        maxCandidates: Int,
        shouldCancel: () -> Boolean = { false },
    ): List<Pair<String, Double>> {
        if (maxCandidates <= 0 || shouldCancel()) return emptyList()
        return rwLock.read {
            if (shouldCancel()) return@read emptyList()
            val adapter = runtimeAdapter
            if (!isLoaded || adapter == null) return@read emptyList()
            val vocab = vocabTokens
            val lookup = tokenToId

            val paddedIds = IntArray(LiteRtRuntimeAdapter.CONTEXT_WINDOW_SIZE) { LiteRtRuntimeAdapter.PAD_ID }
            val recent = contextTokensLower.takeLast(LiteRtRuntimeAdapter.CONTEXT_WINDOW_SIZE)
            val offset = LiteRtRuntimeAdapter.CONTEXT_WINDOW_SIZE - recent.size
            for (i in recent.indices) {
                val token = recent[i].trim().lowercase(Locale.ROOT)
                paddedIds[offset + i] = lookup[token] ?: LiteRtRuntimeAdapter.UNK_ID
            }

            val rawPredictions = runCatching {
                adapter.predictTopK(paddedIds, maxCandidates, shouldCancel)
            }.getOrElse { emptyList() }
            if (rawPredictions.isEmpty()) return@read emptyList()

            rawPredictions.mapNotNull { (tokenId, score) ->
                val word = vocab.getOrNull(tokenId) ?: return@mapNotNull null
                if (word.isEmpty() || word == "<pad>" || word == "<unk>") return@mapNotNull null
                word to score.coerceIn(0.0, 1.0)
            }
        }
    }

    fun unload() {
        rwLock.write {
            unloadLocked()
        }
    }

    private fun unloadLocked() {
        isLoaded = false
        val adapterToClose = runtimeAdapter
        runtimeAdapter = null
        loadedModelDirPath = null
        runCatching { adapterToClose?.close() }
        mappedBuffer = null
        runCatching { backingChannel?.close() }
        backingChannel = null
        runCatching { backingStream?.close() }
        backingStream = null
        vocabTokens = emptyList()
        tokenToId = emptyMap()
        modelMemoryBytes = 0L
        currentState = currentState?.copy(isLoaded = false)
    }

    private fun computeSha256(file: File): String? {
        return runCatching {
            val digest = MessageDigest.getInstance("SHA-256")
            file.inputStream().use { input ->
                val buf = ByteArray(8192)
                var read: Int
                while (input.read(buf).also { read = it } != -1) {
                    digest.update(buf, 0, read)
                }
            }
            digest.digest().joinToString("") { "%02x".format(it) }
        }.getOrNull()
    }

    companion object {
        const val MAX_MODEL_SIZE_BYTES = 5L * 1024L * 1024L
        const val MODEL_FILENAME = "neural.tflite"
        const val VOCAB_FILENAME = "neural_vocab.txt"
    }
}
