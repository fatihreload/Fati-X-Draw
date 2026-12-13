package com.fatix.layer

import android.graphics.Bitmap
import android.graphics.PorterDuff

enum class LayerBlend(val label: String, val mode: PorterDuff.Mode) {
    NORMAL("Normal", PorterDuff.Mode.SRC_OVER),
    MULTIPLY("Multiply", PorterDuff.Mode.MULTIPLY),
    SCREEN("Screen", PorterDuff.Mode.SCREEN),
    OVERLAY("Overlay", PorterDuff.Mode.OVERLAY),
    DARKEN("Darken", PorterDuff.Mode.DARKEN),
    LIGHTEN("Lighten", PorterDuff.Mode.LIGHTEN),
    ADD("Add", PorterDuff.Mode.ADD)
}

data class LayerProps(
    val name: String,
    val visible: Boolean,
    val opacity: Float,
    val blend: LayerBlend,
    val alphaLock: Boolean,
    val clipped: Boolean
)

class Layer(val id: Int, var name: String, val isGroup: Boolean, val bitmap: Bitmap?) {
    var mask: Bitmap? = null
    var visible = true
    var opacity = 1f
    var blend = LayerBlend.NORMAL
    var alphaLock = false
    var clipped = false
    var expanded = true
    var isAnimated = false
    var parent: Layer? = null
    val children = ArrayList<Layer>()

    fun props() = LayerProps(name, visible, opacity, blend, alphaLock, clipped)

    fun applyProps(p: LayerProps) {
        name = p.name; visible = p.visible; opacity = p.opacity
        blend = p.blend; alphaLock = p.alphaLock; clipped = p.clipped
    }

    fun bytes(): Long = (bitmap?.byteCount ?: 0).toLong() + (mask?.byteCount ?: 0).toLong()
}
