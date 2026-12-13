package com.fatix.drawing

import android.content.ComponentCallbacks2
import android.content.Context
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.util.AttributeSet
import android.view.MotionEvent
import android.os.SystemClock
import android.view.View
import com.fatix.animation.AnimState
import com.fatix.animation.OnionSettings
import java.io.File
import com.fatix.brush.BrushPresets
import com.fatix.brush.BrushSettings
import com.fatix.brush.BrushType
import com.fatix.brush.SymmetryMode
import com.fatix.layer.LayerBlend
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

enum class Tool { BRUSH, EYEDROPPER, GRADIENT, SELECT_RECT, SELECT_LASSO }

class DrawingView @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null
) : View(context, attrs) {

    private enum class Mode { IDLE, ACTION, GESTURE }

    private val maxMb = Runtime.getRuntime().maxMemory() / (1024 * 1024)
    val canvasSize = when {
        maxMb >= 640 -> 2048
        maxMb >= 320 -> 1536
        else -> 1024
    }
    private val layerBytes = canvasSize.toLong() * canvasSize * 4L
    private val maxLayers = (((maxMb * 1024L * 1024L) / 2L - 5L * layerBytes) / layerBytes).toInt().coerceIn(3, 24)
    private val historyBudget = minOf(96L * 1024 * 1024, maxMb * 1024 * 1024 / 6)

    private val maxRawFrames = (((maxMb * 1024L * 1024L) * 18L / 100L) / layerBytes).toInt().coerceIn(6, 14)

    val surface = CanvasSurface(canvasSize, canvasSize, historyBudget, maxLayers, maxRawFrames)

    var brush: BrushSettings = BrushPresets.default(BrushType.PENCIL)
    var tool = Tool.BRUSH
        set(v) { if (field != v) { cancelAction(); field = v; invalidate() } }
    var gradientRadial = false
    var gradientFade = false
    var secondaryColor = Color.WHITE

    var onHistoryChanged: ((canUndo: Boolean, canRedo: Boolean) -> Unit)? = null
    var onLayersChanged: ((layers: List<LayerInfo>, activeId: Int, editMask: Boolean) -> Unit)? = null
    var onSelectionChanged: ((hasSelection: Boolean, transforming: Boolean) -> Unit)? = null
    var onAnimationChanged: ((AnimState) -> Unit)? = null
    var onColorPicked: ((color: Int, final: Boolean) -> Unit)? = null
    var onMessage: ((String) -> Unit)? = null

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

    // two-finger gesture state (screen space for navigation, canvas space for transform)
    private var pMidX = 0f; private var pMidY = 0f; private var pDist = 1f; private var pAngle = 0f
    private var lastX = 0f; private var lastY = 0f

    // tool overlays
    private var dropping = false
    private var dropX = 0f; private var dropY = 0f; private var dropColor = Color.BLACK
    private var gradActive = false
    private var gX0 = 0f; private var gY0 = 0f; private var gX1 = 0f; private var gY1 = 0f
    private var selecting = false
    private var sAx = 0f; private var sAy = 0f; private var sBx = 0f; private var sBy = 0f
    private val lasso = Path()

    private val layerPaint = Paint()
    private val paperPaint = Paint().apply { color = Color.WHITE }
    private val gridPaint = Paint().apply { color = 0x33000000; style = Paint.Style.STROKE }
    private val axisPaint = Paint().apply { color = 0xAA8B5CF6.toInt(); style = Paint.Style.STROKE }
    private val antsBg = Paint().apply { color = Color.WHITE; style = Paint.Style.STROKE }
    private val antsFg = Paint().apply { color = 0xFF6D28D9.toInt(); style = Paint.Style.STROKE }
    private val guidePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFEC4899.toInt(); style = Paint.Style.STROKE }
    private val loupeFill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val loupeRing = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; color = Color.WHITE }

    private val memCallbacks = object : ComponentCallbacks2 {
        override fun onConfigurationChanged(newConfig: Configuration) {}
        override fun onLowMemory() { trimMemory() }
        override fun onTrimMemory(level: Int) {
            if (level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW) trimMemory()
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        context.applicationContext.registerComponentCallbacks(memCallbacks)
        notifyAll3()
    }

    override fun onDetachedFromWindow() {
        stopPlayback()
        context.applicationContext.unregisterComponentCallbacks(memCallbacks)
        super.onDetachedFromWindow()
    }

    // ---------------- notifications ----------------
    private fun toast(m: String) { onMessage?.invoke(m) }
    private fun notifyHistory() { onHistoryChanged?.invoke(surface.history.canUndo, surface.history.canRedo) }
    private fun notifySelection() { onSelectionChanged?.invoke(surface.selection != null, surface.floating != null) }
    private fun notifyLayers() {
        if (surface.editMask && surface.stack.active?.mask == null) surface.editMask = false
        onLayersChanged?.invoke(surface.layerInfos(), surface.stack.active?.id ?: -1, surface.editMask)
    }
    private fun notifyAnim() { onAnimationChanged?.invoke(surface.anim.state()) }
    private fun notifyAll3() { notifyHistory(); notifyLayers(); notifySelection(); notifyAnim() }

    private fun afterChange(full: Boolean = true) {
        if (full) surface.renderAll()
        if (surface.anim.enabled && !surface.anim.playing) surface.anim.refreshCurrentThumb()
        notifyAll3()
        invalidate()
    }

    private fun busy(): Boolean {
        if (surface.anim.playing) { toast("Stop playback first"); return true }
        if (surface.anim.exporting) return true
        if (surface.isStroking) return true
        if (surface.floating != null) { toast("Finish the transform first"); return true }
        return false
    }

    // ---------------- public API: history / canvas ----------------
    fun undo() { if (busy()) return; surface.undo(); afterChange() }
    fun redo() { if (busy()) return; surface.redo(); afterChange() }
    fun clearCanvas() {
        if (busy()) return
        val r = surface.clearActive()
        r.error?.let { toast(it) }
        r.dirty?.let { surface.render(it) }
        afterChange(false)
    }
    fun exportBitmap(): Bitmap = surface.exportBitmap(Color.WHITE)
    fun resetView() { fitView() }
    fun trimMemory() {
        surface.history.trimTo(historyBudget / 4)
        surface.compositor.trimScratch()
        notifyHistory()
    }

    // ---------------- public API: layers ----------------
    private fun layerOp(block: () -> String?) {
        if (busy()) return
        block()?.let { toast(it) }
        afterChange()
    }

    private fun withLayer(id: Int, block: (com.fatix.layer.Layer) -> Unit) {
        if (busy()) return
        val l = surface.stack.find(id) ?: return
        block(l)
        afterChange()
    }

    fun addLayer() = layerOp { surface.addLayer() }
    fun duplicateLayer() = layerOp { surface.duplicate() }
    fun deleteLayer() = layerOp { surface.deleteActive() }
    fun moveLayer(up: Boolean) = layerOp { surface.moveActive(up) }
    fun groupLayer() = layerOp { surface.groupActive() }
    fun ungroupLayer() = layerOp { surface.ungroupActive() }
    fun mergeDown() = layerOp { surface.mergeDown() }
    fun flatten() = layerOp { surface.flatten() }
    fun importImage(bmp: Bitmap) = layerOp { surface.importImage(bmp) }

    fun selectLayer(id: Int) = withLayer(id) { surface.stack.active = it }
    fun setVisible(id: Int, v: Boolean) = withLayer(id) { surface.setVisible(it, v) }
    fun renameLayer(id: Int, name: String) = withLayer(id) { surface.rename(it, name) }
    fun setBlend(id: Int, b: LayerBlend) = withLayer(id) { surface.setBlend(it, b) }
    fun setAlphaLock(id: Int, v: Boolean) = withLayer(id) { surface.setAlphaLock(it, v) }
    fun setClipped(id: Int, v: Boolean) = withLayer(id) { l -> surface.setClipped(l, v)?.let { toast(it) } }
    fun addMask(id: Int) = withLayer(id) { l -> surface.addMask(l)?.let { toast(it) } }
    fun removeMask(id: Int) = withLayer(id) { surface.removeMask(it) }
    fun toggleExpanded(id: Int) {
        val l = surface.stack.find(id) ?: return
        l.expanded = !l.expanded
        notifyLayers()
    }

    fun setEditMask(on: Boolean) {
        if (busy()) return
        if (on && surface.stack.active?.mask == null) { toast("Add a mask to this layer first"); return }
        surface.editMask = on
        notifyLayers()
    }

    fun previewOpacity(id: Int, v: Float) {
        val l = surface.stack.find(id) ?: return
        surface.previewOpacity(l, v)
        surface.renderAll()
        invalidate()
    }

    fun commitOpacity(id: Int) {
        val l = surface.stack.find(id) ?: return
        surface.commitOpacity(l)
        notifyAll3()
    }

    // ---------------- public API: animation ----------------
    private fun afterStrokeUi() {
        if (surface.anim.enabled) { surface.anim.refreshCurrentThumb(); notifyAnim() }
    }

    private fun animOp(block: () -> String?) {
        if (busy()) return
        block()?.let { toast(it) }
        surface.renderAll()
        if (surface.anim.enabled) surface.anim.refreshCurrentThumb()
        notifyAll3()
        invalidate()
    }

    fun startAnimation() = animOp {
        val l = surface.stack.active
        if (l == null || l.isGroup) "Select a paint layer to animate" else surface.anim.enable(l)
    }
    fun exitAnimation() = animOp { surface.anim.disable(); null }
    fun addFrame() = animOp { surface.anim.addFrame(false) }
    fun duplicateFrame() = animOp { surface.anim.addFrame(true) }
    fun deleteFrame() = animOp { surface.anim.deleteFrame() }
    fun moveFrame(delta: Int) = animOp { surface.anim.moveFrame(delta) }
    fun selectFrame(i: Int) = animOp { surface.anim.switchTo(i, true); null }
    fun changeHold(delta: Int) = animOp { surface.anim.changeHold(delta) }
    fun setFps(v: Int) { surface.anim.fps = v.coerceIn(1, 30); notifyAnim() }
    fun setLoop(v: Boolean) { surface.anim.loop = v; notifyAnim() }
    fun setOnion(o: OnionSettings) {
        surface.anim.onion = o
        surface.renderAll()
        notifyAnim()
        invalidate()
    }

    private var playStartMs = 0L
    private var lastShown = -1
    private val playRunnable = object : Runnable {
        override fun run() {
            val a = surface.anim
            if (!a.playing) return
            val total = a.totalTicks().coerceAtLeast(1)
            val tick = ((SystemClock.uptimeMillis() - playStartMs) * a.fps / 1000L).toInt()
            if (!a.loop && tick >= total) { stopPlayback(); return }
            val idx = a.frameAtTick(tick % total)
            if (idx != lastShown) {
                lastShown = idx
                a.showFrame(idx)
                surface.renderAll()
                notifyAnim()
                invalidate()
                a.prefetchAhead(idx, 3)
            }
            postOnAnimation(this)
        }
    }

    fun playAnimation() {
        if (busy()) return
        cancelAction()
        if (!surface.anim.startPlayback()) return
        playStartMs = SystemClock.uptimeMillis()
        lastShown = -1
        notifyAnim()
        postOnAnimation(playRunnable)
    }

    fun pausePlayback() = stopPlayback()

    private fun stopPlayback() {
        val a = surface.anim
        if (!a.playing) return
        removeCallbacks(playRunnable)
        a.stopPlayback()
        surface.renderAll()
        notifyAnim()
        invalidate()
    }

    fun exportAnimation(
        format: AnimationExporter.Format, maxSide: Int, out: File,
        onProgress: (Int, Int) -> Unit, onDone: (String?) -> Unit
    ) {
        if (busy()) { onDone("Busy"); return }
        if (!surface.anim.beginExport()) { onDone("Start an animation first"); return }
        Thread {
            val err = AnimationExporter.export(surface, format, maxSide, out) { i, n -> post { onProgress(i, n) } }
            post {
                surface.anim.endExport()
                surface.renderAll()
                notifyAll3()
                invalidate()
                onDone(err)
            }
        }.start()
    }

    // ---------------- public API: selection ----------------
    fun clearSelection() { if (busy()) return; surface.setSelection(null); notifySelection(); invalidate() }
    fun selectAll() { if (busy()) return; surface.selectAll(); notifySelection(); invalidate() }

    fun beginTransform() {
        if (busy()) return
        val r = surface.beginTransform()
        r.error?.let { toast(it) }
        r.dirty?.let { surface.render(it) }
        notifySelection(); invalidate()
    }

    fun applyTransform() {
        val r = surface.applyTransform()
        r?.let { surface.render(it) }
        notifyAll3(); invalidate()
    }

    fun cancelTransform() {
        val r = surface.cancelTransform()
        r?.let { surface.render(it) }
        notifyAll3(); invalidate()
    }

    // ---------------- view transform ----------------
    private fun scaleNow(): Float {
        viewMatrix.getValues(mv)
        return hypot(mv[Matrix.MSCALE_X], mv[Matrix.MSKEW_Y])
    }

    private fun updateInverse() { viewMatrix.invert(inverse) }

    private fun fitView() {
        if (width == 0 || height == 0) return
        val margin = 16f * resources.displayMetrics.density
        val s = min((width - 2 * margin) / surface.width, (height - 2 * margin) / surface.height)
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

    // ---------------- drawing ----------------
    override fun onDraw(canvas: Canvas) {
        canvas.drawColor(workspaceColor)
        val cw = surface.width.toFloat()
        val ch = surface.height.toFloat()
        val scale = scaleNow()
        canvas.save()
        canvas.concat(viewMatrix)
        canvas.drawRect(0f, 0f, cw, ch, paperPaint)
        layerPaint.isFilterBitmap = scale < 3f
        canvas.drawBitmap(surface.compositor.output, 0f, 0f, layerPaint)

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

        val dash = DashPathEffect(floatArrayOf(8f / scale, 6f / scale), 0f)
        antsBg.strokeWidth = 3f / scale
        antsFg.strokeWidth = 1.5f / scale
        antsFg.pathEffect = dash
        fun ants(p: Path) { canvas.drawPath(p, antsBg); canvas.drawPath(p, antsFg) }

        surface.selection?.let { ants(it.path) }
        surface.floating?.let { f ->
            val q = Path()
            val w = f.bitmap.width.toFloat(); val h = f.bitmap.height.toFloat()
            val pts = floatArrayOf(0f, 0f, w, 0f, w, h, 0f, h)
            f.matrix.mapPoints(pts)
            q.moveTo(pts[0], pts[1]); q.lineTo(pts[2], pts[3]); q.lineTo(pts[4], pts[5]); q.lineTo(pts[6], pts[7]); q.close()
            ants(q)
        }
        if (selecting) {
            if (tool == Tool.SELECT_RECT) {
                val r = Path()
                r.addRect(RectF(min(sAx, sBx), min(sAy, sBy), max(sAx, sBx), max(sAy, sBy)), Path.Direction.CW)
                ants(r)
            } else ants(lasso)
        }
        if (gradActive) {
            guidePaint.strokeWidth = 2f / scale
            canvas.drawLine(gX0, gY0, gX1, gY1, guidePaint)
            canvas.drawCircle(gX0, gY0, 7f / scale, guidePaint)
            canvas.drawCircle(gX1, gY1, 7f / scale, guidePaint)
        }
        canvas.restore()

        if (dropping) {
            val d = resources.displayMetrics.density
            loupeFill.color = dropColor
            loupeRing.strokeWidth = 3f * d
            canvas.drawCircle(dropX, dropY - 64f * d, 28f * d, loupeFill)
            canvas.drawCircle(dropX, dropY - 64f * d, 28f * d, loupeRing)
        }
    }

    // ---------------- touch ----------------
    private fun pressure(e: MotionEvent, hist: Int = -1): Float {
        if (e.getToolType(0) != MotionEvent.TOOL_TYPE_STYLUS) return 1f
        val p = if (hist >= 0) e.getHistoricalPressure(0, hist) else e.getPressure(0)
        return p.coerceIn(0.01f, 1f)
    }

    private fun refreshStroke() {
        surface.takeFrameDirty()?.let { surface.render(it) }
        invalidate()
    }

    private fun sample(x: Float, y: Float, final: Boolean) {
        val c = surface.sampleColor(x, y) ?: return
        dropColor = c
        onColorPicked?.invoke(c, final)
    }

    private fun cancelAction() {
        if (surface.isStroking) {
            surface.cancelStroke()?.let { surface.render(it) }
        }
        dropping = false; gradActive = false; selecting = false
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (surface.anim.playing || surface.anim.exporting) return true
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                mode = Mode.ACTION
                mapPoint(e.x, e.y)
                val x = pt[0]; val y = pt[1]
                lastX = x; lastY = y
                if (surface.floating == null) when (tool) {
                    Tool.BRUSH -> {
                        val err = surface.beginStroke(brush, x, y, pressure(e))
                        if (err != null) { toast(err); mode = Mode.IDLE } else refreshStroke()
                    }
                    Tool.EYEDROPPER -> { dropping = true; dropX = e.x; dropY = e.y; sample(x, y, false) }
                    Tool.GRADIENT -> { gradActive = true; gX0 = x; gY0 = y; gX1 = x; gY1 = y }
                    Tool.SELECT_RECT -> { selecting = true; sAx = x; sAy = y; sBx = x; sBy = y }
                    Tool.SELECT_LASSO -> { selecting = true; lasso.reset(); lasso.moveTo(x, y) }
                }
                invalidate()
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                if (e.pointerCount == 2) {
                    cancelAction()
                    mode = Mode.GESTURE
                    startGesture(e)
                    invalidate()
                }
            }
            MotionEvent.ACTION_MOVE -> when (mode) {
                Mode.ACTION -> handleMove(e)
                Mode.GESTURE -> if (e.pointerCount >= 2) updateGesture(e)
                Mode.IDLE -> {}
            }
            MotionEvent.ACTION_POINTER_UP -> if (mode == Mode.GESTURE) mode = Mode.IDLE
            MotionEvent.ACTION_UP -> {
                if (mode == Mode.ACTION) finishAction()
                mode = Mode.IDLE
                invalidate()
            }
            MotionEvent.ACTION_CANCEL -> {
                if (mode == Mode.ACTION) cancelAction()
                mode = Mode.IDLE
                invalidate()
            }
        }
        return true
    }

    private fun handleMove(e: MotionEvent) {
        if (surface.floating != null) {
            mapPoint(e.getX(0), e.getY(0))
            val x = pt[0]; val y = pt[1]
            val r = surface.transformFloating { it.postTranslate(x - lastX, y - lastY) }
            lastX = x; lastY = y
            r?.let { surface.render(it) }
            invalidate()
            return
        }
        when (tool) {
            Tool.BRUSH -> {
                for (i in 0 until e.historySize) {
                    mapPoint(e.getHistoricalX(0, i), e.getHistoricalY(0, i))
                    surface.moveTo(pt[0], pt[1], pressure(e, i))
                }
                mapPoint(e.getX(0), e.getY(0))
                surface.moveTo(pt[0], pt[1], pressure(e))
                refreshStroke()
            }
            Tool.EYEDROPPER -> {
                mapPoint(e.getX(0), e.getY(0))
                lastX = pt[0]; lastY = pt[1]
                dropX = e.getX(0); dropY = e.getY(0)
                sample(pt[0], pt[1], false)
                invalidate()
            }
            Tool.GRADIENT -> { mapPoint(e.getX(0), e.getY(0)); gX1 = pt[0]; gY1 = pt[1]; invalidate() }
            Tool.SELECT_RECT -> { mapPoint(e.getX(0), e.getY(0)); sBx = pt[0]; sBy = pt[1]; invalidate() }
            Tool.SELECT_LASSO -> { mapPoint(e.getX(0), e.getY(0)); lasso.lineTo(pt[0], pt[1]); invalidate() }
        }
    }

    private fun finishAction() {
        if (surface.floating != null) return
        when (tool) {
            Tool.BRUSH -> {
                surface.endStroke()?.let { surface.render(it) }
                notifyHistory()
                afterStrokeUi()
            }
            Tool.EYEDROPPER -> {
                dropping = false
                sample(lastX, lastY, true)
            }
            Tool.GRADIENT -> {
                gradActive = false
                val c0 = brush.color or 0xFF000000.toInt()
                val c1 = if (gradientFade) (c0 and 0x00FFFFFF) else (secondaryColor or 0xFF000000.toInt())
                val r = surface.applyGradient(gX0, gY0, gX1, gY1, gradientRadial, c0, c1)
                r.error?.let { toast(it) }
                r.dirty?.let { surface.render(it) }
                notifyHistory()
                afterStrokeUi()
            }
            Tool.SELECT_RECT -> {
                selecting = false
                if (hypot(sBx - sAx, sBy - sAy) < 3f) surface.setSelection(null)
                else {
                    val p = Path()
                    p.addRect(RectF(min(sAx, sBx), min(sAy, sBy), max(sAx, sBx), max(sAy, sBy)), Path.Direction.CW)
                    surface.setSelection(p)
                }
                notifySelection()
            }
            Tool.SELECT_LASSO -> {
                selecting = false
                lasso.close()
                val b = RectF()
                lasso.computeBounds(b, true)
                if (b.width() < 3f && b.height() < 3f) surface.setSelection(null)
                else surface.setSelection(Path(lasso))
                notifySelection()
            }
        }
    }

    private fun startGesture(e: MotionEvent) {
        val dx = e.getX(1) - e.getX(0)
        val dy = e.getY(1) - e.getY(0)
        if (surface.floating != null) {
            mapPoint(e.getX(0), e.getY(0)); val x0 = pt[0]; val y0 = pt[1]
            mapPoint(e.getX(1), e.getY(1)); val x1 = pt[0]; val y1 = pt[1]
            pMidX = (x0 + x1) / 2f; pMidY = (y0 + y1) / 2f
            pDist = hypot(x1 - x0, y1 - y0).coerceAtLeast(1f)
            pAngle = Math.toDegrees(atan2((y1 - y0).toDouble(), (x1 - x0).toDouble())).toFloat()
        } else {
            pMidX = (e.getX(0) + e.getX(1)) / 2f
            pMidY = (e.getY(0) + e.getY(1)) / 2f
            pDist = hypot(dx, dy).coerceAtLeast(1f)
            pAngle = Math.toDegrees(atan2(dy, dx).toDouble()).toFloat()
        }
    }

    private fun updateGesture(e: MotionEvent) {
        if (surface.floating != null) { updateFloatingGesture(e); return }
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
        viewMatrix.postRotate(normAngle(angle - pAngle), mx, my)
        pMidX = mx; pMidY = my; pDist = dist; pAngle = angle
        updateInverse()
        invalidate()
    }

    private fun updateFloatingGesture(e: MotionEvent) {
        mapPoint(e.getX(0), e.getY(0)); val x0 = pt[0]; val y0 = pt[1]
        mapPoint(e.getX(1), e.getY(1)); val x1 = pt[0]; val y1 = pt[1]
        val mx = (x0 + x1) / 2f
        val my = (y0 + y1) / 2f
        val dist = hypot(x1 - x0, y1 - y0).coerceAtLeast(1f)
        val angle = Math.toDegrees(atan2((y1 - y0).toDouble(), (x1 - x0).toDouble())).toFloat()
        val ds = (dist / pDist).coerceIn(0.5f, 2f)
        val da = normAngle(angle - pAngle)
        val r = surface.transformFloating { m ->
            m.postTranslate(mx - pMidX, my - pMidY)
            m.postScale(ds, ds, mx, my)
            m.postRotate(da, mx, my)
        }
        pMidX = mx; pMidY = my; pDist = dist; pAngle = angle
        r?.let { surface.render(it) }
        invalidate()
    }

    private fun normAngle(a: Float): Float {
        var d = a
        while (d > 180f) d -= 360f
        while (d < -180f) d += 360f
        return d
    }
}
