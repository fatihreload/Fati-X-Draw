package com.fatix.color

import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

object ColorMath {
    fun rgb(r: Int, g: Int, b: Int): Int =
        (0xFF shl 24) or (r.coerceIn(0, 255) shl 16) or (g.coerceIn(0, 255) shl 8) or b.coerceIn(0, 255)

    fun toHex(argb: Int): String = String.format("%06X", argb and 0xFFFFFF)

    fun parseHex(text: String): Int? {
        val t = text.trim().removePrefix("#")
        if (t.length != 6) return null
        val v = t.toIntOrNull(16) ?: return null
        return v or (0xFF shl 24)
    }

    /** Returns [hue 0..360, saturation 0..1, value 0..1]. */
    fun rgbToHsv(argb: Int): FloatArray {
        val r = ((argb shr 16) and 0xFF) / 255f
        val g = ((argb shr 8) and 0xFF) / 255f
        val b = (argb and 0xFF) / 255f
        val mx = max(r, max(g, b))
        val mn = min(r, min(g, b))
        val d = mx - mn
        var h = when {
            d == 0f -> 0f
            mx == r -> 60f * (((g - b) / d) % 6f)
            mx == g -> 60f * (((b - r) / d) + 2f)
            else -> 60f * (((r - g) / d) + 4f)
        }
        if (h < 0f) h += 360f
        return floatArrayOf(h, if (mx == 0f) 0f else d / mx, mx)
    }

    fun hsvToRgb(h: Float, s: Float, v: Float): Int {
        val hh = (((h % 360f) + 360f) % 360f) / 60f
        val i = floor(hh).toInt()
        val f = hh - i
        val p = v * (1f - s)
        val q = v * (1f - s * f)
        val t = v * (1f - s * (1f - f))
        val (r, g, b) = when (i % 6) {
            0 -> Triple(v, t, p)
            1 -> Triple(q, v, p)
            2 -> Triple(p, v, t)
            3 -> Triple(p, q, v)
            4 -> Triple(t, p, v)
            else -> Triple(v, p, q)
        }
        return rgb(Math.round(r * 255f), Math.round(g * 255f), Math.round(b * 255f))
    }

    fun hueDistance(a: Float, b: Float): Float {
        val d = abs(a - b) % 360f
        return if (d > 180f) 360f - d else d
    }
}

enum class Harmony(val label: String, val offsets: List<Float>) {
    COMPLEMENTARY("Complementary", listOf(180f)),
    ANALOGOUS("Analogous", listOf(-30f, 30f)),
    TRIADIC("Triadic", listOf(120f, 240f)),
    SPLIT("Split", listOf(150f, 210f)),
    TETRADIC("Tetradic", listOf(90f, 180f, 270f));

    fun colors(argb: Int): List<Int> {
        val hsv = ColorMath.rgbToHsv(argb)
        return offsets.map { ColorMath.hsvToRgb(hsv[0] + it, hsv[1], hsv[2]) }
    }
}
