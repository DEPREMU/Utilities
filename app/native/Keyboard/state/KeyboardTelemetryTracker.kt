package com.package.name.keyboard.state

import kotlin.math.ceil
import kotlin.math.round

internal data class KeyboardTelemetrySnapshotData(
    val keyLatencyP50Ms: Double,
    val keyLatencyP95Ms: Double,
    val glideDecodeP50Ms: Double,
    val glideDecodeP95Ms: Double,
    val autocorrectAcceptedCount: Int,
    val autocorrectRevertedCount: Int,
    val autocorrectAcceptanceRate: Double,
    val dictionaryMemoryBytes: Long,
    val ngramMemoryBytes: Long,
    val neuralModelMemoryBytes: Long,
    val totalMemoryBytes: Long,
    val sampleWindowCount: Int,
)

internal class KeyboardTelemetryTracker(
    private val capacity: Int = DEFAULT_WINDOW_CAPACITY,
) {
    private val lock = Any()
    private val keyLatencyRing = DoubleArray(capacity.coerceAtLeast(1))
    private var keyWriteIndex = 0
    private var keySampleCount = 0

    private val glideLatencyRing = DoubleArray(capacity.coerceAtLeast(1))
    private var glideWriteIndex = 0
    private var glideSampleCount = 0

    private var autocorrectAccepted = 0
    private var autocorrectReverted = 0

    private var dictMemoryBytes = 0L
    private var ngramMemBytes = 0L
    private var neuralMemBytes = 0L

    fun recordKeyLatencyMs(latencyMs: Double, isPrivateSession: Boolean) {
        if (isPrivateSession) return
        val safeValue = latencyMs.takeIf { it.isFinite() && it >= 0.0 } ?: return
        synchronized(lock) {
            keyLatencyRing[keyWriteIndex] = safeValue
            keyWriteIndex = (keyWriteIndex + 1) % keyLatencyRing.size
            if (keySampleCount < keyLatencyRing.size) {
                keySampleCount++
            }
        }
    }

    fun recordGlideDecodeLatencyMs(latencyMs: Double, isPrivateSession: Boolean) {
        if (isPrivateSession) return
        val safeValue = latencyMs.takeIf { it.isFinite() && it >= 0.0 } ?: return
        synchronized(lock) {
            glideLatencyRing[glideWriteIndex] = safeValue
            glideWriteIndex = (glideWriteIndex + 1) % glideLatencyRing.size
            if (glideSampleCount < glideLatencyRing.size) {
                glideSampleCount++
            }
        }
    }

    fun recordAutocorrectAccepted(isPrivateSession: Boolean) {
        if (isPrivateSession) return
        synchronized(lock) {
            autocorrectAccepted++
        }
    }

    fun recordAutocorrectReverted(isPrivateSession: Boolean) {
        if (isPrivateSession) return
        synchronized(lock) {
            autocorrectReverted++
        }
    }

    fun updateMemoryFootprint(
        dictionaryBytes: Long,
        ngramBytes: Long,
        neuralBytes: Long,
    ) {
        synchronized(lock) {
            dictMemoryBytes = dictionaryBytes.coerceAtLeast(0L)
            ngramMemBytes = ngramBytes.coerceAtLeast(0L)
            neuralMemBytes = neuralBytes.coerceAtLeast(0L)
        }
    }

    fun snapshot(): KeyboardTelemetrySnapshotData {
        synchronized(lock) {
            val keySorted = extractSortedLocked(keyLatencyRing, keySampleCount)
            val glideSorted = extractSortedLocked(glideLatencyRing, glideSampleCount)
            val keyP50 = roundTwoDecimals(percentileSorted(keySorted, 0.50))
            val keyP95 = roundTwoDecimals(percentileSorted(keySorted, 0.95))
            val glideP50 = roundTwoDecimals(percentileSorted(glideSorted, 0.50))
            val glideP95 = roundTwoDecimals(percentileSorted(glideSorted, 0.95))
            val acceptRate = if (autocorrectAccepted <= 0) {
                0.0
            } else {
                val netAccepted = (autocorrectAccepted - autocorrectReverted).coerceAtLeast(0)
                roundTwoDecimals(netAccepted.toDouble() / autocorrectAccepted.toDouble())
            }
            val totalMem = dictMemoryBytes + ngramMemBytes + neuralMemBytes
            val sampleCount = keySampleCount + glideSampleCount

            return KeyboardTelemetrySnapshotData(
                keyLatencyP50Ms = keyP50,
                keyLatencyP95Ms = keyP95,
                glideDecodeP50Ms = glideP50,
                glideDecodeP95Ms = glideP95,
                autocorrectAcceptedCount = autocorrectAccepted,
                autocorrectRevertedCount = autocorrectReverted,
                autocorrectAcceptanceRate = acceptRate,
                dictionaryMemoryBytes = dictMemoryBytes,
                ngramMemoryBytes = ngramMemBytes,
                neuralModelMemoryBytes = neuralMemBytes,
                totalMemoryBytes = totalMem,
                sampleWindowCount = sampleCount,
            )
        }
    }

    fun resetForTesting() {
        synchronized(lock) {
            keyLatencyRing.fill(0.0)
            keyWriteIndex = 0
            keySampleCount = 0
            glideLatencyRing.fill(0.0)
            glideWriteIndex = 0
            glideSampleCount = 0
            autocorrectAccepted = 0
            autocorrectReverted = 0
            dictMemoryBytes = 0L
            ngramMemBytes = 0L
            neuralMemBytes = 0L
        }
    }

    private fun extractSortedLocked(ring: DoubleArray, count: Int): DoubleArray {
        if (count <= 0) return DoubleArray(0)
        val out = DoubleArray(count)
        System.arraycopy(ring, 0, out, 0, count)
        out.sort()
        return out
    }

    private fun percentileSorted(sorted: DoubleArray, quantile: Double): Double {
        if (sorted.isEmpty()) return 0.0
        val idx = (ceil(quantile * sorted.size).toInt() - 1).coerceIn(0, sorted.lastIndex)
        return sorted[idx]
    }

    private fun roundTwoDecimals(value: Double): Double {
        return round(value * 100.0) / 100.0
    }

    companion object {
        const val DEFAULT_WINDOW_CAPACITY = 256
        val shared = KeyboardTelemetryTracker(DEFAULT_WINDOW_CAPACITY)
    }
}
