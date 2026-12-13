package com.fatix.color

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ColorTest {
    @Test fun hexRoundTrip() {
        assertEquals(0xFFFF8000.toInt(), ColorMath.parseHex("#ff8000"))
        assertEquals("FF8000", ColorMath.toHex(0xFFFF8000.toInt()))
        assertNull(ColorMath.parseHex("12"))
        assertNull(ColorMath.parseHex("zzzzzz"))
    }
    @Test fun hsvRoundTrip() {
        val c = ColorMath.rgb(200, 100, 50)
        val hsv = ColorMath.rgbToHsv(c)
        assertEquals(c, ColorMath.hsvToRgb(hsv[0], hsv[1], hsv[2]))
    }
    @Test fun primaryHues() {
        assertEquals(0f, ColorMath.rgbToHsv(ColorMath.rgb(255, 0, 0))[0], 0.01f)
        assertEquals(120f, ColorMath.rgbToHsv(ColorMath.rgb(0, 255, 0))[0], 0.01f)
        assertEquals(240f, ColorMath.rgbToHsv(ColorMath.rgb(0, 0, 255))[0], 0.01f)
    }
    @Test fun complementaryOfRedIsCyan() {
        val c = Harmony.COMPLEMENTARY.colors(ColorMath.rgb(255, 0, 0))
        assertEquals(ColorMath.rgb(0, 255, 255), c[0])
    }
    @Test fun paletteCodecRoundTrip() {
        val l = listOf(Palette("A", listOf(1, -2, 3)), Palette("B", emptyList()))
        assertEquals(l, PaletteCodec.decode(PaletteCodec.encode(l)))
    }
    @Test fun historyDedupesAndLimits() {
        val h = ColorHistory.push(listOf(1, 2, 3), 2, 3)
        assertEquals(listOf(2, 1, 3), h)
    }
}
