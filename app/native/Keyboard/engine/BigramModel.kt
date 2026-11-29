package com.package.name.keyboard.engine

import java.util.PriorityQueue

class BigramModel {
    private data class BigramKey(
        val prev: String,
        val next: String,
    )

    private val lock = Any()
    private val data: MutableMap<String, LinkedHashMap<String, Int>> = HashMap()
    private val globalLru: LinkedHashMap<BigramKey, Int> = LinkedHashMap(16, 0.75f, true)
    private val prefixLru: LinkedHashMap<String, Unit> = LinkedHashMap(16, 0.75f, true)

    fun add(prev: String, next: String, count: Int = 1) {
        if (prev.isBlank() || next.isBlank() || count <= 0) return
        if (prev.length > MAX_TOKEN_LENGTH || next.length > MAX_TOKEN_LENGTH) return

        synchronized(lock) {
            val inner = data.getOrPut(prev) { LinkedHashMap(16, 0.75f, true) }
            prefixLru[prev] = Unit
            val newValue = (inner[next] ?: 0) + count
            inner[next] = newValue
            globalLru[BigramKey(prev, next)] = newValue

            if (inner.size > MAX_BIGRAMS_PER_PREFIX) {
                val iterator = inner.entries.iterator()
                if (iterator.hasNext()) {
                    val eldest = iterator.next()
                    iterator.remove()
                    globalLru.remove(BigramKey(prev, eldest.key))
                }
            }

            while (globalLru.size > MAX_TOTAL_BIGRAMS) {
                val iterator = globalLru.entries.iterator()
                if (!iterator.hasNext()) break
                val eldest = iterator.next()
                iterator.remove()

                val prevKey = eldest.key.prev
                val innerMap = data[prevKey]
                if (innerMap != null) {
                    innerMap.remove(eldest.key.next)
                    if (innerMap.isEmpty()) {
                        data.remove(prevKey)
                        prefixLru.remove(prevKey)
                    }
                }
            }

            if (prefixLru.size > MAX_PREFIXES) {
                val iterator = prefixLru.entries.iterator()
                if (iterator.hasNext()) {
                    val removedPrev = iterator.next().key
                    iterator.remove()
                    val removedInner = data.remove(removedPrev)
                    removedInner?.keys?.forEach { nextKey ->
                        globalLru.remove(BigramKey(removedPrev, nextKey))
                    }
                }
            }
        }
    }

    fun suggestNext(prev: String, limit: Int): List<String> {
        if (prev.isBlank()) return emptyList()
        val safeLimit = limit.coerceAtLeast(1)

        return synchronized(lock) {
            val map = data[prev] ?: return emptyList()
            val queue = PriorityQueue<Pair<String, Int>>(safeLimit + 1) { a, b ->
                when {
                    a.second != b.second -> a.second - b.second
                    else -> b.first.compareTo(a.first)
                }
            }

            for ((word, count) in map) {
                val candidate = word to count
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

    fun clear() {
        synchronized(lock) {
            data.clear()
            globalLru.clear()
            prefixLru.clear()
        }
    }

    private companion object {
        private const val MAX_TOTAL_BIGRAMS = 20_000
        private const val MAX_BIGRAMS_PER_PREFIX = 64
        private const val MAX_PREFIXES = 2_000
        private const val MAX_TOKEN_LENGTH = 30
    }
}
