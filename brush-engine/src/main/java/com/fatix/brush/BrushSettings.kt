package com.fatix.brush

data class BrushSettings(
    val type: BrushType,
    val size: Float,
    val opacity: Float,
    val spacing: Float,
    val stabilization: Float,
    val hardness: Float,
    val flow: Float,
    val scatter: Float,
    val grain: Float,
    val rotationJitter: Boolean,
    val pressureSize: Boolean,
    val pressureOpacity: Boolean,
    val minSizeRatio: Float,
    val pressureGamma: Float = 1f,
    val color: Int = 0xFF000000.toInt()
)

object BrushPresets {
    fun default(type: BrushType): BrushSettings = when (type) {
        BrushType.PENCIL -> BrushSettings(type, 6f, 0.9f, 0.08f, 0.1f, 0.6f, 0.5f, 0f, 0.7f, true, true, true, 0.5f)
        BrushType.INK -> BrushSettings(type, 8f, 1f, 0.05f, 0.4f, 0.95f, 1f, 0f, 0f, false, true, false, 0.25f)
        BrushType.MARKER -> BrushSettings(type, 28f, 0.8f, 0.08f, 0.2f, 0.85f, 1f, 0f, 0f, false, false, false, 1f)
        BrushType.WATERCOLOR -> BrushSettings(type, 60f, 0.5f, 0.1f, 0.3f, 0.2f, 0.18f, 0.05f, 0.5f, true, true, true, 0.6f)
        BrushType.OIL -> BrushSettings(type, 40f, 1f, 0.07f, 0.25f, 0.7f, 0.85f, 0f, 0.8f, false, true, false, 0.6f)
        BrushType.AIRBRUSH -> BrushSettings(type, 90f, 1f, 0.04f, 0.2f, 0f, 0.07f, 0f, 0f, false, false, true, 1f)
        BrushType.ERASER -> BrushSettings(type, 40f, 1f, 0.06f, 0.15f, 0.8f, 1f, 0f, 0f, false, true, false, 0.4f)
    }
}
