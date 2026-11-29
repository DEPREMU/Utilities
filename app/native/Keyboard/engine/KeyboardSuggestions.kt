package com.package.name.keyboard.engine

import java.util.Locale
import java.util.PriorityQueue
import kotlin.math.abs
import kotlin.math.ln

internal class SuggestionEngine(
    private var maxSuggestions: Int,
) {
    private companion object {
        private const val ALPHABET_SIZE = 26
        private const val ASCII_A = 'a'.code
        private const val MAX_WORDS_SNAPSHOT = 150_000
        private const val MAX_NODES_SNAPSHOT = 1_500_000
        private const val MAX_TOKEN_LENGTH = 40
        private const val MAX_SUGGEST_QUEUE = 20_000
        private const val HIGH_CONFIDENCE_EARLY_EXIT_SCORE = 0.985
    }

    internal data class TrieNode(
        val childrenBasic: IntArray = IntArray(ALPHABET_SIZE) { -1 },
        var childrenExtra: HashMap<Char, Int>? = null,
        var isTerminal: Boolean = false,
        var original: String? = null,
        var frequency: Int = 0,
    )

    internal data class Snapshot(
        val nodes: List<TrieNode>,
        val maxWordLength: Int,
    )

    @Volatile
    private var snapshot: Snapshot = Snapshot(listOf(TrieNode()), 0)
    private val rowBufferPool = ThreadLocal<RowBufferPool>()

    private class RowBufferPool(
        var rows: Int,
        var cols: Int,
        var buffers: Array<IntArray>,
    )

    fun applySnapshot(newSnapshot: Snapshot) {
        snapshot = newSnapshot
    }

    fun clear() {
        snapshot = Snapshot(listOf(TrieNode()), 0)
        rowBufferPool.remove()
    }

    fun buildSnapshot(words: Sequence<String>): Snapshot {
        val iterator = words.iterator()
        if (!iterator.hasNext()) return Snapshot(listOf(TrieNode()), 0)

        val nodes = ArrayList<TrieNode>(1024)
        nodes.add(TrieNode())
        var nodeCount = 1
        var wordCount = 0
        var maxWordLength = 0

        while (iterator.hasNext()) {
            val normalized = iterator.next().trim()
            if (normalized.isEmpty()) continue

            val (token, freq) = parseWordWithFrequency(normalized)
            if (token.isEmpty() || token.length > MAX_TOKEN_LENGTH) continue

            val lower = token.lowercase(Locale.ROOT)
            val firstNonLetterIndex = lower.indexOfFirst { !it.isLetter() }
            val usableLower = if (firstNonLetterIndex == -1) {
                lower
            } else {
                lower.substring(0, firstNonLetterIndex)
            }
            if (usableLower.isEmpty()) continue

            if (usableLower.length > maxWordLength) {
                maxWordLength = usableLower.length
            }

            var nodeIndex = 0
            for (c in usableLower) {
                val childIndex = getChildIndex(nodes[nodeIndex], c)
                if (childIndex >= 0) {
                    nodeIndex = childIndex
                } else {
                    if (nodeCount >= MAX_NODES_SNAPSHOT) {
                        return Snapshot(nodes = nodes, maxWordLength = maxWordLength)
                    }
                    val newIndex = nodes.size
                    nodes.add(TrieNode())
                    nodeCount += 1
                    setChildIndex(nodes[nodeIndex], c, newIndex)
                    nodeIndex = newIndex
                }
            }

            val node = nodes[nodeIndex]
            node.isTerminal = true
            val existingOriginal = node.original
            if (freq > node.frequency || existingOriginal == null) {
                node.frequency = freq
                node.original = token
            } else if (freq == node.frequency && token < existingOriginal) {
                node.original = token
            }

            wordCount += 1
            if (wordCount >= MAX_WORDS_SNAPSHOT) break
        }

        return Snapshot(nodes = nodes, maxWordLength = maxWordLength)
    }

    fun contains(wordLower: String): Boolean {
        if (wordLower.isEmpty()) return false
        val current = snapshot
        var nodeIndex = 0
        for (c in wordLower) {
            val nextIndex = getChildIndex(current.nodes[nodeIndex], c)
            if (nextIndex < 0) return false
            nodeIndex = nextIndex
        }
        return current.nodes[nodeIndex].isTerminal
    }

    fun bestFuzzyMatch(wordLower: String, similarityThreshold: Double): String? {
        if (wordLower.isEmpty()) return null
        val current = snapshot
        val nodes = current.nodes
        val maxWordLength = current.maxWordLength
        if (maxWordLength == 0) return null

        val len = wordLower.length
        val maxDistance = maxDistanceForLength(len, similarityThreshold)
        val rowBuffers = obtainRowBuffers(maxWordLength + 1, len + 1)
        initFirstRow(rowBuffers[0], len)

        var bestScore = similarityThreshold
        var bestDistance = Int.MAX_VALUE
        var bestPrefix = -1
        var bestOriginal: String? = null

        fun dfs(nodeIndex: Int, depth: Int, prevRow: IntArray, prefixLen: Int) {
            val node = nodes[nodeIndex]
            if (node.isTerminal) {
                val dist = prevRow[len]
                if (dist <= maxDistance) {
                    val score = computeFuzzyScore(
                        inputLen = len,
                        distance = dist,
                        candidateLen = depth,
                        prefixLen = prefixLen,
                        lengthPenaltyWeight = 0.08,
                        substitutionBonus = if (dist == 1 && depth == len) 0.04 else 0.0,
                    )
                    if (score > bestScore || (score == bestScore && (dist < bestDistance || prefixLen > bestPrefix))) {
                        bestScore = score
                        bestDistance = dist
                        bestPrefix = prefixLen
                        bestOriginal = node.original
                        if (score >= HIGH_CONFIDENCE_EARLY_EXIT_SCORE) {
                            return
                        }
                    }
                }
            }

            if (depth >= maxWordLength) return
            val nextDepth = depth + 1
            if (nextDepth > len + maxDistance) return

            val currRow = rowBuffers[nextDepth]
            forEachChild(node) { char, childIndex ->
                val rowMin = stepLevenshteinRow(wordLower, len, char, nextDepth, prevRow, currRow)
                if (rowMin <= maxDistance) {
                    val nextPrefixLen =
                        if (prefixLen == depth && depth < len && wordLower[depth] == char) {
                            prefixLen + 1
                        } else {
                            prefixLen
                        }
                    dfs(childIndex, nextDepth, currRow, nextPrefixLen)
                }
            }
        }

        dfs(0, 0, rowBuffers[0], 0)
        return bestOriginal
    }

    fun search(prefixLower: String): List<String> {
        if (prefixLower.isEmpty()) return emptyList()
        val current = snapshot
        val nodes = current.nodes
        var nodeIndex = 0
        for (c in prefixLower) {
            val nextIndex = getChildIndex(nodes[nodeIndex], c)
            if (nextIndex < 0) return emptyList()
            nodeIndex = nextIndex
        }

        val results = ArrayList<String>()
        fun dfsSearch(currentIndex: Int) {
            val node = nodes[currentIndex]
            if (node.isTerminal) {
                node.original?.let { results.add(it) }
            }
            forEachChild(node) { _, childIndex ->
                dfsSearch(childIndex)
            }
        }

        dfsSearch(nodeIndex)
        return results
    }

    fun suggest(prefixLower: String, shouldCancel: () -> Boolean = { false }): List<String> {
        if (prefixLower.isEmpty()) return emptyList()

        val exact = suggestExact(prefixLower, shouldCancel)
        if (exact.size >= maxSuggestions) return exact

        val outSet = LinkedHashSet<String>(maxSuggestions)
        outSet.addAll(exact)

        val remaining = (maxSuggestions - outSet.size).coerceAtLeast(0)
        if (remaining > 0) {
            outSet.addAll(fuzzySuggest(prefixLower, remaining, shouldCancel, outSet))
        }

        return ArrayList(outSet)
    }

    private fun suggestExact(prefixLower: String, shouldCancel: () -> Boolean): List<String> {
        val current = snapshot
        val nodes = current.nodes
        var nodeIndex = 0
        for (c in prefixLower) {
            val nextIndex = getChildIndex(nodes[nodeIndex], c)
            if (nextIndex < 0) return emptyList()
            nodeIndex = nextIndex
        }

        data class SuggestState(
            val nodeIndex: Int,
            val wordLower: String,
            val depth: Int,
        )

        val comparator = compareByDescending<SuggestState> { nodes[it.nodeIndex].frequency }
            .thenBy { it.depth }
            .thenBy { it.wordLower }
        val queue = PriorityQueue(comparator)
        queue.add(SuggestState(nodeIndex, prefixLower, prefixLower.length))

        val tryOffer: (Int, Char, SuggestState) -> Unit = { childIndex, key, state ->
            if (queue.size < MAX_SUGGEST_QUEUE) {
                queue.add(SuggestState(childIndex, state.wordLower + key, state.depth + 1))
            }
        }

        val out = ArrayList<String>(maxSuggestions)
        while (queue.isNotEmpty() && out.size < maxSuggestions) {
            if (shouldCancel()) return out
            val state = queue.poll() ?: continue
            val node = nodes[state.nodeIndex]
            if (node.isTerminal) {
                node.original?.let { out.add(it) }
                if (out.size >= maxSuggestions) break
            }

            val extras = node.childrenExtra
            if (extras.isNullOrEmpty()) {
                for (i in 0 until ALPHABET_SIZE) {
                    val child = node.childrenBasic[i]
                    if (child >= 0) {
                        tryOffer(child, (ASCII_A + i).toChar(), state)
                    }
                }
            } else {
                val extraKeys = extras.keys.sorted()
                var extraIndex = 0
                for (i in 0 until ALPHABET_SIZE) {
                    val basicChar = (ASCII_A + i).toChar()
                    while (extraIndex < extraKeys.size && extraKeys[extraIndex] < basicChar) {
                        val key = extraKeys[extraIndex]
                        val child = getChildIndex(node, key)
                        if (child >= 0) tryOffer(child, key, state)
                        extraIndex += 1
                    }
                    val child = node.childrenBasic[i]
                    if (child >= 0) tryOffer(child, basicChar, state)
                }
                while (extraIndex < extraKeys.size) {
                    val key = extraKeys[extraIndex]
                    val child = getChildIndex(node, key)
                    if (child >= 0) tryOffer(child, key, state)
                    extraIndex += 1
                }
            }
        }

        return out
    }

    private data class FuzzyCandidate(
        val word: String,
        val score: Double,
        val distance: Int,
        val frequency: Int,
        val prefixLen: Int,
    )

    private fun fuzzySuggest(
        inputLower: String,
        maxNeeded: Int,
        shouldCancel: () -> Boolean,
        exclude: Set<String>,
    ): List<String> {
        if (inputLower.isEmpty() || maxNeeded <= 0) return emptyList()
        val current = snapshot
        val nodes = current.nodes
        val maxWordLength = current.maxWordLength
        if (maxWordLength == 0) return emptyList()

        val len = inputLower.length
        val similarityThreshold = fuzzySimilarityThreshold(len)
        val maxDistance = maxDistanceForLength(len, similarityThreshold)
        val rowBuffers = obtainRowBuffers(maxWordLength + 1, len + 1)
        initFirstRow(rowBuffers[0], len)

        val maxQueue = (maxNeeded * 8 + 12).coerceAtMost(MAX_SUGGEST_QUEUE)
        val bestByWord = HashMap<String, FuzzyCandidate>(maxQueue)
        val heap = PriorityQueue<FuzzyCandidate>(
            compareBy<FuzzyCandidate> { it.score }
                .thenByDescending { it.distance }
                .thenBy { it.word },
        )

        fun pollValid(): FuzzyCandidate? {
            while (heap.isNotEmpty()) {
                val top = heap.peek() ?: return null
                if (bestByWord[top.word] == top) return top
                heap.poll()
            }
            return null
        }

        fun trimHeapToMaxQueue() {
            while (heap.size > maxQueue) {
                val weakest = pollValid() ?: break
                heap.poll()
                if (bestByWord[weakest.word] == weakest) {
                    bestByWord.remove(weakest.word)
                }
            }
        }

        fun offerCandidate(candidate: FuzzyCandidate) {
            val existing = bestByWord[candidate.word]
            if (existing != null && existing.score >= candidate.score) return
            bestByWord[candidate.word] = candidate
            heap.add(candidate)
            trimHeapToMaxQueue()
        }

        fun dfs(nodeIndex: Int, depth: Int, prevRow: IntArray, prefixLen: Int) {
            if (shouldCancel()) return
            val node = nodes[nodeIndex]
            if (node.isTerminal) {
                val dist = prevRow[len]
                if (dist <= maxDistance) {
                    val original = node.original
                    if (!original.isNullOrEmpty() && !exclude.contains(original)) {
                        val freqBonus = ln((node.frequency + 1).toDouble())
                            .div(12.0)
                            .coerceAtMost(0.08)
                        val score = computeFuzzyScore(
                            inputLen = len,
                            distance = dist,
                            candidateLen = depth,
                            prefixLen = prefixLen,
                            lengthPenaltyWeight = 0.12,
                            freqBonus = freqBonus,
                        )
                        offerCandidate(
                            FuzzyCandidate(
                                word = original,
                                score = score,
                                distance = dist,
                                frequency = node.frequency,
                                prefixLen = prefixLen,
                            ),
                        )
                    }
                }
            }

            if (depth >= maxWordLength) return
            val nextDepth = depth + 1
            if (nextDepth > len + maxDistance) return

            val currRow = rowBuffers[nextDepth]
            forEachChild(node) { char, childIndex ->
                val rowMin = stepLevenshteinRow(inputLower, len, char, nextDepth, prevRow, currRow)
                if (rowMin <= maxDistance) {
                    val nextPrefixLen =
                        if (prefixLen == depth && depth < len && inputLower[depth] == char) {
                            prefixLen + 1
                        } else {
                            prefixLen
                        }
                    dfs(childIndex, nextDepth, currRow, nextPrefixLen)
                }
            }
        }

        dfs(0, 0, rowBuffers[0], 0)

        if (bestByWord.isEmpty()) return emptyList()
        val highScoreThreshold = fuzzyHighScoreThreshold(len)
        val candidates = bestByWord.values.toList().sortedWith(
            compareByDescending<FuzzyCandidate> { it.score >= highScoreThreshold }
                .thenByDescending { it.score }
                .thenBy { it.distance }
                .thenByDescending { it.frequency }
                .thenBy { it.word },
        )

        return candidates.take(maxNeeded).map { it.word }
    }

    private fun initFirstRow(firstRow: IntArray, len: Int) {
        for (i in 0..len) {
            firstRow[i] = i
        }
    }

    private fun stepLevenshteinRow(
        targetLower: String,
        targetLen: Int,
        char: Char,
        nextDepth: Int,
        prevRow: IntArray,
        currRow: IntArray,
    ): Int {
        currRow[0] = nextDepth
        var rowMin = nextDepth
        for (i in 1..targetLen) {
            val cost = if (targetLower[i - 1] == char) 0 else 1
            val value = minOf(
                prevRow[i] + 1,
                currRow[i - 1] + 1,
                prevRow[i - 1] + cost,
            )
            currRow[i] = value
            if (value < rowMin) rowMin = value
        }
        return rowMin
    }

    private fun computeFuzzyScore(
        inputLen: Int,
        distance: Int,
        candidateLen: Int,
        prefixLen: Int,
        lengthPenaltyWeight: Double,
        substitutionBonus: Double = 0.0,
        freqBonus: Double = 0.0,
    ): Double {
        val denom = maxOf(inputLen, candidateLen)
        val invDenom = 1.0 / denom.toDouble()
        val baseScore = (denom - distance).toDouble() * invDenom
        val prefixBonus = prefixLen.toDouble() * invDenom * 0.12
        val lengthPenalty = abs(inputLen - candidateLen).toDouble() * invDenom * lengthPenaltyWeight
        val isPrefixShape =
            (candidateLen <= inputLen && prefixLen == candidateLen) ||
                (candidateLen >= inputLen && prefixLen >= inputLen)
        val shapeBonus = if (isPrefixShape) 0.06 else 0.0
        return baseScore + prefixBonus + shapeBonus + substitutionBonus - lengthPenalty + freqBonus
    }

    private fun getChildIndex(node: TrieNode, ch: Char): Int {
        val lower = ch.lowercaseChar()
        val idx = lower.code - ASCII_A
        if (idx in 0 until ALPHABET_SIZE) {
            return node.childrenBasic[idx]
        }
        return node.childrenExtra?.get(lower) ?: -1
    }

    private fun setChildIndex(node: TrieNode, ch: Char, index: Int) {
        val lower = ch.lowercaseChar()
        val idx = lower.code - ASCII_A
        if (idx in 0 until ALPHABET_SIZE) {
            node.childrenBasic[idx] = index
            return
        }
        val map = node.childrenExtra ?: HashMap<Char, Int>(4).also { node.childrenExtra = it }
        map[lower] = index
    }

    private inline fun forEachChild(node: TrieNode, action: (Char, Int) -> Unit) {
        for (i in 0 until ALPHABET_SIZE) {
            val childIndex = node.childrenBasic[i]
            if (childIndex >= 0) {
                action((ASCII_A + i).toChar(), childIndex)
            }
        }
        node.childrenExtra?.forEach { (char, index) -> action(char, index) }
    }

    private fun parseWordWithFrequency(raw: String): Pair<String, Int> {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return "" to 0

        var end = trimmed.length - 1
        while (end >= 0 && trimmed[end].isWhitespace()) end -= 1
        if (end <= 0) return trimmed to 1

        var start = end
        while (start >= 0 && !trimmed[start].isWhitespace()) start -= 1
        if (start <= 0) return trimmed to 1

        val freq = trimmed.substring(start + 1, end + 1).toIntOrNull() ?: return trimmed to 1
        val word = trimmed.substring(0, start).trim()
        return if (word.isEmpty()) trimmed to 1 else word to freq.coerceAtLeast(1)
    }

    private fun obtainRowBuffers(
        requiredRows: Int,
        requiredCols: Int,
    ): Array<IntArray> {
        val existing = rowBufferPool.get()
        if (existing != null && existing.rows >= requiredRows && existing.cols >= requiredCols) {
            return existing.buffers
        }

        val buffers = Array(requiredRows) { IntArray(requiredCols) }
        rowBufferPool.set(RowBufferPool(requiredRows, requiredCols, buffers))
        return buffers
    }

    fun updateMaxSuggestions(newMax: Int) {
        maxSuggestions = newMax.coerceAtLeast(1)
    }

    private fun maxDistanceForLength(len: Int, similarityThreshold: Double): Int {
        val base = ((1.0 - similarityThreshold) * len).toInt().coerceAtLeast(1)
        val cap = when {
            len <= 3 -> 1
            len <= 6 -> 2
            else -> (len / 3).coerceAtLeast(2)
        }
        return base.coerceAtMost(cap)
    }

    private fun fuzzySimilarityThreshold(len: Int): Double {
        return when {
            len <= 3 -> 0.66
            len <= 5 -> 0.70
            len <= 8 -> 0.74
            else -> 0.78
        }
    }

    private fun fuzzyHighScoreThreshold(len: Int): Double {
        return when {
            len <= 3 -> 0.74
            len <= 5 -> 0.78
            len <= 8 -> 0.82
            else -> 0.86
        }
    }
}
