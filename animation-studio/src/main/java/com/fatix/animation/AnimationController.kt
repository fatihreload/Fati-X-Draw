package com.fatix.animation

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Rect
import com.fatix.layer.HistoryAction
import com.fatix.layer.Layer
import com.fatix.layer.OnionItem
import com.fatix.layer.PatchHistory
import java.util.Collections
import kotlin.math.max
import kotlin.math.min

data class OnionSettings(val enabled: Boolean = true, val before: Int = 1, val after: Int = 1)

data class FrameInfo(val index: Int, val hold: Int, val thumb: Bitmap?, val thumbVersion: Int, val current: Boolean)

data class AnimState(
    val enabled: Boolean,
    val frames: List<FrameInfo>,
    val current: Int,
    val fps: Int,
    val loop: Boolean,
    val playing: Boolean,
    val playingIndex: Int,
    val onion: OnionSettings
)

/**
 * Frame-by-frame animation on top of the layer stack. One layer ("the animated layer") shows the current frame;
 * layers below it are the background, layers above it the foreground.
 * Timeline edits and frame switches are recorded in the shared undo history.
 */
class AnimationController(private val history: PatchHistory, maxRaw: Int) {
    companion object {
        const val MAX_FRAMES = 120
        const val THUMB = 96
    }

    val store = FrameStore(maxRaw)
    val frames = ArrayList<Frame>()
    var current = 0
        private set
    var layer: Layer? = null
        private set
    var fps = 12
    var loop = true
    var onion = OnionSettings()
    var playing = false
        private set
    var playingIndex = -1
        private set
    var exporting = false
        private set
    val enabled: Boolean get() = layer != null

    private var baseline: Bitmap? = null
    private val srcPaint = Paint().apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC) }
    private val thumbPaint = Paint(Paint.FILTER_BITMAP_FLAG)

    // ---------------- lifecycle ----------------
    fun enable(l: Layer): String? {
        if (enabled) return "Animation already started"
        if (l.isGroup || l.bitmap == null) return "Select a paint layer to animate"
        history.clear()
        layer = l
        l.isAnimated = true
        frames.clear()
        frames.add(Frame())
        current = 0
        baseline = null
        refreshCurrentThumb()
        afterNavigation()
        return null
    }

    fun disable() {
        layer?.isAnimated = false
        layer = null
        frames.clear()
        store.clear()
        baseline = null
        playing = false
        playingIndex = -1
        history.clear()
    }

    // ---------------- pixel transfer ----------------
    private fun layerBmp(): Bitmap = layer!!.bitmap!!

    private fun isBlank(b: Bitmap): Boolean {
        val row = IntArray(b.width)
        for (y in 0 until b.height) {
            b.getPixels(row, 0, b.width, 0, y, b.width, 1)
            for (v in row) if ((v ushr 24) != 0) return false
        }
        return true
    }

    private fun thumbOf(src: Bitmap): Bitmap {
        var cur = src
        while (cur.width > THUMB * 2) {
            cur = Bitmap.createScaledBitmap(cur, cur.width / 2, cur.height / 2, true)
        }
        val th = (THUMB * src.height / src.width).coerceAtLeast(1)
        val out = Bitmap.createBitmap(THUMB, th, Bitmap.Config.ARGB_8888)
        val c = Canvas(out)
        c.drawColor(Color.WHITE)
        c.drawBitmap(cur, Rect(0, 0, cur.width, cur.height), Rect(0, 0, THUMB, th), thumbPaint)
        return out
    }

    fun refreshCurrentThumb() {
        if (!enabled || frames.isEmpty()) return
        val f = frames[current]
        f.thumb = thumbOf(layerBmp())
        f.thumbVersion++
    }

    /** Stores the layer's pixels into the current frame if they changed since the frame was loaded. */
    private fun saveCurrent() {
        if (!enabled || frames.isEmpty()) return
        val bmp = layerBmp()
        val base = baseline
        if (base != null) { if (bmp.sameAs(base)) return } else if (isBlank(bmp)) return
        val copy = bmp.copy(Bitmap.Config.ARGB_8888, false) ?: return
        val f = frames[current]
        store.setContent(f, copy)
        f.thumb = thumbOf(copy)
        f.thumbVersion++
        baseline = copy
    }

    private fun loadIntoLayer(i: Int) {
        val bmp = layerBmp()
        bmp.eraseColor(Color.TRANSPARENT)
        val src = store.bitmapOf(frames[i])
        baseline = src
        if (src != null) Canvas(bmp).drawBitmap(src, 0f, 0f, srcPaint)
    }

    private fun afterNavigation() {
        if (frames.isEmpty()) return
        val lo = max(0, current - 2)
        val hi = min(frames.lastIndex, current + 2)
        val near = frames.subList(lo, hi + 1).toList()
        store.pin(near)
        store.prefetch(near)
    }

    // ---------------- navigation & timeline edits ----------------
    fun switchTo(i: Int, record: Boolean = true): Boolean {
        if (!enabled || i == current || i !in frames.indices) return false
        val from = current
        saveCurrent()
        current = i
        loadIntoLayer(i)
        afterNavigation()
        if (record) history.push(SwitchAction(this, from, i))
        return true
    }

    internal fun restoreList(list: List<Frame>, idx: Int) {
        frames.clear()
        frames.addAll(list)
        current = idx.coerceIn(0, frames.lastIndex)
        loadIntoLayer(current)
        afterNavigation()
    }

    fun addFrame(duplicate: Boolean): String? {
        if (!enabled) return "Start an animation first"
        if (frames.size >= MAX_FRAMES) return "Frame limit reached ($MAX_FRAMES)"
        val before = ArrayList(frames)
        val bi = current
        saveCurrent()
        val nf = Frame()
        if (duplicate) {
            val src = frames[current]
            nf.hold = src.hold
            store.bitmapOf(src)?.let { store.setContent(nf, it) }
            nf.thumb = src.thumb
            nf.thumbVersion++
        }
        frames.add(current + 1, nf)
        current += 1
        loadIntoLayer(current)
        afterNavigation()
        history.push(ListAction(this, before, bi, ArrayList(frames), current))
        return null
    }

    fun deleteFrame(): String? {
        if (!enabled) return "Start an animation first"
        if (frames.size <= 1) return "An animation needs at least one frame"
        val before = ArrayList(frames)
        val bi = current
        saveCurrent()
        frames.removeAt(current)
        current = min(current, frames.lastIndex)
        loadIntoLayer(current)
        afterNavigation()
        history.push(ListAction(this, before, bi, ArrayList(frames), current))
        return null
    }

    fun moveFrame(delta: Int): String? {
        if (!enabled) return "Start an animation first"
        val j = current + delta
        if (j !in frames.indices) return null
        val before = ArrayList(frames)
        val bi = current
        saveCurrent()
        Collections.swap(frames, current, j)
        current = j
        afterNavigation()
        history.push(ListAction(this, before, bi, ArrayList(frames), current))
        return null
    }

    fun changeHold(delta: Int): String? {
        if (!enabled) return "Start an animation first"
        val f = frames[current]
        val nv = (f.hold + delta).coerceIn(1, 8)
        if (nv == f.hold) return null
        history.push(HoldAction(f, f.hold, nv))
        f.hold = nv
        return null
    }

    // ---------------- onion skin ----------------
    fun onionItems(): List<OnionItem> {
        if (!enabled || playing || exporting || !onion.enabled) return emptyList()
        val out = ArrayList<OnionItem>()
        for (k in onion.after downTo 1) {
            val f = frames.getOrNull(current + k) ?: continue
            store.bitmapOf(f)?.let { out.add(OnionItem(it, 0xFF22C55E.toInt(), 0.35f / k)) }
        }
        for (k in onion.before downTo 1) {
            val f = frames.getOrNull(current - k) ?: continue
            store.bitmapOf(f)?.let { out.add(OnionItem(it, 0xFFEF4444.toInt(), 0.35f / k)) }
        }
        return out
    }

    // ---------------- playback ----------------
    fun totalTicks(): Int = frames.sumOf { it.hold }

    fun frameAtTick(t: Int): Int {
        var acc = 0
        for ((i, f) in frames.withIndex()) {
            acc += f.hold
            if (t < acc) return i
        }
        return frames.lastIndex
    }

    fun startPlayback(): Boolean {
        if (!enabled || playing || frames.isEmpty()) return false
        saveCurrent()
        playing = true
        playingIndex = current
        return true
    }

    fun showFrame(i: Int) {
        if (!playing || i !in frames.indices) return
        playingIndex = i
        loadIntoLayer(i)
    }

    fun prefetchAhead(from: Int, n: Int) {
        if (frames.isEmpty()) return
        store.prefetch((1..n).map { frames[(from + it) % frames.size] })
    }

    fun stopPlayback() {
        if (!playing) return
        playing = false
        playingIndex = -1
        loadIntoLayer(current)
        afterNavigation()
    }

    // ---------------- export ----------------
    fun beginExport(): Boolean {
        if (!enabled || playing || exporting) return false
        saveCurrent()
        exporting = true
        return true
    }

    /** Called from the export thread: puts frame [i] into the animated layer without touching the cache. */
    fun loadForExport(i: Int) {
        val bmp = layerBmp()
        bmp.eraseColor(Color.TRANSPARENT)
        frames[i].peek()?.let { Canvas(bmp).drawBitmap(it, 0f, 0f, srcPaint) }
    }

    fun endExport() {
        if (!exporting) return
        exporting = false
        if (enabled) loadIntoLayer(current)
    }

    // ---------------- UI state ----------------
    fun state() = AnimState(
        enabled,
        frames.mapIndexed { i, f -> FrameInfo(i, f.hold, f.thumb, f.thumbVersion, i == current) },
        current, fps, loop, playing, playingIndex, onion
    )
}

internal class SwitchAction(private val c: AnimationController, private val from: Int, private val to: Int) : HistoryAction {
    override val bytes: Long = 32L
    override fun undo() { c.switchTo(from, false) }
    override fun redo() { c.switchTo(to, false) }
}

internal class ListAction(
    private val c: AnimationController,
    private val before: List<Frame>, private val bi: Int,
    private val after: List<Frame>, private val ai: Int
) : HistoryAction {
    override val bytes: Long = run {
        val keep = after.toSet()
        max(64L, before.filter { it !in keep }.sumOf { it.approxBytes() })
    }
    override fun undo() = c.restoreList(before, bi)
    override fun redo() = c.restoreList(after, ai)
}

internal class HoldAction(private val f: Frame, private val before: Int, private val after: Int) : HistoryAction {
    override val bytes: Long = 16L
    override fun undo() { f.hold = before }
    override fun redo() { f.hold = after }
}
