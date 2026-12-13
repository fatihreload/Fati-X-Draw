package com.fatix.animation

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Handler
import android.os.Looper
import java.io.ByteArrayOutputStream
import java.util.concurrent.Executors

fun decodePng(p: ByteArray): Bitmap? = BitmapFactory.decodeByteArray(p, 0, p.size)

fun encodePng(b: Bitmap): ByteArray? = try {
    val os = ByteArrayOutputStream()
    if (b.compress(Bitmap.CompressFormat.PNG, 100, os)) os.toByteArray() else null
} catch (t: Throwable) { null }

/**
 * One animation frame. Pixels live either as a raw bitmap (recent frames) or as PNG bytes (older frames).
 * A frame with neither is blank. Raw bitmaps are never mutated in place.
 */
class Frame {
    @Volatile var raw: Bitmap? = null
    @Volatile var png: ByteArray? = null
    @Volatile var version = 0
    @Volatile var loading = false
    var dirty = false
    var encoding = false
    var hold = 1
    var thumb: Bitmap? = null
    var thumbVersion = 0

    fun approxBytes(): Long = (png?.size ?: raw?.byteCount ?: 0).toLong()

    /** Reads pixels without caching; safe from any thread. */
    fun peek(): Bitmap? {
        raw?.let { return it }
        val p = png ?: return null
        return decodePng(p)
    }
}

/** Keeps at most [maxRaw] raw frame bitmaps in memory, compressing the rest to PNG in the background. */
class FrameStore(var maxRaw: Int) {
    private val main = Handler(Looper.getMainLooper())
    private val pool = Executors.newFixedThreadPool(2) { r -> Thread(r, "frame-codec").apply { isDaemon = true } }
    private val lru = ArrayList<Frame>()
    private var pinned: Set<Frame> = emptySet()

    fun pin(frames: Collection<Frame>) { pinned = frames.toSet(); trim() }

    fun clear() { lru.clear(); pinned = emptySet() }

    fun bitmapOf(f: Frame): Bitmap? {
        f.raw?.let { touch(f); return it }
        val p = f.png ?: return null
        val b = decodePng(p) ?: return null
        f.raw = b
        f.dirty = false
        touch(f)
        trim()
        return b
    }

    fun setContent(f: Frame, bmp: Bitmap) {
        f.raw = bmp
        f.version++
        f.dirty = true
        touch(f)
        trim()
    }

    fun prefetch(list: Collection<Frame>) {
        for (f in list) {
            if (f.raw != null || f.loading) continue
            val p = f.png ?: continue
            f.loading = true
            pool.execute {
                val b = decodePng(p)
                main.post {
                    f.loading = false
                    if (b != null && f.raw == null && f.png === p) {
                        f.raw = b
                        f.dirty = false
                        touch(f)
                        trim()
                    }
                }
            }
        }
    }

    private fun touch(f: Frame) { lru.remove(f); lru.add(f) }

    private fun trim() {
        var i = 0
        while (lru.size > maxRaw && i < lru.size) {
            val f = lru[i]
            if (f in pinned) { i++; continue }
            lru.removeAt(i)
            evict(f)
        }
    }

    private fun evict(f: Frame) {
        if (!f.dirty) { f.raw = null; return }
        if (f.encoding) return
        val bmp = f.raw ?: return
        val v = f.version
        f.encoding = true
        pool.execute {
            val bytes = encodePng(bmp)
            main.post {
                f.encoding = false
                if (bytes != null && f.version == v) {
                    f.png = bytes
                    f.dirty = false
                    if (f.raw === bmp && f !in lru) f.raw = null
                }
            }
        }
    }
}
