package com.fatix.drawing

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import com.fatix.animation.AnimationController
import com.fatix.brush.BrushEngine
import com.fatix.brush.BrushSettings
import com.fatix.brush.BrushType
import com.fatix.layer.Compositor
import com.fatix.layer.CompositeAction
import com.fatix.layer.Floating
import com.fatix.layer.HistoryAction
import com.fatix.layer.Layer
import com.fatix.layer.LayerBlend
import com.fatix.layer.LayerProps
import com.fatix.layer.LayerStack
import com.fatix.layer.LiveStroke
import com.fatix.layer.MaskAction
import com.fatix.layer.PatchHistory
import com.fatix.layer.PixelPatchAction
import com.fatix.layer.PropsAction
import com.fatix.layer.StrokeBlend
import com.fatix.layer.StructureAction
import com.fatix.layer.cropBitmap
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

data class LayerInfo(
    val id: Int, val name: String, val isGroup: Boolean, val depth: Int, val visible: Boolean,
    val opacity: Float, val blend: LayerBlend, val alphaLock: Boolean, val clipped: Boolean,
    val hasMask: Boolean, val expanded: Boolean, val isAnimated: Boolean = false
)

class OpResult(val dirty: Rect? = null, val error: String? = null)

class Selection(val path: Path) {
    val bounds = RectF().also { path.computeBounds(it, true) }
}

class CanvasSurface(val width: Int, val height: Int, historyBytes: Long, maxLayers: Int, maxRawFrames: Int) {
    val stack = LayerStack(width, height, maxLayers)
    val compositor = Compositor(width, height)
    val history = PatchHistory(historyBytes)
    val engine = BrushEngine()
    val anim = AnimationController(history, maxRawFrames)
    private val strokeBuffer: Bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    private val strokeCanvas = Canvas(strokeBuffer)
    private val srcPaint = Paint().apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC) }
    private val filterPaint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val dstInPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN) }

    var selection: Selection? = null
        private set
    var editMask = false
    var isStroking = false
        private set
    val floating: Floating? get() = compositor.floating

    private var activeSettings: BrushSettings? = null
    private var strokeLayer: Layer? = null
    private var strokeToMask = false
    private var maskBackup: Bitmap? = null
    private var maskCanvas: Canvas? = null
    private var maskSave = 0
    private var propsBefore: LayerProps? = null

    init {
        val l = stack.createLayer("Layer 1")
        stack.roots.add(l)
        stack.active = l
        compositor.renderAll(stack)
    }

    fun full() = Rect(0, 0, width, height)
    fun render(r: Rect) = compositor.render(stack, r)
    fun renderAll() {
        compositor.onion = anim.onionItems()
        compositor.renderAll(stack)
    }

    private fun push(a: HistoryAction) { history.push(a) }

    private fun clampRect(r: RectF, pad: Int): Rect {
        val out = Rect()
        r.roundOut(out)
        out.inset(-pad, -pad)
        if (!out.intersect(0, 0, width, height)) out.setEmpty()
        return out
    }

    // ---------------- strokes ----------------
    fun beginStroke(s: BrushSettings, x: Float, y: Float, p: Float): String? {
        val l = stack.active
        if (l == null || l.isGroup) return "Select a layer to draw on"
        if (!l.visible) return "This layer is hidden"
        if (floating != null) return "Finish the transform first"
        activeSettings = s
        strokeLayer = l
        if (editMask) {
            val m = l.mask ?: return "This layer has no mask"
            val bk = m.copy(Bitmap.Config.ALPHA_8, true) ?: return "Not enough memory"
            maskBackup = bk
            val c = Canvas(m)
            maskSave = c.save()
            selection?.let { c.clipPath(it.path) }
            maskCanvas = c
            strokeToMask = true
            engine.eraseMode = s.type == BrushType.ERASER
            engine.begin(c, s.copy(flow = (s.flow * s.opacity).coerceIn(0.01f, 1f)), width, height, x, y, p)
        } else {
            if (l.alphaLock && s.type == BrushType.ERASER) return "Alpha lock is on: eraser disabled"
            strokeToMask = false
            compositor.live = LiveStroke(l, strokeBuffer, s, selection?.path)
            engine.eraseMode = false
            engine.begin(strokeCanvas, s, width, height, x, y, p)
        }
        isStroking = true
        return null
    }

    fun moveTo(x: Float, y: Float, p: Float) { if (isStroking) engine.moveTo(x, y, p) }
    fun takeFrameDirty(): Rect? = engine.takeFrameDirty()

    fun endStroke(): Rect? {
        if (!isStroking) return null
        engine.end()
        isStroking = false
        val d = engine.dirtyRect()
        val l = strokeLayer
        val s = activeSettings
        if (strokeToMask) {
            maskCanvas?.restoreToCount(maskSave)
            maskCanvas = null
            val bk = maskBackup
            maskBackup = null
            if (l != null && bk != null && d != null) push(PixelPatchAction(l, true, d, cropBitmap(bk, d)))
            bk?.recycle()
            return d
        }
        compositor.live = null
        val bmp = l?.bitmap
        if (l == null || s == null || d == null || bmp == null) return d
        val before = cropBitmap(bmp, d)
        StrokeBlend.apply(Canvas(bmp), strokeBuffer, s, l.alphaLock, selection?.path, d)
        push(PixelPatchAction(l, false, d, before))
        clearBuffer(d)
        return d
    }

    fun cancelStroke(): Rect? {
        if (!isStroking) return null
        engine.abort()
        isStroking = false
        val d = engine.dirtyRect()
        if (strokeToMask) {
            maskCanvas?.restoreToCount(maskSave)
            val m = strokeLayer?.mask
            val bk = maskBackup
            if (m != null && bk != null) Canvas(m).drawBitmap(bk, 0f, 0f, srcPaint)
            bk?.recycle()
            maskBackup = null
            maskCanvas = null
        } else {
            compositor.live = null
            if (d != null) clearBuffer(d)
        }
        return d
    }

    private fun clearBuffer(r: Rect) {
        strokeCanvas.save()
        strokeCanvas.clipRect(r)
        strokeCanvas.drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR)
        strokeCanvas.restore()
    }

    // ---------------- history ----------------
    fun undo(): Boolean { val ok = history.undo(); if (ok) stack.ensureActive(); return ok }
    fun redo(): Boolean { val ok = history.redo(); if (ok) stack.ensureActive(); return ok }

    // ---------------- layers ----------------
    fun layerInfos(): List<LayerInfo> {
        fun info(l: Layer, depth: Int) = LayerInfo(
            l.id, l.name, l.isGroup, depth, l.visible, l.opacity, l.blend, l.alphaLock, l.clipped, l.mask != null, l.expanded, l.isAnimated
        )
        val out = ArrayList<LayerInfo>()
        for (l in stack.roots.asReversed()) {
            out.add(info(l, 0))
            if (l.isGroup && l.expanded) for (c in l.children.asReversed()) out.add(info(c, 1))
        }
        return out
    }

    private fun structural(op: () -> Unit) {
        val before = stack.snapshot()
        op()
        push(StructureAction(stack, before, stack.snapshot()))
    }

    private fun limitReached() =
        if (stack.paintLayerCount() >= stack.maxLayers) "Layer limit reached (${stack.maxLayers})" else null

    fun addLayer(): String? {
        limitReached()?.let { return it }
        structural {
            val l = stack.createLayer("Layer ${stack.nextId}")
            stack.insertAbove(stack.active, l)
            stack.active = l
        }
        return null
    }

    fun duplicate(): String? {
        val a = stack.active ?: return "No layer selected"
        if (a.isGroup) return "Groups cannot be duplicated"
        limitReached()?.let { return it }
        structural {
            val c = stack.createLayer(a.name + " copy")
            Canvas(c.bitmap!!).drawBitmap(a.bitmap!!, 0f, 0f, null)
            a.mask?.let { c.mask = it.copy(Bitmap.Config.ALPHA_8, true) }
            c.applyProps(a.props().copy(name = c.name))
            stack.insertAbove(a, c)
            stack.active = c
        }
        return null
    }

    fun deleteActive(): String? {
        val a = stack.active ?: return "No layer selected"
        if (a.isAnimated || a.children.any { it.isAnimated }) return "Exit animation mode before deleting the animated layer"
        val remaining = stack.paintLayers().count { it !== a && it.parent !== a }
        if (remaining < 1) return "Cannot delete the last layer"
        structural { stack.remove(a); stack.active = null; stack.ensureActive() }
        return null
    }

    fun moveActive(up: Boolean): String? {
        val a = stack.active ?: return "No layer selected"
        val before = stack.snapshot()
        if (!stack.move(a, up)) return null
        push(StructureAction(stack, before, stack.snapshot()))
        return null
    }

    fun groupActive(): String? {
        val a = stack.active ?: return "No layer selected"
        if (a.isGroup) return "Already a group"
        if (a.parent != null) return "Layer is already in a group"
        structural { stack.wrapInGroup(a) }
        return null
    }

    fun ungroupActive(): String? {
        val a = stack.active ?: return "No layer selected"
        val g = if (a.isGroup) a else a.parent ?: return "Not in a group"
        structural { stack.ungroup(g); stack.active = a.takeIf { !it.isGroup } ; stack.ensureActive() }
        return null
    }

    fun mergeDown(): String? {
        val upper = stack.active ?: return "No layer selected"
        if (upper.isGroup) return "Select a layer, not a group"
        val list = stack.siblings(upper)
        val i = list.indexOf(upper)
        if (i <= 0) return "No layer below to merge into"
        val lower = list[i - 1]
        if (lower.isGroup) return "Cannot merge into a group"
        if (upper.isAnimated || lower.isAnimated) return "Exit animation mode before merging the animated layer"
        if (upper.mask != null || lower.mask != null) return "Remove layer masks before merging"
        val lbmp = lower.bitmap ?: return null
        val before = stack.snapshot()
        val patch = PixelPatchAction(lower, false, full(), cropBitmap(lbmp, full()))
        if (upper.visible) compositor.drawLayerOnto(Canvas(lbmp), upper, if (upper.clipped) lower else null)
        list.remove(upper)
        stack.active = lower
        push(CompositeAction(listOf(patch, StructureAction(stack, before, stack.snapshot()))))
        return null
    }

    fun flatten(): String? {
        if (anim.enabled) return "Exit animation mode before flattening"
        if (stack.paintLayerCount() < 2) return "Nothing to flatten"
        val before = stack.snapshot()
        compositor.renderAll(stack)
        val flat = stack.createLayer("Flattened")
        Canvas(flat.bitmap!!).drawBitmap(compositor.output, 0f, 0f, null)
        stack.restore(listOf(LayerStack.Node(flat, emptyList())))
        stack.active = flat
        val kept = history.push(StructureAction(stack, before, stack.snapshot()))
        return if (kept) null else "Flattened. This was too large to undo; history was cleared"
    }

    fun importImage(bmp: Bitmap): String? {
        limitReached()?.let { return it }
        structural {
            val l = stack.createLayer("Image")
            val s = min(width / bmp.width.toFloat(), height / bmp.height.toFloat())
            val w = bmp.width * s
            val h = bmp.height * s
            val dst = RectF((width - w) / 2f, (height - h) / 2f, (width + w) / 2f, (height + h) / 2f)
            Canvas(l.bitmap!!).drawBitmap(bmp, null, dst, filterPaint)
            stack.insertAbove(stack.active, l)
            stack.active = l
        }
        return null
    }

    private fun editProps(l: Layer, block: Layer.() -> Unit) {
        val before = l.props()
        l.block()
        val after = l.props()
        if (before != after) push(PropsAction(l, before, after))
    }

    fun rename(l: Layer, name: String) = editProps(l) { this.name = name.ifBlank { this.name } }
    fun setVisible(l: Layer, v: Boolean) = editProps(l) { visible = v }
    fun setBlend(l: Layer, b: LayerBlend) = editProps(l) { blend = b }
    fun setAlphaLock(l: Layer, v: Boolean) = editProps(l) { alphaLock = v }

    fun setClipped(l: Layer, v: Boolean): String? {
        if (v) {
            if (l.isGroup) return "Groups cannot be clipped"
            if (stack.siblings(l).indexOf(l) <= 0) return "Clipping needs a layer below"
        }
        editProps(l) { clipped = v }
        return null
    }

    fun previewOpacity(l: Layer, v: Float) {
        if (propsBefore == null) propsBefore = l.props()
        l.opacity = v.coerceIn(0f, 1f)
    }

    fun commitOpacity(l: Layer) {
        val b = propsBefore ?: return
        propsBefore = null
        val a = l.props()
        if (a != b) push(PropsAction(l, b, a))
    }

    fun addMask(l: Layer): String? {
        if (l.isGroup) return "Groups cannot have masks"
        if (l.mask != null) return "Layer already has a mask"
        val m = stack.newMask()
        l.mask = m
        push(MaskAction(l, null, m))
        return null
    }

    fun removeMask(l: Layer) {
        val m = l.mask ?: return
        l.mask = null
        editMask = false
        push(MaskAction(l, m, null))
    }

    /** Clears the active layer (or the selected area). In mask mode, resets the mask to fully visible. */
    fun clearActive(): OpResult {
        val l = stack.active
        if (l == null || l.isGroup) return OpResult(error = "Select a layer first")
        val sel = selection
        val rect = if (sel != null) clampRect(sel.bounds, 1) else full()
        if (rect.isEmpty) return OpResult()
        val bmp = (if (editMask) l.mask else l.bitmap) ?: return OpResult(error = "This layer has no mask")
        val before = cropBitmap(bmp, rect)
        val c = Canvas(bmp)
        c.save()
        c.clipRect(rect)
        sel?.let { c.clipPath(it.path) }
        if (editMask) c.drawColor(Color.WHITE) else c.drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR)
        c.restore()
        push(PixelPatchAction(l, editMask, rect, before))
        return OpResult(dirty = rect)
    }

    // ---------------- selection & transform ----------------
    fun setSelection(path: Path?) { selection = path?.let { Selection(it) } }

    fun selectAll() {
        val p = Path()
        p.addRect(0f, 0f, width.toFloat(), height.toFloat(), Path.Direction.CW)
        selection = Selection(p)
    }

    private fun mapBounds(f: Floating): RectF {
        val r = RectF(0f, 0f, f.bitmap.width.toFloat(), f.bitmap.height.toFloat())
        f.matrix.mapRect(r)
        return r
    }

    fun beginTransform(): OpResult {
        val sel = selection ?: return OpResult(error = "Make a selection first")
        val l = stack.active
        if (l == null || l.isGroup || !l.visible) return OpResult(error = "Select a visible layer")
        if (editMask) return OpResult(error = "Turn off mask editing first")
        val bmp = l.bitmap ?: return OpResult()
        val b = clampRect(sel.bounds, 0)
        if (b.isEmpty) return OpResult(error = "Selection is empty")
        val original = cropBitmap(bmp, b)
        val fb = Bitmap.createBitmap(b.width(), b.height(), Bitmap.Config.ARGB_8888)
        val fc = Canvas(fb)
        fc.drawBitmap(original, 0f, 0f, null)
        val p = Path(sel.path)
        p.offset(-b.left.toFloat(), -b.top.toFloat())
        dstInPaint.style = Paint.Style.FILL
        fc.drawPath(p, dstInPaint)
        val c = Canvas(bmp)
        c.save()
        c.clipPath(sel.path)
        c.drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR)
        c.restore()
        val m = Matrix()
        m.setTranslate(b.left.toFloat(), b.top.toFloat())
        compositor.floating = Floating(l, fb, b, original, m)
        return OpResult(dirty = b)
    }

    fun transformFloating(op: (Matrix) -> Unit): Rect? {
        val f = floating ?: return null
        val old = mapBounds(f)
        op(f.matrix)
        old.union(mapBounds(f))
        return clampRect(old, 2)
    }

    fun applyTransform(): Rect? {
        val f = floating ?: return null
        val bmp = f.layer.bitmap ?: return null
        val fin = clampRect(mapBounds(f), 2)
        fin.union(f.origin)
        val before = cropBitmap(bmp, fin)
        Canvas(before).drawBitmap(
            f.original, (f.origin.left - fin.left).toFloat(), (f.origin.top - fin.top).toFloat(), srcPaint
        )
        compositor.floating = null
        Canvas(bmp).drawBitmap(f.bitmap, f.matrix, filterPaint)
        push(PixelPatchAction(f.layer, false, fin, before))
        selection?.let {
            val p = Path(it.path)
            val m = Matrix(f.matrix)
            m.preTranslate(-f.origin.left.toFloat(), -f.origin.top.toFloat())
            p.transform(m)
            selection = Selection(p)
        }
        return fin
    }

    fun cancelTransform(): Rect? {
        val f = floating ?: return null
        val bmp = f.layer.bitmap ?: return null
        compositor.floating = null
        Canvas(bmp).drawBitmap(f.original, f.origin.left.toFloat(), f.origin.top.toFloat(), srcPaint)
        return Rect(f.origin).also { it.union(clampRect(mapBounds(f), 2)) }
    }

    // ---------------- gradient / eyedropper / export ----------------
    fun applyGradient(x0: Float, y0: Float, x1: Float, y1: Float, radial: Boolean, c0: Int, c1: Int): OpResult {
        val l = stack.active
        if (l == null || l.isGroup || !l.visible) return OpResult(error = "Select a visible layer")
        if (editMask) return OpResult(error = "Gradient works on layer pixels, not masks")
        val len = hypot(x1 - x0, y1 - y0)
        if (len < 2f) return OpResult()
        val sel = selection
        val rect = if (sel != null) clampRect(sel.bounds, 1) else full()
        if (rect.isEmpty) return OpResult()
        val bmp = l.bitmap ?: return OpResult()
        val before = cropBitmap(bmp, rect)
        val shader: Shader = if (radial) RadialGradient(x0, y0, max(len, 1f), c0, c1, Shader.TileMode.CLAMP)
        else LinearGradient(x0, y0, x1, y1, c0, c1, Shader.TileMode.CLAMP)
        val p = Paint()
        p.shader = shader
        if (l.alphaLock) p.xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC_ATOP)
        val c = Canvas(bmp)
        c.save()
        c.clipRect(rect)
        sel?.let { c.clipPath(it.path) }
        c.drawRect(0f, 0f, width.toFloat(), height.toFloat(), p)
        c.restore()
        push(PixelPatchAction(l, false, rect, before))
        return OpResult(dirty = rect)
    }

    fun sampleColor(x: Float, y: Float): Int? {
        val ix = x.toInt()
        val iy = y.toInt()
        if (ix < 0 || iy < 0 || ix >= width || iy >= height) return null
        val px = compositor.output.getPixel(ix, iy)
        val a = Color.alpha(px) / 255f
        return Color.rgb(
            (Color.red(px) * a + 255f * (1f - a)).toInt(),
            (Color.green(px) * a + 255f * (1f - a)).toInt(),
            (Color.blue(px) * a + 255f * (1f - a)).toInt()
        )
    }

    fun exportBitmap(background: Int = Color.WHITE): Bitmap {
        val savedOnion = compositor.onion
        compositor.onion = emptyList()
        compositor.renderAll(stack)
        val b = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        c.drawColor(background)
        c.drawBitmap(compositor.output, 0f, 0f, null)
        compositor.onion = savedOnion
        compositor.renderAll(stack)
        return b
    }
}
