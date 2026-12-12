package com.fatix.brush

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BrushMathTest {
    @Test fun sizeFollowsPressure() {
        val s = BrushPresets.default(BrushType.INK)
        assertEquals(s.minSizeRatio, BrushMath.sizeFactor(0f, s), 0.001f)
        assertEquals(1f, BrushMath.sizeFactor(1f, s), 0.001f)
    }
    @Test fun noPressureKeepsSize() {
        val s = BrushPresets.default(BrushType.MARKER)
        assertEquals(1f, BrushMath.sizeFactor(0.2f, s), 0.001f)
    }
    @Test fun stepHasMinimum() {
        assertTrue(BrushMath.stepFor(1f, 0.01f) >= 0.75f)
    }
}
