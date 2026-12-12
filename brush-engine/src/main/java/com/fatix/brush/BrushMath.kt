package com.fatix.brush

import kotlin.math.max
import kotlin.math.pow

object BrushMath {
    fun pressureCurve(p: Float, gamma: Float): Float =
        p.coerceIn(0f, 1f).toDouble().pow(gamma.toDouble()).toFloat()

    fun sizeFactor(p: Float, s: BrushSettings): Float =
        if (!s.pressureSize) 1f else s.minSizeRatio + (1f - s.minSizeRatio) * pressureCurve(p, s.pressureGamma)

    fun flowFactor(p: Float, s: BrushSettings): Float =
        if (!s.pressureOpacity) 1f else 0.15f + 0.85f * pressureCurve(p, s.pressureGamma)

    fun stepFor(diameter: Float, spacing: Float): Float = max(0.75f, diameter * spacing)
}
