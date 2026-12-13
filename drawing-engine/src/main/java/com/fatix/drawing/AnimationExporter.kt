package com.fatix.drawing

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import com.fatix.export.GifEncoder
import com.fatix.export.Mp4Encoder
import com.fatix.layer.Compositor
import java.io.File
import java.io.FileOutputStream
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

object AnimationExporter {
    enum class Format { GIF, MP4 }

    /** Runs on a worker thread while the UI is blocked. Returns an error message, or null on success. */
    fun export(surface: CanvasSurface, format: Format, maxSide: Int, out: File, onProgress: (Int, Int) -> Unit): String? {
        val a = surface.anim
        val frames = a.frames.toList()
        if (frames.isEmpty()) return "Nothing to export"
        val scale = min(1f, maxSide.toFloat() / max(surface.width, surface.height))
        val tw = ((surface.width * scale).roundToInt() and 1.inv()).coerceAtLeast(16)
        val th = ((surface.height * scale).roundToInt() and 1.inv()).coerceAtLeast(16)
        var target: Bitmap? = null
        return try {
            val comp = Compositor(surface.width, surface.height)
            val bmp = Bitmap.createBitmap(tw, th, Bitmap.Config.ARGB_8888)
            target = bmp
            val canvas = Canvas(bmp)
            val paint = Paint(Paint.FILTER_BITMAP_FLAG)
            val src = Rect(0, 0, surface.width, surface.height)
            val dst = Rect(0, 0, tw, th)
            val px = IntArray(tw * th)
            fun render(i: Int) {
                a.loadForExport(i)
                comp.renderAll(surface.stack)
                canvas.drawColor(Color.WHITE)
                canvas.drawBitmap(comp.output, src, dst, paint)
                bmp.getPixels(px, 0, tw, 0, 0, tw, th)
            }
            when (format) {
                Format.GIF -> FileOutputStream(out).use { os ->
                    val enc = GifEncoder(os, tw, th, a.loop)
                    frames.forEachIndexed { i, f ->
                        render(i)
                        enc.addFrame(px, (100f * f.hold / a.fps).roundToInt())
                        onProgress(i + 1, frames.size)
                    }
                    enc.finish()
                }
                Format.MP4 -> {
                    val enc = Mp4Encoder(out, tw, th, a.fps)
                    try {
                        enc.start()
                        frames.forEachIndexed { i, f ->
                            render(i)
                            enc.addFrame(px, f.hold)
                            onProgress(i + 1, frames.size)
                        }
                        enc.finish()
                    } catch (t: Throwable) {
                        enc.release()
                        throw t
                    }
                }
            }
            null
        } catch (t: Throwable) {
            out.delete()
            t.message ?: t.javaClass.simpleName
        } finally {
            target?.recycle()
        }
    }
}
