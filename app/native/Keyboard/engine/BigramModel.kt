package com.package.name.keyboard.engine

import java.util.PriorityQueue

data class BigramEntry(
    val prev: String,
    val next: String,
    val count: Int,
)

class BigramModel {
    private data class BigramKey(
        val prev: String,
        val next: String,
    )

    private class BigramTable(
        private val maxPerPrefix: Int,
        private val maxTotal: Int,
        private val maxPrefixes: Int,
    ) {
        private val byPrefix: MutableMap<String, LinkedHashMap<String, Int>> = HashMap()
        private val globalLru: LinkedHashMap<BigramKey, Int> = LinkedHashMap(16, 0.75f, true)
        private val prefixLru: LinkedHashMap<String, Unit> = LinkedHashMap(16, 0.75f, true)

        fun insert(prev: String, next: String, count: Int, additive: Boolean) {
            val inner = byPrefix.getOrPut(prev) { LinkedHashMap(16, 0.75f, true) }
            prefixLru[prev] = Unit
            val existing = inner[next] ?: 0
            val newValue = if (additive) {
                (existing.toLong() + count.toLong()).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
            } else {
                maxOf(existing, count)
            }
            inner[next] = newValue
            globalLru[BigramKey(prev, next)] = newValue

            if (inner.size > maxPerPrefix) {
                val iterator = inner.entries.iterator()
                if (iterator.hasNext()) {
                    val eldest = iterator.next()
                    iterator.remove()
                    globalLru.remove(BigramKey(prev, eldest.key))
                }
            }

            while (globalLru.size > maxTotal) {
                val iterator = globalLru.entries.iterator()
                if (!iterator.hasNext()) break
                val eldest = iterator.next()
                iterator.remove()

                val prevKey = eldest.key.prev
                val innerMap = byPrefix[prevKey]
                if (innerMap != null) {
                    innerMap.remove(eldest.key.next)
                    if (innerMap.isEmpty()) {
                        byPrefix.remove(prevKey)
                        prefixLru.remove(prevKey)
                    }
                }
            }

            if (prefixLru.size > maxPrefixes) {
                val iterator = prefixLru.entries.iterator()
                if (iterator.hasNext()) {
                    val removedPrev = iterator.next().key
                    iterator.remove()
                    val removedInner = byPrefix.remove(removedPrev)
                    removedInner?.keys?.forEach { nextKey ->
                        globalLru.remove(BigramKey(removedPrev, nextKey))
                    }
                }
            }
        }

        fun getCount(prev: String, next: String): Int = byPrefix[prev]?.get(next) ?: 0

        fun getPrefixMap(prev: String): Map<String, Int>? = byPrefix[prev]

        fun entries(): List<BigramEntry> = globalLru.entries.map { (key, count) ->
            BigramEntry(prev = key.prev, next = key.next, count = count)
        }

        fun size(): Int = globalLru.size

        fun clear() {
            byPrefix.clear()
            globalLru.clear()
            prefixLru.clear()
        }
    }

    private val lock = Any()
    private val staticTable = BigramTable(
        maxPerPrefix = MAX_BIGRAMS_PER_PREFIX,
        maxTotal = MAX_STATIC_BIGRAMS,
        maxPrefixes = Int.MAX_VALUE,
    )
    private val learnedTable = BigramTable(
        maxPerPrefix = MAX_BIGRAMS_PER_PREFIX,
        maxTotal = MAX_TOTAL_BIGRAMS,
        maxPrefixes = MAX_PREFIXES,
    )

    fun addStatic(prev: String, next: String, count: Int = 1) {
        if (prev.isBlank() || next.isBlank() || count <= 0) return
        if (prev.length > MAX_TOKEN_LENGTH || next.length > MAX_TOKEN_LENGTH) return

        synchronized(lock) {
            staticTable.insert(prev, next, count, additive = false)
        }
    }

    fun clearStatic() {
        synchronized(lock) {
            staticTable.clear()
        }
    }

    fun add(prev: String, next: String, count: Int = 1) {
        if (prev.isBlank() || next.isBlank() || count <= 0) return
        if (prev.length > MAX_TOKEN_LENGTH || next.length > MAX_TOKEN_LENGTH) return

        synchronized(lock) {
            learnedTable.insert(prev, next, count, additive = true)
        }
    }

    fun scoreTransition(prev: String, next: String): Int {
        if (prev.isBlank() || next.isBlank()) return 0
        return synchronized(lock) {
            val learned = learnedTable.getCount(prev, next)
            val baseline = staticTable.getCount(prev, next)
            learned * USER_LEARNED_BOOST + baseline
        }
    }

    fun suggestNext(prev: String, limit: Int): List<String> {
        if (prev.isBlank()) return emptyList()
        val safeLimit = limit.coerceAtLeast(1)

        return synchronized(lock) {
            val learnedMap = learnedTable.getPrefixMap(prev)
            val staticMap = staticTable.getPrefixMap(prev)
            if (learnedMap.isNullOrEmpty() && staticMap.isNullOrEmpty()) return emptyList()

            val combined = HashMap<String, Int>((learnedMap?.size ?: 0) + (staticMap?.size ?: 0))
            staticMap?.forEach { (word, count) ->
                combined[word] = count
            }
            learnedMap?.forEach { (word, count) ->
                combined[word] = (combined[word] ?: 0) + count * USER_LEARNED_BOOST
            }

            val queue = PriorityQueue<Pair<String, Int>>(safeLimit + 1) { a, b ->
                when {
                    a.second != b.second -> a.second - b.second
                    else -> b.first.compareTo(a.first)
                }
            }

            for ((word, score) in combined) {
                val candidate = word to score
                if (queue.size < safeLimit) {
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

            if (queue.isEmpty()) return emptyList()

            val sorted = ArrayList<Pair<String, Int>>(queue.size)
            while (queue.isNotEmpty()) {
                val polled = queue.poll() ?: break
                sorted.add(polled)
            }

            val out = ArrayList<String>(sorted.size)
            for (i in sorted.lastIndex downTo 0) {
                out.add(sorted[i].first)
            }
            out
        }
    }

    fun exportLearned(): List<BigramEntry> {
        return synchronized(lock) {
            learnedTable.entries()
        }
    }

    fun importLearned(entries: List<BigramEntry>, replace: Boolean): Int {
        var applied = 0
        synchronized(lock) {
            if (replace) {
                learnedTable.clear()
            }
            for (entry in entries) {
                val p = entry.prev.trim().lowercase()
                val n = entry.next.trim().lowercase()
                if (p.isEmpty() || n.isEmpty() || entry.count <= 0) continue
                if (p.length > MAX_TOKEN_LENGTH || n.length > MAX_TOKEN_LENGTH) continue
                learnedTable.insert(p, n, entry.count, additive = false)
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
        private const val MAX_TOTAL_BIGRAMS = 20_000
        private const val MAX_STATIC_BIGRAMS = 50_000
        private const val MAX_BIGRAMS_PER_PREFIX = 64
        private const val MAX_PREFIXES = 2_000
        private const val MAX_TOKEN_LENGTH = 30
        private const val USER_LEARNED_BOOST = 25
    }
}
