package com.package.name.keyboard.engine

import android.content.res.AssetManager
import java.io.Closeable
import java.io.File
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel

internal class BinaryTrieDictionary private constructor(
    private val buffer: ByteBuffer,
    val wordCount: Int,
    val nodeCount: Int,
    val maxWordLength: Int,
    private val nodesOffset: Int,
    private val edgesOffset: Int,
    val stringsOffset: Int,
    private val backingChannel: Closeable? = null,
) : Closeable {
    val byteSize: Long
        get() = buffer.capacity().toLong()

    fun contains(wordLower: String): Boolean {
        val nodeIndex = findNode(wordLower)
        if (nodeIndex < 0) return false
        return isTerminal(nodeIndex)
    }

    fun findNode(prefixLower: String): Int {
        if (prefixLower.isEmpty()) return 0
        var nodeIndex = 0
        for (i in prefixLower.indices) {
            nodeIndex = findChild(nodeIndex, prefixLower[i])
            if (nodeIndex < 0) return -1
        }
        return nodeIndex
    }

    fun isTerminal(nodeIndex: Int): Boolean {
        if (nodeIndex < 0 || nodeIndex >= nodeCount) return false
        val originalRef = buffer.getInt(nodesOffset + nodeIndex * NODE_RECORD_SIZE + 4)
        return originalRef != NO_ORIGINAL_REF
    }

    fun frequency(nodeIndex: Int): Int {
        if (nodeIndex < 0 || nodeIndex >= nodeCount) return 0
        return buffer.getInt(nodesOffset + nodeIndex * NODE_RECORD_SIZE)
    }

    fun readOriginal(nodeIndex: Int): String? {
        if (nodeIndex < 0 || nodeIndex >= nodeCount) return null
        val nodePos = nodesOffset + nodeIndex * NODE_RECORD_SIZE
        val ref = buffer.getInt(nodePos + 4)
        if (ref == NO_ORIGINAL_REF) return null
        val byteLen = buffer.getShort(nodePos + 8).toInt() and 0xFFFF
        if (byteLen == 0) return ""
        val absOffset = stringsOffset + ref
        if (absOffset < stringsOffset || absOffset + byteLen > buffer.limit()) return null
        val bytes = ByteArray(byteLen)
        val dup = buffer.duplicate()
        dup.position(absOffset)
        dup.get(bytes)
        return String(bytes, Charsets.UTF_8)
    }

    fun edgeCount(nodeIndex: Int): Int {
        if (nodeIndex < 0 || nodeIndex >= nodeCount) return 0
        return buffer.getShort(nodesOffset + nodeIndex * NODE_RECORD_SIZE + 14).toInt() and 0xFFFF
    }

    fun firstEdgeIndex(nodeIndex: Int): Int {
        if (nodeIndex < 0 || nodeIndex >= nodeCount) return 0
        return buffer.getInt(nodesOffset + nodeIndex * NODE_RECORD_SIZE + 10)
    }

    fun edgeCharAt(firstEdge: Int, offset: Int): Char {
        val pos = edgesOffset + (firstEdge + offset) * EDGE_RECORD_SIZE
        return (buffer.getShort(pos).toInt() and 0xFFFF).toChar()
    }

    fun edgeTargetAt(firstEdge: Int, offset: Int): Int {
        val pos = edgesOffset + (firstEdge + offset) * EDGE_RECORD_SIZE + 2
        return buffer.getInt(pos)
    }

    fun findChild(nodeIndex: Int, codeUnit: Char): Int {
        if (nodeIndex < 0 || nodeIndex >= nodeCount) return -1
        val nodePos = nodesOffset + nodeIndex * NODE_RECORD_SIZE
        val firstEdge = buffer.getInt(nodePos + 10)
        val count = buffer.getShort(nodePos + 14).toInt() and 0xFFFF
        if (count == 0) return -1

        val targetCode = codeUnit.code
        var low = 0
        var high = count - 1
        while (low <= high) {
            val mid = (low + high) ushr 1
            val pos = edgesOffset + (firstEdge + mid) * EDGE_RECORD_SIZE
            val midCode = buffer.getShort(pos).toInt() and 0xFFFF
            when {
                midCode < targetCode -> low = mid + 1
                midCode > targetCode -> high = mid - 1
                else -> return buffer.getInt(pos + 2)
            }
        }
        return -1
    }

    inline fun forEachEdge(nodeIndex: Int, action: (Char, Int) -> Unit) {
        val count = edgeCount(nodeIndex)
        if (count == 0) return
        val first = firstEdgeIndex(nodeIndex)
        for (i in 0 until count) {
            action(edgeCharAt(first, i), edgeTargetAt(first, i))
        }
    }

    override fun close() {
        runCatching { backingChannel?.close() }
    }

    companion object {
        private const val HEADER_MAGIC = "UDICT2"
        private const val FORMAT_VERSION = 2
        private const val HEADER_SIZE = 32
        private const val NODE_RECORD_SIZE = 16
        private const val EDGE_RECORD_SIZE = 6
        private const val NO_ORIGINAL_REF = -1

        fun fromAsset(assets: AssetManager, fileName: String): BinaryTrieDictionary? {
            runCatching {
                val afd = assets.openFd(fileName)
                val fis = FileInputStream(afd.fileDescriptor)
                val mapped = fis.channel.map(FileChannel.MapMode.READ_ONLY, afd.startOffset, afd.length)
                val parsed = fromByteBuffer(
                    mapped,
                    Closeable {
                        runCatching { fis.close() }
                        runCatching { afd.close() }
                    },
                )
                if (parsed == null) {
                    runCatching { fis.close() }
                    runCatching { afd.close() }
                }
                return parsed
            }

            return runCatching {
                assets.open(fileName).use { stream ->
                    fromByteBuffer(ByteBuffer.wrap(stream.readBytes()))
                }
            }.getOrNull()
        }

        fun fromFile(file: File): BinaryTrieDictionary? {
            if (!file.exists() || !file.isFile) return null
            return runCatching {
                val fis = FileInputStream(file)
                val channel = fis.channel
                val mapped = channel.map(FileChannel.MapMode.READ_ONLY, 0L, channel.size())
                val parsed = fromByteBuffer(
                    mapped,
                    Closeable {
                        runCatching { channel.close() }
                        runCatching { fis.close() }
                    },
                )
                if (parsed == null) {
                    runCatching { channel.close() }
                    runCatching { fis.close() }
                }
                parsed
            }.getOrNull()
        }

        fun validateHeader(file: File): Boolean {
            if (!file.exists() || !file.isFile || file.length() < HEADER_SIZE) return false
            return runCatching {
                FileInputStream(file).use { fis ->
                    val channel = fis.channel
                    channel.use { ch ->
                        val size = ch.size()
                        if (size < HEADER_SIZE) return@use false
                        val mapped = ch.map(FileChannel.MapMode.READ_ONLY, 0L, size)
                        validateHeader(mapped, size)
                    }
                }
            }.getOrDefault(false)
        }

        fun validateHeader(rawBuffer: ByteBuffer, totalByteLength: Long = rawBuffer.capacity().toLong()): Boolean {
            val buffer = rawBuffer.duplicate().order(ByteOrder.LITTLE_ENDIAN)
            if (buffer.capacity() < HEADER_SIZE || totalByteLength < HEADER_SIZE) return false
            val magicBytes = ByteArray(6)
            buffer.position(0)
            buffer.get(magicBytes)
            if (String(magicBytes, Charsets.US_ASCII) != HEADER_MAGIC) return false
            val version = buffer.get(6).toInt() and 0xFF
            if (version != FORMAT_VERSION) return false
            val wordCount = buffer.getInt(8)
            val nodeCount = buffer.getInt(12)
            val nodesOffset = buffer.getInt(20)
            val edgesOffset = buffer.getInt(24)
            val stringsOffset = buffer.getInt(28)
            if (nodeCount < 1 || wordCount < 0) return false
            if (nodesOffset < HEADER_SIZE || edgesOffset < nodesOffset || stringsOffset < edgesOffset) return false
            if (edgesOffset.toLong() > totalByteLength || stringsOffset.toLong() > totalByteLength) return false
            val expectedEdgesOffset = nodesOffset.toLong() + nodeCount.toLong() * NODE_RECORD_SIZE
            if (expectedEdgesOffset > edgesOffset.toLong()) return false
            val edgeBytes = stringsOffset.toLong() - edgesOffset.toLong()
            if (edgeBytes % EDGE_RECORD_SIZE != 0L) return false

            if (buffer.capacity().toLong() < totalByteLength) {
                return true
            }
            return validateStructure(buffer, totalByteLength, nodeCount, nodesOffset, edgesOffset, stringsOffset)
        }

        private fun validateStructure(
            buffer: ByteBuffer,
            totalByteLength: Long,
            nodeCount: Int,
            nodesOffset: Int,
            edgesOffset: Int,
            stringsOffset: Int,
        ): Boolean {
            val totalEdges = (stringsOffset.toLong() - edgesOffset.toLong()) / EDGE_RECORD_SIZE
            for (nodeIdx in 0 until nodeCount) {
                val nodePos = nodesOffset + nodeIdx * NODE_RECORD_SIZE
                val originalRef = buffer.getInt(nodePos + 4)
                val byteLen = buffer.getShort(nodePos + 8).toInt() and 0xFFFF
                if (originalRef != NO_ORIGINAL_REF) {
                    if (originalRef < 0) return false
                    val strEnd = stringsOffset.toLong() + originalRef.toLong() + byteLen.toLong()
                    if (strEnd > totalByteLength) return false
                }
                val firstEdge = buffer.getInt(nodePos + 10)
                val edgeCount = buffer.getShort(nodePos + 14).toInt() and 0xFFFF
                if (firstEdge < 0 || firstEdge.toLong() + edgeCount.toLong() > totalEdges) {
                    return false
                }
                var prevCodeUnit = -1
                for (edgeOffset in 0 until edgeCount) {
                    val edgePos = edgesOffset + (firstEdge + edgeOffset) * EDGE_RECORD_SIZE
                    val codeUnit = buffer.getShort(edgePos).toInt() and 0xFFFF
                    if (codeUnit <= prevCodeUnit) {
                        return false
                    }
                    prevCodeUnit = codeUnit
                    val targetNode = buffer.getInt(edgePos + 2)
                    if (targetNode < 0 || targetNode >= nodeCount) {
                        return false
                    }
                }
            }

            val visitState = ByteArray(nodeCount)
            var stackCap = minOf(nodeCount, MAX_TRIE_DEPTH + 2).coerceAtLeast(8)
            var nodeStack = IntArray(stackCap)
            var edgeStack = IntArray(stackCap)

            for (startNode in 0 until nodeCount) {
                if (visitState[startNode] != 0.toByte()) continue
                var top = 0
                nodeStack[0] = startNode
                edgeStack[0] = 0
                visitState[startNode] = 1
                while (top >= 0) {
                    if (top > MAX_TRIE_DEPTH) return false
                    val curNode = nodeStack[top]
                    val curEdgeIdx = edgeStack[top]
                    val curNodePos = nodesOffset + curNode * NODE_RECORD_SIZE
                    val edgeCount = buffer.getShort(curNodePos + 14).toInt() and 0xFFFF
                    if (curEdgeIdx >= edgeCount) {
                        visitState[curNode] = 2
                        top -= 1
                        continue
                    }
                    edgeStack[top] = curEdgeIdx + 1
                    val firstEdge = buffer.getInt(curNodePos + 10)
                    val nextNode = buffer.getInt(edgesOffset + (firstEdge + curEdgeIdx) * EDGE_RECORD_SIZE + 2)
                    when (visitState[nextNode].toInt()) {
                        1 -> return false
                        0 -> {
                            top += 1
                            if (top > MAX_TRIE_DEPTH) return false
                            if (top >= stackCap) {
                                stackCap *= 2
                                nodeStack = nodeStack.copyOf(stackCap)
                                edgeStack = edgeStack.copyOf(stackCap)
                            }
                            nodeStack[top] = nextNode
                            edgeStack[top] = 0
                            visitState[nextNode] = 1
                        }
                    }
                }
            }
            return true
        }

        private const val MAX_TRIE_DEPTH = 256

        fun fromByteBuffer(rawBuffer: ByteBuffer, backingCloseable: Closeable? = null): BinaryTrieDictionary? {
            val buffer = rawBuffer.duplicate().order(ByteOrder.LITTLE_ENDIAN)
            if (!validateHeader(buffer, buffer.capacity().toLong())) return null

            val wordCount = buffer.getInt(8)
            val nodeCount = buffer.getInt(12)
            val maxWordLength = buffer.getShort(16).toInt() and 0xFFFF
            val nodesOffset = buffer.getInt(20)
            val edgesOffset = buffer.getInt(24)
            val stringsOffset = buffer.getInt(28)

            return BinaryTrieDictionary(
                buffer = buffer,
                wordCount = wordCount,
                nodeCount = nodeCount,
                maxWordLength = maxWordLength,
                nodesOffset = nodesOffset,
                edgesOffset = edgesOffset,
                stringsOffset = stringsOffset,
                backingChannel = backingCloseable,
            )
        }
    }
}
