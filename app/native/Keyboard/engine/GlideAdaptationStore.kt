package com.package.name.keyboard.engine

import java.io.File
import java.util.Locale
import org.json.JSONArray
import org.json.JSONObject

internal data class GlideAdaptationEntry(
    val trajectoryKey: String,
    val chosenWordLower: String,
    val selectionCount: Int,
    val lastUpdatedMs: Long,
)

internal class GlideAdaptationStore(
    private val filesDir: File,
    private val isLearningAllowed: () -> Boolean,
    private val clockMs: () -> Long = { System.currentTimeMillis() },
) {
    private val lock = Any()
    private val entries = LinkedHashMap<Pair<String, String>, GlideAdaptationEntry>(64, 0.75f, true)
    private var isLoaded: Boolean = false

    fun recordAlternativeSelection(
        firstChar: Char,
        lastChar: Char,
        anchorCount: Int,
        chosenWordLower: String,
    ) {
        if (!isLearningAllowed()) return
        val normalizedWord = chosenWordLower.trim().lowercase(Locale.ROOT)
        if (normalizedWord.length < 2) return

        val key = buildTrajectoryKey(firstChar, lastChar, anchorCount, normalizedWord.length)
        val mapKey = key to normalizedWord
        val now = clockMs()

        synchronized(lock) {
            ensureLoadedLocked()
            val existing = entries[mapKey]
            val nextCount = ((existing?.selectionCount ?: 0) + 1).coerceAtMost(MAX_SELECTION_COUNT)
            entries[mapKey] = GlideAdaptationEntry(
                trajectoryKey = key,
                chosenWordLower = normalizedWord,
                selectionCount = nextCount,
                lastUpdatedMs = now,
            )
            trimToCapacityLocked()
            persistLocked()
        }
    }

    fun getAdaptationBoost(
        firstChar: Char,
        lastChar: Char,
        anchorCount: Int,
        candidateLower: String,
    ): Double {
        if (!isLearningAllowed()) return 0.0
        val normalized = candidateLower.trim().lowercase(Locale.ROOT)
        if (normalized.length < 2) return 0.0
        val key = buildTrajectoryKey(firstChar, lastChar, anchorCount, normalized.length)

        return synchronized(lock) {
            ensureLoadedLocked()
            val entry = entries[key to normalized] ?: return@synchronized 0.0
            (entry.selectionCount.toDouble() * BOOST_PER_SELECTION).coerceAtMost(MAX_ADAPTATION_BOOST)
        }
    }

    fun entryCount(): Int {
        return synchronized(lock) {
            ensureLoadedLocked()
            entries.size
        }
    }

    fun clear() {
        synchronized(lock) {
            entries.clear()
            isLoaded = true
            runCatching { storageFile().delete() }
        }
    }

    private fun ensureLoadedLocked() {
        if (isLoaded) return
        isLoaded = true
        val file = storageFile()
        if (!file.exists() || !file.isFile) return
        runCatching {
            val array = JSONArray(file.readText(Charsets.UTF_8))
            for (i in 0 until array.length()) {
                val obj = array.optJSONObject(i) ?: continue
                val tKey = obj.optString("trajectoryKey").trim()
                val word = obj.optString("chosenWordLower").trim().lowercase(Locale.ROOT)
                val count = obj.optInt("selectionCount", 0)
                val updated = obj.optLong("lastUpdatedMs", 0L)
                if (tKey.isNotEmpty() && word.isNotEmpty() && count > 0) {
                    entries[tKey to word] = GlideAdaptationEntry(
                        trajectoryKey = tKey,
                        chosenWordLower = word,
                        selectionCount = count.coerceAtMost(MAX_SELECTION_COUNT),
                        lastUpdatedMs = updated,
                    )
                }
            }
            trimToCapacityLocked()
        }
    }

    private fun trimToCapacityLocked() {
        val iterator = entries.entries.iterator()
        while (entries.size > MAX_ENTRIES && iterator.hasNext()) {
            iterator.next()
            iterator.remove()
        }
    }

    private fun persistLocked() {
        runCatching {
            if (!filesDir.exists()) filesDir.mkdirs()
            val array = JSONArray()
            for (entry in entries.values) {
                array.put(
                    JSONObject().apply {
                        put("trajectoryKey", entry.trajectoryKey)
                        put("chosenWordLower", entry.chosenWordLower)
                        put("selectionCount", entry.selectionCount)
                        put("lastUpdatedMs", entry.lastUpdatedMs)
                    },
                )
            }
            storageFile().writeText(array.toString(), Charsets.UTF_8)
        }
    }

    private fun storageFile(): File = File(filesDir, STORE_FILENAME)

    private fun buildTrajectoryKey(
        firstChar: Char,
        lastChar: Char,
        anchorCount: Int,
        wordLength: Int,
    ): String {
        val anchorBucket = (anchorCount.coerceAtLeast(1) / 2)
        val lenBucket = (wordLength.coerceAtLeast(1) / 2)
        return "${firstChar.lowercaseChar()}${lastChar.lowercaseChar()}:$anchorBucket:$lenBucket"
    }

    companion object {
        private const val STORE_FILENAME = "keyboard_glide_adapt.json"
        private const val MAX_ENTRIES = 2_000
        private const val MAX_SELECTION_COUNT = 20
        private const val BOOST_PER_SELECTION = 0.04
        private const val MAX_ADAPTATION_BOOST = 0.18
    }
}
