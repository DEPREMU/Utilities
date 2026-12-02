package com.package.name.tests

import com.package.name.keyboard.state.KeyboardTelemetryTracker
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TelemetryTrackerTest {
    @Test
    fun trackerComputesPercentilesRatesAndMemoryFootprintOver256SampleRingBuffer() {
        val tracker = KeyboardTelemetryTracker(capacity = 256)

        for (i in 0 until 300) {
            tracker.recordKeyLatencyMs(i.toDouble(), isPrivateSession = false)
        }

        for (i in 1..20) {
            tracker.recordGlideDecodeLatencyMs(i.toDouble(), isPrivateSession = false)
        }
        repeat(10) { tracker.recordAutocorrectAccepted(isPrivateSession = false) }
        repeat(2) { tracker.recordAutocorrectReverted(isPrivateSession = false) }
        tracker.updateMemoryFootprint(dictionaryBytes = 100_000L, ngramBytes = 25_000L, neuralBytes = 5_000L)

        val snap = tracker.snapshot()

        assertEquals(171.0, snap.keyLatencyP50Ms, 0.01)

        assertEquals(287.0, snap.keyLatencyP95Ms, 0.01)

        assertEquals(10.0, snap.glideDecodeP50Ms, 0.01)
        assertEquals(19.0, snap.glideDecodeP95Ms, 0.01)
        assertEquals(10, snap.autocorrectAcceptedCount)
        assertEquals(2, snap.autocorrectRevertedCount)
        assertEquals(0.8, snap.autocorrectAcceptanceRate, 0.001)
        assertEquals(100_000L, snap.dictionaryMemoryBytes)
        assertEquals(25_000L, snap.ngramMemoryBytes)
        assertEquals(5_000L, snap.neuralModelMemoryBytes)
        assertEquals(130_000L, snap.totalMemoryBytes)
        assertEquals(256 + 20, snap.sampleWindowCount)
    }

    @Test
    fun privateSessionShortCircuitsAllLatencyAndAutocorrectTelemetry() {
        val tracker = KeyboardTelemetryTracker()
        tracker.recordKeyLatencyMs(9.5, isPrivateSession = true)
        tracker.recordGlideDecodeLatencyMs(12.5, isPrivateSession = true)
        tracker.recordAutocorrectAccepted(isPrivateSession = true)
        tracker.recordAutocorrectReverted(isPrivateSession = true)

        val snap = tracker.snapshot()
        assertEquals(0.0, snap.keyLatencyP50Ms, 0.001)
        assertEquals(0.0, snap.keyLatencyP95Ms, 0.001)
        assertEquals(0.0, snap.glideDecodeP50Ms, 0.001)
        assertEquals(0.0, snap.glideDecodeP95Ms, 0.001)
        assertEquals(0, snap.autocorrectAcceptedCount)
        assertEquals(0, snap.autocorrectRevertedCount)
        assertEquals(0.0, snap.autocorrectAcceptanceRate, 0.001)
        assertEquals(0, snap.sampleWindowCount)
        assertTrue(snap.totalMemoryBytes == 0L)
    }
}
