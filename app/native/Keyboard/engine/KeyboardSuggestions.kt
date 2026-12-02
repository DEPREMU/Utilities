package com.package.name.keyboard.engine

import com.package.name.keyboard.models.LayoutStyle
import com.package.name.keyboard.models.SpatialKeyModel
import java.text.Normalizer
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
        private const val MAX_EXACT_EXPANSIONS = 2_000
        private const val MAX_GLIDE_NODE_VISITS = 36_000
        private const val EXACT_MATCH_EARLY_EXIT_SCORE = 1.45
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
        val binaryTrie: BinaryTrieDictionary? = null,
    ) {
        fun closeBinaryTrie() {
            binaryTrie?.close()
        }
    }

    @Volatile
    private var snapshot: Snapshot = Snapshot(listOf(TrieNode()), 0, null)
    @Volatile
    private var activeLayoutStyle: LayoutStyle = LayoutStyle.QWERTY
    @Volatile
    private var contextScoreProvider: ((String) -> Double)? = null
    private val rowBufferPool = ThreadLocal<RowBufferPool>()

    private class RowBufferPool(
        var rows: Int,
        var cols: Int,
        var buffers: Array<IntArray>,
    )

    fun applySnapshot(newSnapshot: Snapshot) {
        snapshot = newSnapshot
    }

    fun updateLayoutStyle(style: LayoutStyle) {
        activeLayoutStyle = style
    }

    fun updateContextScoreProvider(provider: ((String) -> Double)?) {
        contextScoreProvider = provider
    }

    fun clear() {
        snapshot.closeBinaryTrie()
        snapshot = Snapshot(listOf(TrieNode()), 0, null)
        rowBufferPool.remove()
    }

    fun buildSnapshot(words: Sequence<String>): Snapshot {
        val iterator = words.iterator()
        if (!iterator.hasNext()) return Snapshot(listOf(TrieNode()), 0, null)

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
                        return Snapshot(nodes = nodes, maxWordLength = maxWordLength, binaryTrie = null)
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

        return Snapshot(nodes = nodes, maxWordLength = maxWordLength, binaryTrie = null)
    }

    fun buildBinarySnapshot(
        binaryTrie: BinaryTrieDictionary?,
        overlayWords: Sequence<String> = emptySequence(),
    ): Snapshot {
        val overlaySnapshot = buildSnapshot(overlayWords)
        val combinedMaxLength = maxOf(overlaySnapshot.maxWordLength, binaryTrie?.maxWordLength ?: 0)
        return Snapshot(
            nodes = overlaySnapshot.nodes,
            maxWordLength = combinedMaxLength,
            binaryTrie = binaryTrie,
        )
    }

    fun contains(wordLower: String): Boolean {
        return containsInSnapshot(snapshot, wordLower)
    }

    internal fun containsInSnapshot(targetSnapshot: Snapshot, wordLower: String): Boolean {
        if (wordLower.isEmpty()) return false
        var nodeIndex = 0
        var overlayMatched = true
        for (c in wordLower) {
            val nextIndex = getChildIndex(targetSnapshot.nodes[nodeIndex], c)
            if (nextIndex < 0) {
                overlayMatched = false
                break
            }
            nodeIndex = nextIndex
        }
        if (overlayMatched && targetSnapshot.nodes[nodeIndex].isTerminal) {
            return true
        }
        return targetSnapshot.binaryTrie?.contains(wordLower) == true
    }

    internal fun hasPrefixInSnapshot(targetSnapshot: Snapshot, prefixLower: String): Boolean {
        if (prefixLower.isEmpty()) return false
        val normalized = prefixLower.lowercase(Locale.ROOT)
        var nodeIndex = 0
        var overlayMatched = targetSnapshot.nodes.isNotEmpty()
        if (overlayMatched) {
            for (c in normalized) {
                val nextIndex = getChildIndex(targetSnapshot.nodes[nodeIndex], c)
                if (nextIndex < 0) {
                    overlayMatched = false
                    break
                }
                nodeIndex = nextIndex
            }
        }
        if (overlayMatched) return true
        val binaryTrie = targetSnapshot.binaryTrie ?: return false
        return binaryTrie.findNode(normalized) >= 0
    }

    internal fun hasPrefixOrFuzzyHitInSnapshot(targetSnapshot: Snapshot, tokenLower: String): Boolean {
        if (tokenLower.isEmpty()) return false
        val normalized = tokenLower.lowercase(Locale.ROOT)
        if (hasPrefixInSnapshot(targetSnapshot, normalized)) return true
        val threshold = fuzzySimilarityThreshold(normalized.length)
        return bestFuzzyMatchInSnapshot(targetSnapshot, normalized, threshold) != null
    }

    fun bestFuzzyMatch(wordLower: String, similarityThreshold: Double): String? {
        return bestFuzzyMatchInSnapshot(snapshot, wordLower, similarityThreshold)
    }

    internal fun bestFuzzyMatchInSnapshot(
        targetSnapshot: Snapshot,
        wordLower: String,
        similarityThreshold: Double,
    ): String? {
        if (wordLower.isEmpty()) return null
        val current = targetSnapshot
        val nodes = current.nodes
        val binaryTrie = current.binaryTrie
        val maxWordLength = current.maxWordLength.coerceAtMost(MAX_TOKEN_LENGTH)
        if (maxWordLength == 0) return null

        val targetLower = wordLower.lowercase(Locale.ROOT)
        val len = targetLower.length
        val foldedTarget = foldStringToChars(targetLower)
        val maxDistance = maxDistanceForLength(len, similarityThreshold)
        val rowBuffers = obtainRowBuffers(maxWordLength + 1, len + 1)
        initFirstRow(rowBuffers[0], len)

        val charStack = CharArray(maxWordLength)
        val foldedStack = CharArray(maxWordLength)
        val layout = activeLayoutStyle
        val contextProvider = contextScoreProvider

        var bestScore = similarityThreshold
        var bestDistance = Int.MAX_VALUE
        var bestPrefix = -1
        var bestFrequency = -1
        var bestOriginal: String? = null
        var exactEarlyExit = false

        fun evaluateTerminal(
            original: String?,
            frequency: Int,
            depth: Int,
            dist: Int,
            prefixLen: Int,
        ) {
            if (original.isNullOrEmpty()) return
            val score = scoreCandidate(
                targetLower = targetLower,
                foldedTarget = foldedTarget,
                candidateChars = charStack,
                foldedCandidateChars = foldedStack,
                candidateLen = depth,
                distance = dist,
                prefixLen = prefixLen,
                frequency = frequency,
                layout = layout,
                lengthPenaltyWeight = 0.08,
                freqWeight = 0.12,
                contextScore = contextProvider?.invoke(original.lowercase(Locale.ROOT)) ?: 0.0,
            )
            val isBetter = score > bestScore ||
                (score == bestScore && (dist < bestDistance ||
                    (dist == bestDistance && (frequency > bestFrequency ||
                        (frequency == bestFrequency && prefixLen > bestPrefix)))))
            if (isBetter) {
                bestScore = score
                bestDistance = dist
                bestPrefix = prefixLen
                bestFrequency = frequency
                bestOriginal = original
                if (dist == 0 && prefixLen == len && score >= EXACT_MATCH_EARLY_EXIT_SCORE) {
                    exactEarlyExit = true
                }
            }
        }

        fun dfsOverlay(nodeIndex: Int, depth: Int, prevRow: IntArray, prefixLen: Int) {
            if (exactEarlyExit) return
            val node = nodes[nodeIndex]
            if (node.isTerminal) {
                val dist = prevRow[len]
                if (dist <= maxDistance) {
                    evaluateTerminal(node.original, node.frequency, depth, dist, prefixLen)
                    if (exactEarlyExit) return
                }
            }

            if (depth >= maxWordLength) return
            val nextDepth = depth + 1
            if (nextDepth > len + maxDistance) return

            val currRow = rowBuffers[nextDepth]
            val prevPrevRow = if (nextDepth >= 2) rowBuffers[nextDepth - 2] else null
            val prevFolded = if (depth > 0) foldedStack[depth - 1] else '\u0000'

            forEachChild(node) { char, childIndex ->
                if (exactEarlyExit) return
                val foldedChar = foldChar(char)
                val rowMin = stepDamerauRow(
                    foldedTarget = foldedTarget,
                    targetLen = len,
                    foldedChar = foldedChar,
                    prevFoldedChar = prevFolded,
                    nextDepth = nextDepth,
                    prevPrevRow = prevPrevRow,
                    prevRow = prevRow,
                    currRow = currRow,
                )
                if (rowMin <= maxDistance) {
                    charStack[depth] = char
                    foldedStack[depth] = foldedChar
                    val nextPrefixLen =
                        if (prefixLen == depth && depth < len && foldedTarget[depth] == foldedChar) {
                            prefixLen + 1
                        } else {
                            prefixLen
                        }
                    dfsOverlay(childIndex, nextDepth, currRow, nextPrefixLen)
                }
            }
        }

        fun dfsBinary(trie: BinaryTrieDictionary, nodeIndex: Int, depth: Int, prevRow: IntArray, prefixLen: Int) {
            if (exactEarlyExit) return
            if (trie.isTerminal(nodeIndex)) {
                val dist = prevRow[len]
                if (dist <= maxDistance) {
                    evaluateTerminal(
                        original = trie.readOriginal(nodeIndex),
                        frequency = trie.frequency(nodeIndex),
                        depth = depth,
                        dist = dist,
                        prefixLen = prefixLen,
                    )
                    if (exactEarlyExit) return
                }
            }

            if (depth >= maxWordLength) return
            val nextDepth = depth + 1
            if (nextDepth > len + maxDistance) return

            val currRow = rowBuffers[nextDepth]
            val prevPrevRow = if (nextDepth >= 2) rowBuffers[nextDepth - 2] else null
            val prevFolded = if (depth > 0) foldedStack[depth - 1] else '\u0000'

            trie.forEachEdge(nodeIndex) { char, childIndex ->
                if (exactEarlyExit) return
                val foldedChar = foldChar(char)
                val rowMin = stepDamerauRow(
                    foldedTarget = foldedTarget,
                    targetLen = len,
                    foldedChar = foldedChar,
                    prevFoldedChar = prevFolded,
                    nextDepth = nextDepth,
                    prevPrevRow = prevPrevRow,
                    prevRow = prevRow,
                    currRow = currRow,
                )
                if (rowMin <= maxDistance) {
                    charStack[depth] = char
                    foldedStack[depth] = foldedChar
                    val nextPrefixLen =
                        if (prefixLen == depth && depth < len && foldedTarget[depth] == foldedChar) {
                            prefixLen + 1
                        } else {
                            prefixLen
                        }
                    dfsBinary(trie, childIndex, nextDepth, currRow, nextPrefixLen)
                }
            }
        }

        if (nodes.isNotEmpty() && current.maxWordLength > 0) {
            dfsOverlay(0, 0, rowBuffers[0], 0)
        }
        if (binaryTrie != null && !exactEarlyExit) {
            dfsBinary(binaryTrie, 0, 0, rowBuffers[0], 0)
        }
        return bestOriginal
    }

    fun search(prefixLower: String): List<String> {
        if (prefixLower.isEmpty()) return emptyList()
        val current = snapshot
        val nodes = current.nodes
        val results = LinkedHashSet<String>()

        var overlayNode = 0
        var foundOverlay = nodes.isNotEmpty()
        if (foundOverlay) {
            for (c in prefixLower) {
                val nextIndex = getChildIndex(nodes[overlayNode], c)
                if (nextIndex < 0) {
                    foundOverlay = false
                    break
                }
                overlayNode = nextIndex
            }
        }
        if (foundOverlay) {
            fun dfsSearch(currentIndex: Int) {
                val node = nodes[currentIndex]
                if (node.isTerminal) {
                    node.original?.let { results.add(it) }
                }
                forEachChild(node) { _, childIndex ->
                    dfsSearch(childIndex)
                }
            }
            dfsSearch(overlayNode)
        }

        val binaryTrie = current.binaryTrie
        if (binaryTrie != null) {
            val startNode = binaryTrie.findNode(prefixLower)
            if (startNode >= 0) {
                fun dfsBinarySearch(nodeIndex: Int) {
                    if (binaryTrie.isTerminal(nodeIndex)) {
                        binaryTrie.readOriginal(nodeIndex)?.let { results.add(it) }
                    }
                    binaryTrie.forEachEdge(nodeIndex) { _, childIndex ->
                        dfsBinarySearch(childIndex)
                    }
                }
                dfsBinarySearch(startNode)
            }
        }

        return ArrayList(results)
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

    internal fun collectFuzzyCandidates(inputLower: String, limit: Int): List<String> {
        return fuzzySuggest(inputLower, limit.coerceAtLeast(1), { false }, emptySet())
    }

    private fun suggestExact(prefixLower: String, shouldCancel: () -> Boolean): List<String> {
        val current = snapshot
        val nodes = current.nodes
        val binaryTrie = current.binaryTrie
        val contextProvider = contextScoreProvider

        var overlayNodeIndex = 0
        var hasOverlayPrefix = nodes.isNotEmpty()
        if (hasOverlayPrefix) {
            for (c in prefixLower) {
                val nextIndex = getChildIndex(nodes[overlayNodeIndex], c)
                if (nextIndex < 0) {
                    hasOverlayPrefix = false
                    break
                }
                overlayNodeIndex = nextIndex
            }
        }

        val binaryNodeIndex = binaryTrie?.findNode(prefixLower) ?: -1
        if (!hasOverlayPrefix && binaryNodeIndex < 0) return emptyList()

        data class SuggestState(
            val isBinary: Boolean,
            val nodeIndex: Int,
            val wordLower: String,
            val depth: Int,
        )

        data class ExactCandidate(
            val original: String,
            val wordLower: String,
            val depth: Int,
            val frequency: Int,
            val combinedScore: Double,
        )

        val bfsQueue = kotlin.collections.ArrayDeque<SuggestState>(128)
        if (hasOverlayPrefix) {
            bfsQueue.addLast(
                SuggestState(
                    isBinary = false,
                    nodeIndex = overlayNodeIndex,
                    wordLower = prefixLower,
                    depth = prefixLower.length,
                ),
            )
        }
        if (binaryTrie != null && binaryNodeIndex >= 0) {
            bfsQueue.addLast(
                SuggestState(
                    isBinary = true,
                    nodeIndex = binaryNodeIndex,
                    wordLower = prefixLower,
                    depth = prefixLower.length,
                ),
            )
        }

        val candidatesByLower = HashMap<String, ExactCandidate>(64)
        var expansions = 0

        fun recordCandidate(original: String, depth: Int, frequency: Int) {
            val lower = original.lowercase(Locale.ROOT)
            val bonus = contextProvider?.invoke(lower) ?: 0.0
            val combined = frequency.toDouble() + (bonus * 1_000_000.0)
            val existing = candidatesByLower[lower]
            if (existing == null || combined > existing.combinedScore) {
                candidatesByLower[lower] = ExactCandidate(
                    original = original,
                    wordLower = lower,
                    depth = depth,
                    frequency = frequency,
                    combinedScore = combined,
                )
            }
        }

        while (bfsQueue.isNotEmpty()) {
            if (shouldCancel()) break
            if (expansions >= MAX_EXACT_EXPANSIONS && candidatesByLower.size >= maxSuggestions) break
            if (expansions >= MAX_SUGGEST_QUEUE) break
            val state = bfsQueue.removeFirst()
            expansions += 1

            if (!state.isBinary) {
                val node = nodes[state.nodeIndex]
                if (node.isTerminal) {
                    val original = node.original
                    if (original != null) {
                        recordCandidate(original, state.depth, node.frequency)
                    }
                }
                if (bfsQueue.size < MAX_SUGGEST_QUEUE) {
                    offerOverlayChildren(node, state) { childIdx, ch ->
                        if (bfsQueue.size < MAX_SUGGEST_QUEUE) {
                            bfsQueue.addLast(
                                SuggestState(
                                    isBinary = false,
                                    nodeIndex = childIdx,
                                    wordLower = state.wordLower + ch,
                                    depth = state.depth + 1,
                                ),
                            )
                        }
                    }
                }
            } else if (binaryTrie != null) {
                if (binaryTrie.isTerminal(state.nodeIndex)) {
                    val original = binaryTrie.readOriginal(state.nodeIndex)
                    if (original != null) {
                        recordCandidate(original, state.depth, binaryTrie.frequency(state.nodeIndex))
                    }
                }
                if (bfsQueue.size < MAX_SUGGEST_QUEUE) {
                    binaryTrie.forEachEdge(state.nodeIndex) { ch, childIdx ->
                        if (bfsQueue.size < MAX_SUGGEST_QUEUE) {
                            bfsQueue.addLast(
                                SuggestState(
                                    isBinary = true,
                                    nodeIndex = childIdx,
                                    wordLower = state.wordLower + ch,
                                    depth = state.depth + 1,
                                ),
                            )
                        }
                    }
                }
            }
        }

        return candidatesByLower.values
            .sortedWith(
                compareByDescending<ExactCandidate> { it.combinedScore }
                    .thenByDescending { it.frequency }
                    .thenBy { it.depth }
                    .thenBy { it.wordLower },
            )
            .take(maxSuggestions)
            .map { it.original }
    }

    private inline fun offerOverlayChildren(
        node: TrieNode,
        @Suppress("UNUSED_PARAMETER") state: Any,
        offer: (Int, Char) -> Unit,
    ) {
        val extras = node.childrenExtra
        if (extras.isNullOrEmpty()) {
            for (i in 0 until ALPHABET_SIZE) {
                val child = node.childrenBasic[i]
                if (child >= 0) offer(child, (ASCII_A + i).toChar())
            }
            return
        }
        val extraKeys = extras.keys.sorted()
        var extraIndex = 0
        for (i in 0 until ALPHABET_SIZE) {
            val basicChar = (ASCII_A + i).toChar()
            while (extraIndex < extraKeys.size && extraKeys[extraIndex] < basicChar) {
                val key = extraKeys[extraIndex]
                val child = getChildIndex(node, key)
                if (child >= 0) offer(child, key)
                extraIndex += 1
            }
            val child = node.childrenBasic[i]
            if (child >= 0) offer(child, basicChar)
        }
        while (extraIndex < extraKeys.size) {
            val key = extraKeys[extraIndex]
            val child = getChildIndex(node, key)
            if (child >= 0) offer(child, key)
            extraIndex += 1
        }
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
        val binaryTrie = current.binaryTrie
        val maxWordLength = current.maxWordLength.coerceAtMost(MAX_TOKEN_LENGTH)
        if (maxWordLength == 0) return emptyList()

        val normalizedInput = inputLower.lowercase(Locale.ROOT)
        val len = normalizedInput.length
        val foldedTarget = foldStringToChars(normalizedInput)
        val similarityThreshold = fuzzySimilarityThreshold(len)
        val maxDistance = maxDistanceForLength(len, similarityThreshold)
        val rowBuffers = obtainRowBuffers(maxWordLength + 1, len + 1)
        initFirstRow(rowBuffers[0], len)

        val charStack = CharArray(maxWordLength)
        val foldedStack = CharArray(maxWordLength)
        val layout = activeLayoutStyle
        val contextProvider = contextScoreProvider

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

        fun recordTerminal(original: String?, frequency: Int, depth: Int, dist: Int, prefixLen: Int) {
            if (original.isNullOrEmpty() || exclude.contains(original)) return
            val score = scoreCandidate(
                targetLower = normalizedInput,
                foldedTarget = foldedTarget,
                candidateChars = charStack,
                foldedCandidateChars = foldedStack,
                candidateLen = depth,
                distance = dist,
                prefixLen = prefixLen,
                frequency = frequency,
                layout = layout,
                lengthPenaltyWeight = 0.12,
                freqWeight = 0.08,
                contextScore = contextProvider?.invoke(original.lowercase(Locale.ROOT)) ?: 0.0,
            )
            offerCandidate(
                FuzzyCandidate(
                    word = original,
                    score = score,
                    distance = dist,
                    frequency = frequency,
                    prefixLen = prefixLen,
                ),
            )
        }

        fun dfsOverlay(nodeIndex: Int, depth: Int, prevRow: IntArray, prefixLen: Int) {
            if (shouldCancel()) return
            val node = nodes[nodeIndex]
            if (node.isTerminal) {
                val dist = prevRow[len]
                if (dist <= maxDistance) {
                    recordTerminal(node.original, node.frequency, depth, dist, prefixLen)
                }
            }

            if (depth >= maxWordLength) return
            val nextDepth = depth + 1
            if (nextDepth > len + maxDistance) return

            val currRow = rowBuffers[nextDepth]
            val prevPrevRow = if (nextDepth >= 2) rowBuffers[nextDepth - 2] else null
            val prevFolded = if (depth > 0) foldedStack[depth - 1] else '\u0000'

            forEachChild(node) { char, childIndex ->
                val foldedChar = foldChar(char)
                val rowMin = stepDamerauRow(
                    foldedTarget = foldedTarget,
                    targetLen = len,
                    foldedChar = foldedChar,
                    prevFoldedChar = prevFolded,
                    nextDepth = nextDepth,
                    prevPrevRow = prevPrevRow,
                    prevRow = prevRow,
                    currRow = currRow,
                )
                if (rowMin <= maxDistance) {
                    charStack[depth] = char
                    foldedStack[depth] = foldedChar
                    val nextPrefixLen =
                        if (prefixLen == depth && depth < len && foldedTarget[depth] == foldedChar) {
                            prefixLen + 1
                        } else {
                            prefixLen
                        }
                    dfsOverlay(childIndex, nextDepth, currRow, nextPrefixLen)
                }
            }
        }

        fun dfsBinary(trie: BinaryTrieDictionary, nodeIndex: Int, depth: Int, prevRow: IntArray, prefixLen: Int) {
            if (shouldCancel()) return
            if (trie.isTerminal(nodeIndex)) {
                val dist = prevRow[len]
                if (dist <= maxDistance) {
                    recordTerminal(trie.readOriginal(nodeIndex), trie.frequency(nodeIndex), depth, dist, prefixLen)
                }
            }

            if (depth >= maxWordLength) return
            val nextDepth = depth + 1
            if (nextDepth > len + maxDistance) return

            val currRow = rowBuffers[nextDepth]
            val prevPrevRow = if (nextDepth >= 2) rowBuffers[nextDepth - 2] else null
            val prevFolded = if (depth > 0) foldedStack[depth - 1] else '\u0000'

            trie.forEachEdge(nodeIndex) { char, childIndex ->
                val foldedChar = foldChar(char)
                val rowMin = stepDamerauRow(
                    foldedTarget = foldedTarget,
                    targetLen = len,
                    foldedChar = foldedChar,
                    prevFoldedChar = prevFolded,
                    nextDepth = nextDepth,
                    prevPrevRow = prevPrevRow,
                    prevRow = prevRow,
                    currRow = currRow,
                )
                if (rowMin <= maxDistance) {
                    charStack[depth] = char
                    foldedStack[depth] = foldedChar
                    val nextPrefixLen =
                        if (prefixLen == depth && depth < len && foldedTarget[depth] == foldedChar) {
                            prefixLen + 1
                        } else {
                            prefixLen
                        }
                    dfsBinary(trie, childIndex, nextDepth, currRow, nextPrefixLen)
                }
            }
        }

        if (nodes.isNotEmpty() && current.maxWordLength > 0) {
            dfsOverlay(0, 0, rowBuffers[0], 0)
        }
        if (binaryTrie != null) {
            dfsBinary(binaryTrie, 0, 0, rowBuffers[0], 0)
        }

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

    private fun stepDamerauRow(
        foldedTarget: CharArray,
        targetLen: Int,
        foldedChar: Char,
        prevFoldedChar: Char,
        nextDepth: Int,
        prevPrevRow: IntArray?,
        prevRow: IntArray,
        currRow: IntArray,
    ): Int {
        currRow[0] = nextDepth
        var rowMin = nextDepth
        for (i in 1..targetLen) {
            val targetCh = foldedTarget[i - 1]
            val cost = if (targetCh == foldedChar) 0 else 1
            var value = minOf(
                prevRow[i] + 1,
                currRow[i - 1] + 1,
                prevRow[i - 1] + cost,
            )
            if (prevPrevRow != null &&
                i >= 2 &&
                targetCh == prevFoldedChar &&
                foldedTarget[i - 2] == foldedChar
            ) {
                val transposeCost = prevPrevRow[i - 2] + 1
                if (transposeCost < value) {
                    value = transposeCost
                }
            }
            currRow[i] = value
            if (value < rowMin) rowMin = value
        }
        return rowMin
    }

    private fun scoreCandidate(
        targetLower: String,
        foldedTarget: CharArray,
        candidateChars: CharArray,
        foldedCandidateChars: CharArray,
        candidateLen: Int,
        distance: Int,
        prefixLen: Int,
        frequency: Int,
        layout: LayoutStyle,
        lengthPenaltyWeight: Double,
        freqWeight: Double,
        contextScore: Double,
    ): Double {
        val inputLen = foldedTarget.size
        val denom = maxOf(inputLen, candidateLen).coerceAtLeast(1)
        val invDenom = 1.0 / denom.toDouble()
        val baseScore = (denom - distance).toDouble() * invDenom
        val prefixBonus = prefixLen.toDouble() * invDenom * 0.12
        val lengthPenalty = abs(inputLen - candidateLen).toDouble() * invDenom * lengthPenaltyWeight
        val isPrefixShape =
            (candidateLen <= inputLen && prefixLen == candidateLen) ||
                (candidateLen >= inputLen && prefixLen >= inputLen)
        val shapeBonus = if (isPrefixShape) 0.06 else 0.0
        val substitutionBonus = if (distance == 1 && candidateLen == inputLen) 0.04 else 0.0
        val freqBonus = if (frequency > 0) {
            ln((frequency + 1).toDouble()).div(14.0).coerceAtMost(freqWeight)
        } else {
            0.0
        }

        var diacriticDiffs = 0
        var foldedMismatchCount = 0
        var spatialSum = 0.0
        if (distance == 0 && candidateLen == inputLen) {
            for (i in 0 until inputLen) {
                if (targetLower[i] != candidateChars[i]) {
                    diacriticDiffs += 1
                }
            }
        } else if (candidateLen == inputLen) {
            for (i in 0 until inputLen) {
                if (foldedTarget[i] != foldedCandidateChars[i]) {
                    foldedMismatchCount += 1
                    spatialSum += SpatialKeyModel.proximityBonus(
                        foldedTarget[i],
                        foldedCandidateChars[i],
                        layout,
                    )
                } else if (targetLower[i] != candidateChars[i]) {
                    diacriticDiffs += 1
                }
            }
        }

        val accentBonus = if (distance == 0 && diacriticDiffs > 0) 0.35 else 0.0
        val spatialBonus = if (foldedMismatchCount > 0) {
            (spatialSum / foldedMismatchCount.toDouble()) * 0.22
        } else {
            0.0
        }
        val transpositionBonus = if (distance == 1 && candidateLen == inputLen && foldedMismatchCount == 2) {
            var hasTranspose = false
            for (i in 0 until inputLen - 1) {
                if (foldedTarget[i] == foldedCandidateChars[i + 1] &&
                    foldedTarget[i + 1] == foldedCandidateChars[i] &&
                    foldedTarget[i] != foldedCandidateChars[i]
                ) {
                    hasTranspose = true
                    break
                }
            }
            if (hasTranspose) 0.12 else 0.0
        } else {
            0.0
        }
        val diacriticMinorPenalty = if (distance > 0) diacriticDiffs * 0.01 else 0.0
        val firstCharBonus = if (inputLen > 0 && candidateLen > 0 && foldedTarget[0] == foldedCandidateChars[0]) {
            0.05
        } else {
            0.0
        }
        val contextBonus = contextScore.coerceIn(0.0, 0.25)

        return baseScore +
            prefixBonus +
            shapeBonus +
            substitutionBonus +
            freqBonus +
            accentBonus +
            spatialBonus +
            transpositionBonus +
            firstCharBonus +
            contextBonus -
            lengthPenalty -
            diacriticMinorPenalty
    }

    private fun foldStringToChars(inputLower: String): CharArray {
        val out = CharArray(inputLower.length)
        for (i in inputLower.indices) {
            out[i] = foldChar(inputLower[i])
        }
        return out
    }

    private fun foldChar(ch: Char): Char {
        val lower = ch.lowercaseChar()
        if (lower.code < 128) return lower
        val normalized = Normalizer.normalize(lower.toString(), Normalizer.Form.NFD)
        for (i in normalized.indices) {
            val candidate = normalized[i]
            if (Character.getType(candidate) != Character.NON_SPACING_MARK.toInt()) {
                return candidate.lowercaseChar()
            }
        }
        return lower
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

    internal data class GlideRawMatch(
        val word: String,
        val frequency: Int,
    )

    internal fun collectGlideCandidates(
        firstChars: Set<Char>,
        lastChars: Set<Char>,
        minLen: Int,
        maxLen: Int,
        pathNormalized: List<Pair<Double, Double>>,
        spatialLookup: (Char) -> Pair<Double, Double>?,
        maxSpatialRadius: Double = 0.28,
        maxCandidates: Int = 48,
    ): List<GlideRawMatch> {
        if (pathNormalized.isEmpty() || firstChars.isEmpty() || lastChars.isEmpty()) return emptyList()
        val current = snapshot
        val nodes = current.nodes
        val binaryTrie = current.binaryTrie
        val maxLenBounded = maxLen.coerceAtMost(current.maxWordLength.coerceAtMost(MAX_TOKEN_LENGTH))
        if (maxLenBounded < minLen) return emptyList()

        val maxRadiusSq = maxSpatialRadius * maxSpatialRadius
        val perBranchBudget = (MAX_GLIDE_NODE_VISITS / firstChars.size.coerceAtLeast(1)).coerceAtLeast(3_000)
        val bestByLower = HashMap<String, GlideRawMatch>(maxCandidates * 2)
        var branchVisits = 0

        fun findNextPathIdx(foldedChar: Char, startIdx: Int): Int {
            val coords = spatialLookup(foldedChar) ?: return -1
            val kx = coords.first
            val ky = coords.second
            val searchFrom = startIdx.coerceAtLeast(0)
            for (i in searchFrom until pathNormalized.size) {
                val pt = pathNormalized[i]
                val dx = kx - pt.first
                val dy = ky - pt.second
                if (dx * dx + dy * dy <= maxRadiusSq) {
                    return i
                }
            }
            return -1
        }

        fun recordMatch(original: String?, frequency: Int, lastFolded: Char, depth: Int) {
            if (original.isNullOrEmpty() || depth < minLen) return
            if (!lastChars.contains(lastFolded)) return
            val lower = original.lowercase(Locale.ROOT)
            val existing = bestByLower[lower]
            if (existing == null || frequency > existing.frequency) {
                bestByLower[lower] = GlideRawMatch(original, frequency)
            }
        }

        fun dfsOverlay(nodeIndex: Int, depth: Int, pathIdx: Int, lastFolded: Char) {
            if (depth > 0 && branchVisits >= perBranchBudget) return
            branchVisits += 1
            val node = nodes[nodeIndex]
            if (node.isTerminal) {
                recordMatch(node.original, node.frequency, lastFolded, depth)
            }
            if (depth >= maxLenBounded) return
            forEachChild(node) { ch, childIndex ->
                val folded = foldChar(ch)
                if (depth == 0) {
                    if (!firstChars.contains(folded)) return@forEachChild
                    branchVisits = 0
                } else if (branchVisits >= perBranchBudget) {
                    return
                }
                val nextPathIdx = if (depth == 0) {
                    findNextPathIdx(folded, 0)
                } else {
                    findNextPathIdx(folded, pathIdx)
                }
                if (nextPathIdx >= 0) {
                    dfsOverlay(childIndex, depth + 1, nextPathIdx, folded)
                }
            }
        }

        fun dfsBinary(trie: BinaryTrieDictionary, nodeIndex: Int, depth: Int, pathIdx: Int, lastFolded: Char) {
            if (depth > 0 && branchVisits >= perBranchBudget) return
            branchVisits += 1
            if (trie.isTerminal(nodeIndex)) {
                recordMatch(trie.readOriginal(nodeIndex), trie.frequency(nodeIndex), lastFolded, depth)
            }
            if (depth >= maxLenBounded) return
            trie.forEachEdge(nodeIndex) { ch, childIndex ->
                val folded = foldChar(ch)
                if (depth == 0) {
                    if (!firstChars.contains(folded)) return@forEachEdge
                    branchVisits = 0
                } else if (branchVisits >= perBranchBudget) {
                    return
                }
                val nextPathIdx = if (depth == 0) {
                    findNextPathIdx(folded, 0)
                } else {
                    findNextPathIdx(folded, pathIdx)
                }
                if (nextPathIdx >= 0) {
                    dfsBinary(trie, childIndex, depth + 1, nextPathIdx, folded)
                }
            }
        }

        if (nodes.isNotEmpty() && current.maxWordLength > 0) {
            dfsOverlay(0, 0, 0, '\u0000')
        }
        if (binaryTrie != null) {
            dfsBinary(binaryTrie, 0, 0, 0, '\u0000')
        }

        return bestByLower.values
            .sortedByDescending { it.frequency }
            .take(maxCandidates)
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
