package com.package.name.tests

import com.package.name.keyboard.CustomKeyboard
import com.package.name.keyboard.models.KeyboardLayoutConfig
import com.package.name.keyboard.models.LayoutStyle
import com.package.name.keyboard.models.SpatialKeyModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SpatialProximityTest {
    @Test
    fun testSpatialDistancesAcrossLayouts() {
        val qwertyDist = SpatialKeyModel.distance('q', 'w', LayoutStyle.QWERTY)
        val farDist = SpatialKeyModel.distance('q', 'p', LayoutStyle.QWERTY)
        assertNotNull(qwertyDist)
        assertNotNull(farDist)
        assertTrue((qwertyDist ?: 0.0) < (farDist ?: 0.0))

        assertTrue(SpatialKeyModel.areAdjacent('a', 's', LayoutStyle.QWERTY))
        assertFalse(SpatialKeyModel.areAdjacent('q', 'm', LayoutStyle.QWERTY))

        // Z and Y swap between QWERTY and QWERTZ
        assertTrue(SpatialKeyModel.areAdjacent('t', 'z', LayoutStyle.QWERTZ))
        assertFalse(SpatialKeyModel.areAdjacent('t', 'z', LayoutStyle.QWERTY))

        // A and Q swap between QWERTY and AZERTY
        assertTrue(SpatialKeyModel.areAdjacent('a', 'z', LayoutStyle.AZERTY))
    }

    @Test
    fun testLayoutConfigParsingAndSerialization() {
        val sampleLayout = listOf(
            listOf("q", "w", "e"),
            listOf("a", "s", "d"),
        )
        val serialized = KeyboardLayoutConfig.layoutToString(sampleLayout)
        val parsed = KeyboardLayoutConfig.parseLayoutString(serialized)
        assertEquals(sampleLayout, parsed)

        val weights = KeyboardLayoutConfig.parseKeyWeights("space=3.5; backspace=1.5\ninvalid")
        assertEquals(3.5f, weights["space"])
        assertEquals(1.5f, weights["backspace"])
        assertEquals(1.2f, KeyboardLayoutConfig.defaultKeyWeight("enter", weights))

        val topRow = KeyboardLayoutConfig.parseTopRowMap("e=3,é,è; a=@,!")
        assertEquals(listOf("3", "é", "è"), topRow?.get("e"))
        assertEquals(listOf("@", "!"), topRow?.get("a"))

        assertEquals("a", KeyboardLayoutConfig.displayLabel("A", CustomKeyboard.CapsMode.OFF))
        assertEquals("A", KeyboardLayoutConfig.displayLabel("a", CustomKeyboard.CapsMode.SINGLE))
        assertEquals("123", KeyboardLayoutConfig.displayLabel("123", CustomKeyboard.CapsMode.LOCK))
    }
}
