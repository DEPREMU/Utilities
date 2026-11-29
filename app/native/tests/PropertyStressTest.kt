package com.package.name.tests

import com.package.name.keyboard.CustomKeyboard
import com.package.name.keyboard.engine.BigramModel
import com.package.name.keyboard.engine.TrigramModel
import com.package.name.keyboard.state.ClipboardRepository
import com.package.name.keyboard.state.KeyboardCapsStateMachine
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PropertyStressTest {
    @Test
    fun testCapsStateMachineInvariantsUnderRandomizedInputs() {
        val rng = Random(42)
        val machine = KeyboardCapsStateMachine()
        var now = 10_000L
        val keys = listOf("a", "b", " ", ".", "!", "\n")

        repeat(500) { step ->
            now += rng.nextLong(50L, 600L)
            val beforeCursor = if (step % 5 == 0) "" else if (step % 7 == 0) "Hello. " else "hello"
            val shouldAutoCap = machine.shouldAutoCapitalize(beforeCursor, ".:;?!\n")

            if (step % 4 == 0) {
                machine.onShiftPressed(nowMs = now, doubleTapThresholdMs = 350L, shouldAutoCap = shouldAutoCap)
            } else {
                val raw = keys[rng.nextInt(keys.size)]
                val temp = machine.prepareForCommit(shouldAutoCap)
                val committed = machine.prepareCasedText(raw, shouldAutoCap)
                assertTrue(committed.length == raw.length)
                if (machine.capsMode == CustomKeyboard.CapsMode.LOCK && raw[0].isLetter()) {
                    assertTrue(committed[0].isUpperCase())
                }
                machine.onAfterCommit(temp, shouldAutoCapAfter = raw == "." || raw == "!" || raw == "\n")
            }

            val effective = machine.effectiveCapsMode(shouldAutoCap)
            if (machine.capsMode == CustomKeyboard.CapsMode.LOCK) {
                assertEquals(CustomKeyboard.CapsMode.LOCK, effective)
            }
        }
    }

    @Test
    fun testClipboardRepositoryDeduplicationAndOrderingInvariants() {
        ClipboardRepository.setClipboardItems(emptyList())
        ClipboardRepository.setClipboardItems(
            listOf(
                ClipboardRepository.ClipboardEntry("1", "  alpha  "),
                ClipboardRepository.ClipboardEntry("2", ""),
                ClipboardRepository.ClipboardEntry("3", "alpha"),
                ClipboardRepository.ClipboardEntry(null, "beta"),
            ),
        )

        val initial = ClipboardRepository.clipboardItems.value
        assertEquals(listOf("alpha", "beta"), initial.map { it.content })

        ClipboardRepository.prependEntry("beta")
        assertEquals(listOf("beta", "alpha"), ClipboardRepository.clipboardItems.value.map { it.content })

        ClipboardRepository.removeEntry("1", "alpha")
        assertEquals(listOf("beta"), ClipboardRepository.clipboardItems.value.map { it.content })

        ClipboardRepository.setClipboardItems(emptyList())
    }

    @Test
    fun testNgramModelsBoundedUnderStress() {
        val bigram = BigramModel()
        val trigram = TrigramModel()
        repeat(2_500) { i ->
            bigram.add("p${i % 250}", "n${i % 80}", count = 1)
            trigram.add("w1_${i % 100}", "w2_${i % 50}", "w3_${i % 20}", count = 1)
        }
        assertFalse(bigram.suggestNext("p0", 5).isEmpty())
        assertFalse(trigram.suggestThird("w1_0", "w2_0", 5).isEmpty())
        bigram.clear()
        trigram.clear()
        assertTrue(bigram.suggestNext("p0", 5).isEmpty())
        assertTrue(trigram.suggestThird("w1_0", "w2_0", 5).isEmpty())
    }
}
