package com.package.name.keyboard.engine

import java.util.PriorityQueue

internal data class TrigramEntry(
    val w1: String,
    val w2: String,
    val w3: String,
    val count: Int,
)

internal class TrigramModel {
    private data class PrefixPair(
        val w1: String,
        val w2: String,
    )

    private data class TrigramKey(
        val w1: String,
        val w2: String,
        val w3: String,
    )

    private class TrigramTable(
        private val maxEntries: Int,
        private val maxPerPrefix: Int,
    ) {
        private val byPrefix: MutableMap<PrefixPair, LinkedHashMap<String, Int>> = HashMap(512)
        private val globalLru: LinkedHashMap<TrigramKey, Int> = LinkedHashMap(1024, 0.75f, true)

        fun insert(
            w1: String,
            w2: String,
            w3: String,
            count: Int,
            additive: Boolean,
        ) {
            val prefix = PrefixPair(w1, w2)
            val key = TrigramKey(w1, w2, w3)
            val inner = byPrefix.getOrPut(prefix) { LinkedHashMap(8, 0.75f, true) }
            val existing = inner[w3] ?: 0
            val newValue = if (additive) {
                (existing.toLong() + count.toLong()).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
            } else {
                maxOf(existing, count)
            }
            inner[w3] = newValue
            globalLru[key] = newValue

            if (inner.size > maxPerPrefix) {
                val iterator = inner.entries.iterator()
                if (iterator.hasNext()) {
                    val eldest = iterator.next()
                    iterator.remove()
                    globalLru.remove(TrigramKey(w1, w2, eldest.key))
                }
            }

            while (globalLru.size > maxEntries) {
                val iterator = globalLru.entries.iterator()
                if (!iterator.hasNext()) break
                val eldest = iterator.next().key
                iterator.remove()

                val eldestPrefix = PrefixPair(eldest.w1, eldest.w2)
                val innerMap = byPrefix[eldestPrefix]
                if (innerMap != null) {
                    innerMap.remove(eldest.w3)
                    if (innerMap.isEmpty()) {
                        byPrefix.remove(eldestPrefix)
                    }
                }
            }
        }

        fun getCount(w1: String, w2: String, w3: String): Int =
            byPrefix[PrefixPair(w1, w2)]?.get(w3) ?: 0

        fun getPrefixMap(prefix: PrefixPair): Map<String, Int>? = byPrefix[prefix]

        fun entries(): List<TrigramEntry> = globalLru.entries.map { (key, count) ->
            TrigramEntry(w1 = key.w1, w2 = key.w2, w3 = key.w3, count = count)
        }

        fun size(): Int = globalLru.size

        fun clear() {
            byPrefix.clear()
            globalLru.clear()
        }
    }

    private val lock = Any()
    private val staticTable = TrigramTable(
        maxEntries = MAX_ENTRIES,
        maxPerPrefix = MAX_STATIC_TRIGRAMS_PER_PREFIX,
    )
    private val learnedTable = TrigramTable(
        maxEntries = MAX_ENTRIES,
        maxPerPrefix = Int.MAX_VALUE,
    )

    fun addStatic(w1: String, w2: String, w3: String, count: Int = 1) {
        if (count <= 0 || w1.isBlank() || w2.isBlank() || w3.isBlank()) return
        if (w1.length > MAX_TOKEN_LENGTH || w2.length > MAX_TOKEN_LENGTH || w3.length > MAX_TOKEN_LENGTH) return
        synchronized(lock) {
            staticTable.insert(w1, w2, w3, count, additive = false)
        }
    }

    fun clearStatic() {
        synchronized(lock) {
            staticTable.clear()
        }
    }

    fun add(w1: String, w2: String, w3: String, count: Int = 1) {
        if (count <= 0 || w1.isBlank() || w2.isBlank() || w3.isBlank()) return
        if (w1.length > MAX_TOKEN_LENGTH || w2.length > MAX_TOKEN_LENGTH || w3.length > MAX_TOKEN_LENGTH) return
        synchronized(lock) {
            learnedTable.insert(w1, w2, w3, count, additive = true)
        }
    }

    fun scoreTransition(w1: String, w2: String, w3: String): Int {
        if (w1.isBlank() || w2.isBlank() || w3.isBlank()) return 0
        return synchronized(lock) {
            val learned = learnedTable.getCount(w1, w2, w3)
            val baseline = staticTable.getCount(w1, w2, w3)
            learned * USER_LEARNED_BOOST + baseline
        }
    }

    fun suggestThird(w1: String, w2: String, limit: Int): List<String> {
        if (w1.isBlank() || w2.isBlank() || limit <= 0) return emptyList()
        val prefix = PrefixPair(w1, w2)

        return synchronized(lock) {
            val learnedMap = learnedTable.getPrefixMap(prefix)
            val staticMap = staticTable.getPrefixMap(prefix)
            if (learnedMap.isNullOrEmpty() && staticMap.isNullOrEmpty()) return emptyList()

            val combined = HashMap<String, Int>((learnedMap?.size ?: 0) + (staticMap?.size ?: 0))
            staticMap?.forEach { (word, count) ->
                combined[word] = count
            }
            learnedMap?.forEach { (word, count) ->
                combined[word] = (combined[word] ?: 0) + count * USER_LEARNED_BOOST
            }

            val queue = PriorityQueue<Pair<String, Int>>(limit + 1) { a, b ->
                when {
                    a.second != b.second -> a.second - b.second
                    else -> b.first.compareTo(a.first)
                }
            }

            for ((w3, score) in combined) {
                val candidate = w3 to score
                if (queue.size < limit) {
                    queue.add(candidate)
                    continue
                }
                val weakest = queue.peek() ?: continue
                val isBetter =
                    candidate.second > weakest.second ||
                        (candidate.second == weakest.second && candidate.first < weakest.first)
                if (isBetter) {
                    queue.poll()
                    queue.add(candidate)
                }
            }

            val sorted = ArrayList<Pair<String, Int>>(queue.size)
            while (queue.isNotEmpty()) {
                val polled = queue.poll() ?: break
                sorted.add(polled)
            }
            sorted.asReversed().map { it.first }
        }
    }

    fun exportLearned(): List<TrigramEntry> {
        return synchronized(lock) {
            learnedTable.entries()
        }
    }

    fun importLearned(entries: List<TrigramEntry>, replace: Boolean): Int {
        var applied = 0
        synchronized(lock) {
            if (replace) {
                learnedTable.clear()
            }
            for (entry in entries) {
                val w1 = entry.w1.trim().lowercase()
                val w2 = entry.w2.trim().lowercase()
                val w3 = entry.w3.trim().lowercase()
                if (w1.isEmpty() || w2.isEmpty() || w3.isEmpty() || entry.count <= 0) continue
                if (w1.length > MAX_TOKEN_LENGTH || w2.length > MAX_TOKEN_LENGTH || w3.length > MAX_TOKEN_LENGTH) continue
                learnedTable.insert(w1, w2, w3, entry.count, additive = false)
                applied += 1
            }
        }
        return applied
    }

    fun learnedCount(): Int = synchronized(lock) { learnedTable.size() }

    fun staticCount(): Int = synchronized(lock) { staticTable.size() }

    fun clearLearned() {
        synchronized(lock) {
            learnedTable.clear()
        }
    }

    fun clear() {
        synchronized(lock) {
            staticTable.clear()
            learnedTable.clear()
        }
    }

    private companion object {
        private const val MAX_ENTRIES = 50_000
        private const val MAX_STATIC_TRIGRAMS_PER_PREFIX = 64
        private const val MAX_TOKEN_LENGTH = 30
        private const val USER_LEARNED_BOOST = 25
    }
}

internal class PhrasePredictionEngine(
    private val trigramModel: TrigramModel,
) {
    fun suggestPhrases(
        prevWord: String?,
        currentWord: String,
        limit: Int,
    ): List<String> {
        if (currentWord.isBlank() || limit <= 0) return emptyList()

        val out = ArrayList<String>(limit)
        val seen = HashSet<String>(limit * 2)

        if (!prevWord.isNullOrBlank()) {
            trigramModel.suggestThird(prevWord, currentWord, limit).forEach { tail ->
                val phrase = "$currentWord $tail"
                if (seen.add(phrase)) {
                    out.add(phrase)
                }
            }
        }

        for (tail in DEFAULT_TAILS) {
            if (out.size >= limit) break
            val phrase = "$currentWord $tail"
            if (seen.add(phrase)) {
                out.add(phrase)
            }
        }

        return out.take(limit)
    }

    private companion object {
        private val DEFAULT_TAILS = listOf("you", "this", "it")
    }
}
