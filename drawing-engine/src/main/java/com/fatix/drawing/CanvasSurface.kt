package com.fatix.drawing

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Rect
import com.fatix.brush.BrushEngine
import com.fatix.brush.BrushSettings
import com.fatix.brush.BrushType

/** One paint layer + a transient stroke buffer. Strokes are committed with the brush opacity. */
class CanvasSurface(val width: Int, val height: Int, historyBytes: Long) {
    val layer: Bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    val strokeBuffer: Bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    val engine = BrushEngine()
    val history = PatchHistory(historyBytes)

    var activeSettings: BrushSettings? = null
        private set
    var isStroking = false
        private set

    private val layerCanvas = Canvas(layer)
    private val strokeCanvas = Canvas(strokeBuffer)
    private val commitPaint = Paint()
    private val dstOut = PorterDuffXfermode(PorterDuff.Mode.DST_OUT)

    fun beginStroke(s: BrushSettings, x: Float, y: Float, p: Float) {
        activeSettings = s
        isStroking = true
        engine.begin(strokeCanvas, s, width, height, x, y, p)
    }

    fun moveTo(x: Float, y: Float, p: Float) {
        if (isStroking) engine.moveTo(x, y, p)
    }

    fun endStroke() {
        if (!isStroking) return
        engine.end()
        val s = activeSettings
        val d = engine.dirtyRect()
        isStroking = false
        if (s == null || d == null) return
        val before = cropBitmap(layer, d)
        commitPaint.alpha = (s.opacity.coerceIn(0f, 1f) * 255f).toInt()
        commitPaint.xfermode = if (s.type == BrushType.ERASER) dstOut else null
        layerCanvas.drawBitmap(strokeBuffer, d, d, commitPaint)
        history.push(PatchHistory.Entry(d, before))
        clearBuffer(d)
    }

    fun cancelStroke() {
        engine.abort()
        engine.dirtyRect()?.let { clearBuffer(it) }
        isStroking = false
    }

    fun undo(): Boolean = history.undo(layer)
    fun redo(): Boolean = history.redo(layer)

    fun clear() {
        val full = Rect(0, 0, width, height)
        history.push(PatchHistory.Entry(full, cropBitmap(layer, full)))
        layer.eraseColor(Color.TRANSPARENT)
    }

    fun exportBitmap(background: Int = Color.WHITE): Bitmap {
        val b = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        c.drawColor(background)
        c.drawBitmap(layer, 0f, 0f, null)
        return b
    }

    private fun clearBuffer(r: Rect) {
        strokeCanvas.save()
        strokeCanvas.clipRect(r)
        strokeCanvas.drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR)
        strokeCanvas.restore()
    }
}
