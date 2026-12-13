package com.fatix.threed.studio

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Matrix
import android.os.Handler
import android.os.Looper
import android.view.Choreographer
import android.view.MotionEvent
import android.view.Surface
import android.view.SurfaceView
import android.view.ViewGroup
import android.widget.FrameLayout
import com.google.android.filament.android.DisplayHelper
import com.google.android.filament.android.UiHelper
import com.fatix.threed.core.Mat4
import com.fatix.threed.core.Vec3
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.exp
import kotlin.math.hypot

/** Filament-backed viewport. Touch input edits [model]; the model outlives this view. */
class Studio3DView(context: Context, val model: StudioModel) : FrameLayout(context) {
    private val surfaceView = SurfaceView(context)
    private var studio: FilamentStudio? = null
    private var uiHelper: UiHelper? = null
    private val displayHelper = DisplayHelper(context)
    private val handler = Handler(Looper.getMainLooper())
    private val choreographer = Choreographer.getInstance()
    private var running = false
    private var renderRequests = 4
    private var needsSync = true
    private var pendingCapture: ((Bitmap) -> Unit)? = null
    private val freeBuffers = ArrayList<ByteBuffer>()
    private var lastUpload = 0L
    private val slop = 8f * resources.displayMetrics.density

    private val frameCallback = object : Choreographer.FrameCallback {
        override fun doFrame(frameTimeNanos: Long) {
            if (!running) return
            choreographer.postFrameCallback(this)
            renderFrame(frameTimeNanos)
        }
    }

    private val modelListener: () -> Unit = { needsSync = true; requestRender() }

    init {
        addView(surfaceView, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
    }

    fun requestRender() { renderRequests = 4 }

    /** Reads back the next rendered frame (selection highlight hidden). */
    fun capture(callback: (Bitmap) -> Unit) { pendingCapture = callback; requestRender() }

    // ------------------------------------------------------------------ lifecycle
    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        model.addListener(modelListener)
        val bytes = context.assets.open("materials/lit_tex.filamat").use { it.readBytes() }
        val mat = ByteBuffer.allocateDirect(bytes.size).order(ByteOrder.nativeOrder())
        mat.put(bytes); mat.flip()
        val s = FilamentStudio(mat, handler)
        studio = s
        model.lightingDirty = true
        val helper = UiHelper(UiHelper.ContextErrorPolicy.DONT_CHECK)
        helper.renderCallback = object : UiHelper.RendererCallback {
            override fun onNativeWindowChanged(surface: Surface) {
                s.createSwapChain(surface)
                s.attachDisplay { r -> displayHelper.attach(r, surfaceView.display) }
                requestRender()
            }
            override fun onDetachedFromSurface() {
                displayHelper.detach()
                s.destroySwapChain()
            }
            override fun onResized(width: Int, height: Int) {
                s.resize(width, height)
                requestRender()
            }
        }
        helper.attachTo(surfaceView)
        uiHelper = helper
        needsSync = true
        running = true
        choreographer.postFrameCallback(frameCallback)
    }

    override fun onDetachedFromWindow() {
        running = false
        model.removeListener(modelListener)
        choreographer.removeFrameCallback(frameCallback)
        uiHelper?.detach()
        uiHelper = null
        studio?.destroy()
        studio = null
        freeBuffers.clear()
        super.onDetachedFromWindow()
    }

    // ------------------------------------------------------------------ rendering
    private fun fillBuffer(o: com.fatix.threed.core.SceneObject, buf: ByteBuffer) {
        buf.clear()
        model.textureOf(o).copyPixelsToBuffer(buf)
        buf.rewind()
    }

    private fun acquire(): ByteBuffer =
        if (freeBuffers.isNotEmpty()) freeBuffers.removeAt(freeBuffers.size - 1)
        else ByteBuffer.allocateDirect(StudioModel.TEX * StudioModel.TEX * 4).order(ByteOrder.nativeOrder())

    private fun sync(s: FilamentStudio) {
        val ids = model.objects.map { it.id }.toSet()
        for (gid in s.objectIds()) if (gid !in ids) s.removeObject(gid)
        for (o in model.objects) {
            if (!s.hasObject(o.id)) {
                val buf = ByteBuffer.allocateDirect(StudioModel.TEX * StudioModel.TEX * 4).order(ByteOrder.nativeOrder())
                fillBuffer(o, buf)
                s.addObject(o, StudioModel.TEX, StudioModel.TEX, buf)
            }
            s.updateObject(o, o.id == model.selectedId, true)
        }
        if (model.lightingDirty) { s.applyLighting(model.lighting); model.lightingDirty = false }
    }

    private fun uploadDirtyTextures(s: FilamentStudio) {
        val now = System.nanoTime()
        if (now - lastUpload < 30_000_000L) { if (model.objects.any { it.textureDirty }) requestRender(); return }
        for (o in model.objects) {
            if (!o.textureDirty || !s.hasObject(o.id)) continue
            val buf = acquire()
            fillBuffer(o, buf)
            val accepted = s.uploadTexture(o.id, buf) { freeBuffers.add(buf); requestRender() }
            if (accepted) { o.textureDirty = false; lastUpload = now } else freeBuffers.add(buf)
            break
        }
    }

    private fun makeCapture(cb: (Bitmap) -> Unit): (ByteBuffer, Int, Int) -> Unit = { buf, w, h ->
        val raw = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        buf.rewind()
        raw.copyPixelsFromBuffer(buf)
        val m = Matrix().apply { preScale(1f, -1f) }
        val flipped = Bitmap.createBitmap(raw, 0, 0, w, h, m, false)
        raw.recycle()
        cb(flipped)
    }

    private fun renderFrame(frameTimeNanos: Long) {
        val s = studio ?: return
        if (needsSync) { sync(s); needsSync = false }
        uploadDirtyTextures(s)
        if (renderRequests <= 0 && pendingCapture == null) return
        if (renderRequests > 0) renderRequests--
        s.setCamera(model.camera)
        val cb = pendingCapture
        val sel = model.selected()
        if (cb != null && sel != null) s.setHighlight(sel, true, false)
        val captureFn = if (cb != null) makeCapture(cb) else null
        val ok = s.render(frameTimeNanos, captureFn)
        if (cb != null) {
            if (ok) pendingCapture = null
            if (sel != null) s.setHighlight(sel, true, true)
        }
    }

    // ------------------------------------------------------------------ touch
    private var lastX = 0f
    private var lastY = 0f
    private var downX = 0f
    private var downY = 0f
    private var moved = false
    private var multi = false
    private var paintActive = false
    private var pinchDist = 1f
    private var pinchMx = 0f
    private var pinchMy = 0f

    private fun ndcX(px: Float) = 2f * px / width.coerceAtLeast(1) - 1f
    private fun ndcY(py: Float) = 1f - 2f * py / height.coerceAtLeast(1)
    private fun aspect() = width.toFloat() / height.coerceAtLeast(1)

    private fun pressure(e: MotionEvent, hist: Int = -1): Float {
        if (e.getToolType(0) != MotionEvent.TOOL_TYPE_STYLUS) return 1f
        val p = if (hist >= 0) e.getHistoricalPressure(0, hist) else e.getPressure(0)
        return p.coerceIn(0.01f, 1f)
    }

    private fun tryBeginPaint(e: MotionEvent) {
        val sel = model.selected() ?: return
        val hit = model.pick(ndcX(e.x), ndcY(e.y), aspect()) ?: return
        if (hit.first !== sel) return
        model.paintBegin(sel, hit.second, pressure(e))
        paintActive = true
    }

    private fun paintTo(x: Float, y: Float, p: Float) {
        val sel = model.selected() ?: return
        val hit = model.pick(ndcX(x), ndcY(y), aspect()) ?: return
        if (hit.first === sel) model.paintMove(hit.second, p)
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                lastX = e.x; lastY = e.y; downX = e.x; downY = e.y
                moved = false; multi = false; paintActive = false
                if (model.tool == Tool3D.PAINT) tryBeginPaint(e)
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                if (paintActive) { model.paintEnd(); paintActive = false }
                multi = true
                if (e.pointerCount >= 2) {
                    pinchDist = hypot(e.getX(1) - e.getX(0), e.getY(1) - e.getY(0)).coerceAtLeast(1f)
                    pinchMx = (e.getX(0) + e.getX(1)) / 2f; pinchMy = (e.getY(0) + e.getY(1)) / 2f
                }
            }
            MotionEvent.ACTION_MOVE -> {
                if (e.pointerCount >= 2) pinch(e) else if (!multi) drag(e)
            }
            MotionEvent.ACTION_UP -> {
                if (paintActive) { model.paintEnd(); paintActive = false }
                else if (!moved && !multi) tapSelect(e)
                model.commit()
            }
            MotionEvent.ACTION_CANCEL -> {
                if (paintActive) { model.paintEnd(); paintActive = false }
                model.commit()
            }
        }
        requestRender()
        return true
    }

    private fun pinch(e: MotionEvent) {
        val d = hypot(e.getX(1) - e.getX(0), e.getY(1) - e.getY(0)).coerceAtLeast(1f)
        val mx = (e.getX(0) + e.getX(1)) / 2f
        val my = (e.getY(0) + e.getY(1)) / 2f
        model.camera.zoom(d / pinchDist)
        model.camera.pan(mx - pinchMx, my - pinchMy, height.toFloat())
        pinchDist = d; pinchMx = mx; pinchMy = my
        needsSync = true
    }

    private fun drag(e: MotionEvent) {
        if (!moved && hypot(e.x - downX, e.y - downY) < slop) return
        moved = true
        if (paintActive) {
            for (i in 0 until e.historySize) paintTo(e.getHistoricalX(0, i), e.getHistoricalY(0, i), pressure(e, i))
            paintTo(e.x, e.y, pressure(e))
            lastX = e.x; lastY = e.y
            return
        }
        val dx = e.x - lastX
        val dy = e.y - lastY
        lastX = e.x; lastY = e.y
        val cam = model.camera
        val sel = model.selected()
        when {
            model.tool == Tool3D.MOVE && sel != null -> {
                val depth = (sel.position - cam.eye()).dot(cam.forward()).coerceAtLeast(0.2f)
                val u = cam.unitsPerPixel(depth, height.toFloat())
                model.edit { sel.position = sel.position + cam.right() * (dx * u) - cam.up() * (dy * u) }
            }
            model.tool == Tool3D.ROTATE && sel != null -> {
                val r = Mat4.mul(Mat4.axisAngle(cam.up(), dx * 0.5f), Mat4.axisAngle(cam.right(), dy * 0.5f))
                model.edit { sel.rotation = Mat4.toEuler(Mat4.mul(r, Mat4.euler(sel.rotation))) }
            }
            model.tool == Tool3D.SCALE && sel != null -> {
                val f = exp(-dy * 0.006f)
                model.edit {
                    sel.scale = Vec3(
                        (sel.scale.x * f).coerceIn(0.05f, 50f), (sel.scale.y * f).coerceIn(0.05f, 50f), (sel.scale.z * f).coerceIn(0.05f, 50f)
                    )
                }
            }
            else -> { cam.orbit(dx, dy); needsSync = true }
        }
    }

    private fun tapSelect(e: MotionEvent) {
        val hit = model.pick(ndcX(e.x), ndcY(e.y), aspect())
        model.select(hit?.first?.id ?: -1)
    }
}
