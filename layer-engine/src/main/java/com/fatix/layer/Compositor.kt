package com.fatix.layer

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.PorterDuffXfermode
import android.graphics.Rect
import com.fatix.brush.BrushSettings
import com.fatix.brush.BrushType

/** A stroke being drawn into [buffer] that is previewed (not yet committed) on [layer]. */
class LiveStroke(val layer: Layer, val buffer: Bitmap, val settings: BrushSettings, val clip: Path?)

/** A neighbouring animation frame drawn tinted beneath the animated layer (onion skin). */
class OnionItem(val bitmap: Bitmap, val tint: Int, val alpha: Float)

/** Pixels lifted from [layer] that are being transformed with [matrix] (local bitmap -> canvas). */
class Floating(val layer: Layer, val bitmap: Bitmap, val origin: Rect, val original: Bitmap, val matrix: Matrix)

object StrokeBlend {
    private val dstOut = PorterDuffXfermode(PorterDuff.Mode.DST_OUT)
    private val srcAtop = PorterDuffXfermode(PorterDuff.Mode.SRC_ATOP)
    private val paint = Paint()

    fun apply(c: Canvas, buffer: Bitmap, s: BrushSettings, alphaLock: Boolean, clip: Path?, rect: Rect?) {
        if (s.type == BrushType.ERASER && alphaLock) return
        paint.alpha = (s.opacity.coerceIn(0f, 1f) * 255f).toInt()
        paint.xfermode = when {
            s.type == BrushType.ERASER -> dstOut
            alphaLock -> srcAtop
            else -> null
        }
        c.save()
        if (rect != null) c.clipRect(rect)
        if (clip != null) c.clipPath(clip)
        c.drawBitmap(buffer, 0f, 0f, paint)
        c.restore()
    }
}

class Compositor(private val w: Int, private val h: Int) {
    private class Scratch(w: Int, h: Int) {
        val bmp: Bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
    }

    val output: Bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
    private val out = Canvas(output)
    private var scratchA: Scratch? = null
    private var scratchB: Scratch? = null
    private var scratchG: Scratch? = null

    var live: LiveStroke? = null
    var onion: List<OnionItem> = emptyList()
    private val onionPaint = Paint()
    private val onionFilters = HashMap<Int, PorterDuffColorFilter>()
    var floating: Floating? = null

    private val paint = Paint()
    private val dstInPaint = Paint().apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN) }
    private val filterPaint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val modes = LayerBlend.values().associateWith { PorterDuffXfermode(it.mode) }

    private fun a() = scratchA ?: Scratch(w, h).also { scratchA = it }
    private fun b() = scratchB ?: Scratch(w, h).also { scratchB = it }
    private fun g() = scratchG ?: Scratch(w, h).also { scratchG = it }

    fun trimScratch() { scratchA = null; scratchB = null; scratchG = null }

    fun renderAll(stack: LayerStack) = render(stack, Rect(0, 0, w, h))

    fun render(stack: LayerStack, rect: Rect) {
        if (rect.isEmpty) return
        out.save()
        out.clipRect(rect)
        out.drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR)
        drawList(out, stack.roots, rect)
        out.restore()
    }

    /** Draws one layer (with its blend, opacity, mask, clipping) onto [target]; used by merge. */
    fun drawLayerOnto(target: Canvas, layer: Layer, base: Layer?) {
        val l = live; val f = floating
        live = null; floating = null
        drawPaint(target, layer, base, Rect(0, 0, w, h))
        live = l; floating = f
    }

    private fun clearRegion(c: Canvas) { c.drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR) }

    private fun drawList(target: Canvas, list: List<Layer>, rect: Rect) {
        var base: Layer? = null
        for (l in list) {
            if (!l.isGroup && !l.clipped) base = l
            if (!l.visible) continue
            if (l.isGroup) drawGroup(target, l, rect)
            else drawPaint(target, l, if (l.clipped) base else null, rect)
        }
    }

    private fun drawGroup(target: Canvas, group: Layer, rect: Rect) {
        val s = g()
        s.canvas.save(); s.canvas.clipRect(rect); clearRegion(s.canvas)
        drawList(s.canvas, group.children, rect)
        s.canvas.restore()
        paint.alpha = (group.opacity.coerceIn(0f, 1f) * 255f).toInt()
        paint.xfermode = modes.getValue(group.blend)
        target.drawBitmap(s.bmp, rect, rect, paint)
    }

    private fun drawPaint(target: Canvas, layer: Layer, base: Layer?, rect: Rect) {
        if (layer.clipped && base != null && !base.visible) return
        var src = layer.bitmap ?: return
        if (layer.isAnimated && onion.isNotEmpty()) {
            for (o in onion) {
                onionPaint.alpha = (o.alpha.coerceIn(0f, 1f) * 255f).toInt()
                onionPaint.colorFilter = onionFilters.getOrPut(o.tint) { PorterDuffColorFilter(o.tint, PorterDuff.Mode.SRC_ATOP) }
                target.drawBitmap(o.bitmap, rect, rect, onionPaint)
            }
        }
        val lv = live
        val fl = floating
        val liveHere = lv != null && lv.layer === layer
        val floatHere = fl != null && fl.layer === layer
        if (liveHere || floatHere) {
            val s = a()
            s.canvas.save(); s.canvas.clipRect(rect); clearRegion(s.canvas)
            s.canvas.drawBitmap(src, 0f, 0f, null)
            if (liveHere && lv != null) StrokeBlend.apply(s.canvas, lv.buffer, lv.settings, layer.alphaLock, lv.clip, null)
            if (floatHere && fl != null) s.canvas.drawBitmap(fl.bitmap, fl.matrix, filterPaint)
            s.canvas.restore()
            src = s.bmp
        }
        val mask = layer.mask
        val needClip = layer.clipped && base != null
        if (mask == null && !needClip) {
            paint.alpha = (layer.opacity.coerceIn(0f, 1f) * 255f).toInt()
            paint.xfermode = modes.getValue(layer.blend)
            target.drawBitmap(src, rect, rect, paint)
            return
        }
        val s = b()
        s.canvas.save(); s.canvas.clipRect(rect); clearRegion(s.canvas)
        s.canvas.drawBitmap(src, 0f, 0f, null)
        if (mask != null) s.canvas.drawBitmap(mask, 0f, 0f, dstInPaint)
        if (needClip && base != null) {
            base.bitmap?.let { s.canvas.drawBitmap(it, 0f, 0f, dstInPaint) }
            base.mask?.let { s.canvas.drawBitmap(it, 0f, 0f, dstInPaint) }
        }
        s.canvas.restore()
        paint.alpha = (layer.opacity.coerceIn(0f, 1f) * 255f).toInt()
        paint.xfermode = modes.getValue(layer.blend)
        target.drawBitmap(s.bmp, rect, rect, paint)
    }
}
