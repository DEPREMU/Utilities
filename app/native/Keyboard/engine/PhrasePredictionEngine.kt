package com.package.name.keyboard.engine

import java.util.PriorityQueue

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

    private val lock = Any()
    private val byPrefix: MutableMap<PrefixPair, LinkedHashMap<String, Int>> = HashMap(512)
    private val globalLru: LinkedHashMap<TrigramKey, Int> = LinkedHashMap(1024, 0.75f, true)

    fun add(w1: String, w2: String, w3: String, count: Int = 1) {
        if (count <= 0 || w1.isBlank() || w2.isBlank() || w3.isBlank()) return
        val prefix = PrefixPair(w1, w2)
        val key = TrigramKey(w1, w2, w3)

        synchronized(lock) {
            val inner = byPrefix.getOrPut(prefix) { LinkedHashMap(8, 0.75f, true) }
            val newValue = (inner[w3] ?: 0) + count
            inner[w3] = newValue
            globalLru[key] = newValue

            while (globalLru.size > MAX_ENTRIES) {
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
    }

    fun suggestThird(w1: String, w2: String, limit: Int): List<String> {
        if (w1.isBlank() || w2.isBlank() || limit <= 0) return emptyList()
        val prefix = PrefixPair(w1, w2)

        return synchronized(lock) {
            val candidates = byPrefix[prefix] ?: return emptyList()
            val queue = PriorityQueue<Pair<String, Int>>(limit + 1) { a, b ->
                when {
                    a.second != b.second -> a.second - b.second
                    else -> b.first.compareTo(a.first)
                }
            }

            for ((w3, count) in candidates) {
                val candidate = w3 to count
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

    fun clear() {
        synchronized(lock) {
            byPrefix.clear()
            globalLru.clear()
        }
    }

    private companion object {
        private const val MAX_ENTRIES = 50_000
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
