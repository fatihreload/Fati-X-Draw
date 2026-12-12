package com.fatix.drawing

import android.content.ComponentCallbacks2
import android.content.Context
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import com.fatix.brush.BrushPresets
import com.fatix.brush.BrushSettings
import com.fatix.brush.BrushType
import com.fatix.brush.SymmetryMode
import kotlin.math.atan2
import kotlin.math.hypot

class DrawingView @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null
) : View(context, attrs) {

    private enum class Mode { IDLE, DRAW, GESTURE }

    private val maxMb = Runtime.getRuntime().maxMemory() / (1024 * 1024)
    private val canvasSize = when {
        maxMb >= 512 -> 2048
        maxMb >= 256 -> 1536
        else -> 1024
    }
    private val historyBudget = minOf(96L * 1024 * 1024, maxMb * 1024 * 1024 / 6)

    val surface = CanvasSurface(canvasSize, canvasSize, historyBudget)

    var brush: BrushSettings = BrushPresets.default(BrushType.PENCIL)
    var onHistoryChanged: ((canUndo: Boolean, canRedo: Boolean) -> Unit)? = null
    var symmetry: SymmetryMode
        get() = surface.engine.symmetry
        set(v) { if (surface.engine.symmetry != v) { surface.engine.symmetry = v; invalidate() } }
    var showGrid = false
        set(v) { if (field != v) { field = v; invalidate() } }
    var workspaceColor = 0xFF1A1426.toInt()
        set(v) { if (field != v) { field = v; invalidate() } }

    private val viewMatrix = Matrix()
    private val inverse = Matrix()
    private val pt = FloatArray(2)
    private val mv = FloatArray(9)
    private var mode = Mode.IDLE
    private var fitted = false

    private var pMidX = 0f; private var pMidY = 0f; private var pDist = 1f; private var pAngle = 0f

    private val layerPaint = Paint()
    private val strokePaint = Paint()
    private val eraserPaint = Paint().apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_OUT) }
    private val paperPaint = Paint().apply { color = Color.WHITE }
    private val gridPaint = Paint().apply { color = 0x33000000; style = Paint.Style.STROKE }
    private val axisPaint = Paint().apply { color = 0xAA8B5CF6.toInt(); style = Paint.Style.STROKE }

    private val memCallbacks = object : ComponentCallbacks2 {
        override fun onConfigurationChanged(newConfig: Configuration) {}
        override fun onLowMemory() { trimHistory() }
        override fun onTrimMemory(level: Int) {
            if (level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW) trimHistory()
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        context.applicationContext.registerComponentCallbacks(memCallbacks)
    }

    override fun onDetachedFromWindow() {
        context.applicationContext.unregisterComponentCallbacks(memCallbacks)
        super.onDetachedFromWindow()
    }

    // ---------- public API ----------
    fun undo() { if (surface.isStroking) return; surface.undo(); afterEdit() }
    fun redo() { if (surface.isStroking) return; surface.redo(); afterEdit() }
    fun clearCanvas() { if (surface.isStroking) return; surface.clear(); afterEdit() }
    fun exportBitmap(): Bitmap = surface.exportBitmap(Color.WHITE)
    fun resetView() { fitView() }
    fun trimHistory() { surface.history.trimTo(historyBudget / 4); notifyHistory() }

    private fun afterEdit() { notifyHistory(); invalidate() }
    private fun notifyHistory() { onHistoryChanged?.invoke(surface.history.canUndo, surface.history.canRedo) }

    // ---------- view transform ----------
    private fun scaleNow(): Float {
        viewMatrix.getValues(mv)
        return hypot(mv[Matrix.MSCALE_X], mv[Matrix.MSKEW_Y])
    }

    private fun updateInverse() { viewMatrix.invert(inverse) }

    private fun fitView() {
        if (width == 0 || height == 0) return
        val margin = 16f * resources.displayMetrics.density
        val s = minOf((width - 2 * margin) / surface.width, (height - 2 * margin) / surface.height)
        viewMatrix.reset()
        viewMatrix.postScale(s, s)
        viewMatrix.postTranslate((width - surface.width * s) / 2f, (height - surface.height * s) / 2f)
        updateInverse()
        fitted = true
        invalidate()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (!fitted) fitView()
    }

    private fun mapPoint(x: Float, y: Float) { pt[0] = x; pt[1] = y; inverse.mapPoints(pt) }

    // ---------- drawing ----------
    override fun onDraw(canvas: Canvas) {
        canvas.drawColor(workspaceColor)
        val cw = surface.width.toFloat()
        val ch = surface.height.toFloat()
        val scale = scaleNow()
        canvas.save()
        canvas.concat(viewMatrix)
        canvas.drawRect(0f, 0f, cw, ch, paperPaint)
        layerPaint.isFilterBitmap = scale < 3f
        val s = surface.activeSettings
        if (surface.isStroking && s != null) {
            if (s.type == BrushType.ERASER) {
                val sc = canvas.saveLayer(0f, 0f, cw, ch, null)
                canvas.drawBitmap(surface.layer, 0f, 0f, layerPaint)
                eraserPaint.alpha = (s.opacity * 255f).toInt()
                eraserPaint.isFilterBitmap = layerPaint.isFilterBitmap
                canvas.drawBitmap(surface.strokeBuffer, 0f, 0f, eraserPaint)
                canvas.restoreToCount(sc)
            } else {
                canvas.drawBitmap(surface.layer, 0f, 0f, layerPaint)
                strokePaint.alpha = (s.opacity * 255f).toInt()
                strokePaint.isFilterBitmap = layerPaint.isFilterBitmap
                canvas.drawBitmap(surface.strokeBuffer, 0f, 0f, strokePaint)
            }
        } else {
            canvas.drawBitmap(surface.layer, 0f, 0f, layerPaint)
        }
        if (showGrid) {
            gridPaint.strokeWidth = 1f / scale
            var g = 0f
            while (g <= cw) { canvas.drawLine(g, 0f, g, ch, gridPaint); g += 64f }
            g = 0f
            while (g <= ch) { canvas.drawLine(0f, g, cw, g, gridPaint); g += 64f }
        }
        if (symmetry != SymmetryMode.NONE) {
            axisPaint.strokeWidth = 2f / scale
            if (symmetry != SymmetryMode.HORIZONTAL) canvas.drawLine(cw / 2f, 0f, cw / 2f, ch, axisPaint)
            if (symmetry != SymmetryMode.VERTICAL) canvas.drawLine(0f, ch / 2f, cw, ch / 2f, axisPaint)
        }
        canvas.restore()
    }

    // ---------- touch ----------
    private fun pressure(e: MotionEvent, hist: Int = -1): Float {
        if (e.getToolType(0) != MotionEvent.TOOL_TYPE_STYLUS) return 1f
        val p = if (hist >= 0) e.getHistoricalPressure(0, hist) else e.getPressure(0)
        return p.coerceIn(0.01f, 1f)
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                mode = Mode.DRAW
                mapPoint(e.x, e.y)
                surface.beginStroke(brush, pt[0], pt[1], pressure(e))
                invalidate()
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                if (e.pointerCount == 2) {
                    if (mode == Mode.DRAW) { surface.cancelStroke() }
                    mode = Mode.GESTURE
                    startGesture(e)
                    invalidate()
                }
            }
            MotionEvent.ACTION_MOVE -> when (mode) {
                Mode.DRAW -> {
                    for (i in 0 until e.historySize) {
                        mapPoint(e.getHistoricalX(0, i), e.getHistoricalY(0, i))
                        surface.moveTo(pt[0], pt[1], pressure(e, i))
                    }
                    mapPoint(e.getX(0), e.getY(0))
                    surface.moveTo(pt[0], pt[1], pressure(e))
                    invalidate()
                }
                Mode.GESTURE -> if (e.pointerCount >= 2) updateGesture(e)
                Mode.IDLE -> {}
            }
            MotionEvent.ACTION_POINTER_UP -> if (mode == Mode.GESTURE) mode = Mode.IDLE
            MotionEvent.ACTION_UP -> {
                if (mode == Mode.DRAW) {
                    surface.endStroke()
                    notifyHistory()
                    invalidate()
                }
                mode = Mode.IDLE
            }
            MotionEvent.ACTION_CANCEL -> {
                if (mode == Mode.DRAW) { surface.cancelStroke(); invalidate() }
                mode = Mode.IDLE
            }
        }
        return true
    }

    private fun startGesture(e: MotionEvent) {
        val dx = e.getX(1) - e.getX(0)
        val dy = e.getY(1) - e.getY(0)
        pMidX = (e.getX(0) + e.getX(1)) / 2f
        pMidY = (e.getY(0) + e.getY(1)) / 2f
        pDist = hypot(dx, dy).coerceAtLeast(1f)
        pAngle = Math.toDegrees(atan2(dy, dx).toDouble()).toFloat()
    }

    private fun updateGesture(e: MotionEvent) {
        val dx = e.getX(1) - e.getX(0)
        val dy = e.getY(1) - e.getY(0)
        val mx = (e.getX(0) + e.getX(1)) / 2f
        val my = (e.getY(0) + e.getY(1)) / 2f
        val dist = hypot(dx, dy).coerceAtLeast(1f)
        val angle = Math.toDegrees(atan2(dy, dx).toDouble()).toFloat()

        viewMatrix.postTranslate(mx - pMidX, my - pMidY)
        val cur = scaleNow()
        val target = (cur * dist / pDist).coerceIn(0.05f, 40f)
        val ds = target / cur
        viewMatrix.postScale(ds, ds, mx, my)
        var da = angle - pAngle
        while (da > 180f) da -= 360f
        while (da < -180f) da += 360f
        viewMatrix.postRotate(da, mx, my)

        pMidX = mx; pMidY = my; pDist = dist; pAngle = angle
        updateInverse()
        invalidate()
    }
}
