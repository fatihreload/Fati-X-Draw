package com.fatix.brush

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.PorterDuffXfermode
import android.graphics.Rect
import android.graphics.RectF
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.math.sqrt

/** Stamp-based brush engine. Draws into a (transparent) stroke buffer canvas. */
class BrushEngine {
    private companion object { const val TIP = 128 }

    var symmetry: SymmetryMode = SymmetryMode.NONE
    var isActive = false
        private set
    var eraseMode = false
    private val frame = RectF()

    private val tips = HashMap<Long, Bitmap>()
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val src = Rect(0, 0, TIP, TIP)
    private val dst = RectF()
    private val rnd = java.util.Random(42)
    private val dirty = RectF()

    private var target: Canvas? = null
    private var st: BrushSettings? = null
    private var tip: Bitmap? = null
    private var cw = 0
    private var ch = 0
    private var rawX = 0f; private var rawY = 0f; private var rawP = 1f
    private var sx = 0f; private var sy = 0f; private var sp = 1f
    private var lastX = 0f; private var lastY = 0f; private var lastP = 1f
    private var toNext = 0f

    fun begin(canvas: Canvas, settings: BrushSettings, width: Int, height: Int, x: Float, y: Float, p: Float) {
        target = canvas; st = settings; cw = width; ch = height
        val color = if (settings.type == BrushType.ERASER) 0xFF000000.toInt() else (settings.color or 0xFF000000.toInt())
        paint.colorFilter = PorterDuffColorFilter(color, PorterDuff.Mode.SRC_IN)
        tip = tipFor(settings)
        dirty.setEmpty()
        frame.setEmpty()
        paint.xfermode = if (eraseMode) PorterDuffXfermode(PorterDuff.Mode.DST_OUT) else null
        rawX = x; rawY = y; rawP = p
        sx = x; sy = y; sp = p
        lastX = x; lastY = y; lastP = p
        isActive = true
        stamp(x, y, p)
        toNext = BrushMath.stepFor(settings.size * BrushMath.sizeFactor(p, settings), settings.spacing)
    }

    fun moveTo(x: Float, y: Float, p: Float) {
        if (!isActive) return
        rawX = x; rawY = y; rawP = p
        advance()
    }

    /** Flushes the stabilizer lag so the stroke reaches the last input point. */
    fun end() {
        if (!isActive) return
        repeat(80) {
            if (hypot(rawX - sx, rawY - sy) < 0.5f) return@repeat
            advance()
        }
        isActive = false
    }

    fun abort() { isActive = false }

    fun dirtyRect(): Rect? {
        if (dirty.isEmpty) return null
        val r = Rect(
            floor(dirty.left).toInt().coerceAtLeast(0),
            floor(dirty.top).toInt().coerceAtLeast(0),
            ceil(dirty.right).toInt().coerceAtMost(cw),
            ceil(dirty.bottom).toInt().coerceAtMost(ch)
        )
        return if (r.isEmpty) null else r
    }

    /** Region touched since the last call (for incremental re-rendering). */
    fun takeFrameDirty(): Rect? {
        if (frame.isEmpty) return null
        val r = Rect(
            floor(frame.left).toInt().coerceAtLeast(0),
            floor(frame.top).toInt().coerceAtLeast(0),
            ceil(frame.right).toInt().coerceAtMost(cw),
            ceil(frame.bottom).toInt().coerceAtMost(ch)
        )
        frame.setEmpty()
        return if (r.isEmpty) null else r
    }

    private fun advance() {
        val s = st ?: return
        val k = 1f - s.stabilization.coerceIn(0f, 1f) * 0.92f
        sx += (rawX - sx) * k
        sy += (rawY - sy) * k
        sp += (rawP - sp) * 0.5f
        val dx = sx - lastX
        val dy = sy - lastY
        val dist = hypot(dx, dy)
        if (dist < 0.01f) return
        var d = toNext
        while (d <= dist) {
            val t = d / dist
            val pp = lastP + (sp - lastP) * t
            stamp(lastX + dx * t, lastY + dy * t, pp)
            d += BrushMath.stepFor(s.size * BrushMath.sizeFactor(pp, s), s.spacing)
        }
        toNext = d - dist
        lastX = sx; lastY = sy; lastP = sp
    }

    private fun stamp(x: Float, y: Float, p: Float) {
        val s = st ?: return
        val dia = s.size * BrushMath.sizeFactor(p, s)
        if (dia < 0.5f) return
        var px = x
        var py = y
        if (s.scatter > 0f) {
            px += (rnd.nextFloat() * 2f - 1f) * dia * s.scatter
            py += (rnd.nextFloat() * 2f - 1f) * dia * s.scatter
        }
        val angle = if (s.rotationJitter) rnd.nextFloat() * 360f else 0f
        paint.alpha = (s.flow * BrushMath.flowFactor(p, s) * 255f).toInt().coerceIn(1, 255)
        drawTip(px, py, dia, angle)
        when (symmetry) {
            SymmetryMode.NONE -> {}
            SymmetryMode.VERTICAL -> drawTip(cw - px, py, dia, -angle)
            SymmetryMode.HORIZONTAL -> drawTip(px, ch - py, dia, -angle)
            SymmetryMode.QUAD -> {
                drawTip(cw - px, py, dia, -angle)
                drawTip(px, ch - py, dia, -angle)
                drawTip(cw - px, ch - py, dia, angle)
            }
        }
    }

    private fun drawTip(px: Float, py: Float, dia: Float, angle: Float) {
        val c = target ?: return
        val b = tip ?: return
        val half = dia / 2f
        c.save()
        c.translate(px, py)
        if (angle != 0f) c.rotate(angle)
        dst.set(-half, -half, half, half)
        c.drawBitmap(b, src, dst, paint)
        c.restore()
        val r = half * 1.42f + 1f
        dirty.union(px - r, py - r, px + r, py + r)
        frame.union(px - r, py - r, px + r, py + r)
    }

    private fun tipFor(s: BrushSettings): Bitmap {
        val key = s.type.ordinal * 1_000_000L + (s.hardness * 100).toInt() * 1000L + (s.grain * 100).toInt()
        return tips.getOrPut(key) { buildTip(s.type, s.hardness, s.grain) }
    }

    private fun buildTip(type: BrushType, hardness: Float, grain: Float): Bitmap {
        val n = TIP
        val px = IntArray(n * n)
        val c = (n - 1) / 2f
        val rn = java.util.Random(type.ordinal * 31L + 7L)
        val noise = FloatArray(n * n) { rn.nextFloat() }
        val col = FloatArray(n) { rn.nextFloat() }
        for (y in 0 until n) for (x in 0 until n) {
            val dx = (x - c) / c
            val dy = (y - c) / c
            val r = sqrt(dx * dx + dy * dy)
            var a = when {
                r >= 1f -> 0f
                r <= hardness -> 1f
                else -> 1f - (r - hardness) / (1f - hardness + 1e-4f)
            }
            a = a * a * (3f - 2f * a)
            val nz = noise[y * n + x]
            when (type) {
                BrushType.PENCIL -> a *= 1f - grain * 0.75f * nz
                BrushType.WATERCOLOR -> {
                    val edge = if (r > 0.55f && r < 1f) (r - 0.55f) / 0.45f else 0f
                    a = (a * (1f + 0.5f * edge)).coerceAtMost(1f) * (1f - grain * 0.4f * nz)
                }
                BrushType.OIL -> {
                    val stripe = 0.5f + 0.5f * sin(x * 0.45f + col[x] * 6f)
                    a *= 1f - grain * 0.6f * (1f - stripe)
                }
                else -> {}
            }
            px[y * n + x] = ((a.coerceIn(0f, 1f) * 255f).toInt() shl 24) or 0x00FFFFFF
        }
        return Bitmap.createBitmap(px, n, n, Bitmap.Config.ARGB_8888)
    }
}
