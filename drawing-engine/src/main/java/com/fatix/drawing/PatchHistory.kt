package com.fatix.drawing

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Rect

internal fun cropBitmap(src: Bitmap, r: Rect): Bitmap {
    val b = Bitmap.createBitmap(r.width(), r.height(), Bitmap.Config.ARGB_8888)
    Canvas(b).drawBitmap(src, r, Rect(0, 0, r.width(), r.height()), null)
    return b
}

/** Undo/redo stored as pixel patches of the changed region only (memory efficient). */
class PatchHistory(private val maxBytes: Long, private val maxEntries: Int = 100) {
    class Entry(val rect: Rect, var patch: Bitmap)

    private val undoStack = ArrayDeque<Entry>()
    private val redoStack = ArrayDeque<Entry>()
    private var bytes = 0L
    private val srcPaint = Paint().apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC) }

    val canUndo get() = undoStack.isNotEmpty()
    val canRedo get() = redoStack.isNotEmpty()

    fun push(e: Entry) {
        redoStack.forEach { bytes -= it.patch.byteCount }
        redoStack.clear()
        undoStack.addLast(e)
        bytes += e.patch.byteCount
        trimTo(maxBytes)
    }

    fun trimTo(limit: Long) {
        while (undoStack.size > 1 && (bytes > limit || undoStack.size > maxEntries)) {
            val old = undoStack.removeFirst()
            bytes -= old.patch.byteCount
        }
    }

    fun undo(layer: Bitmap): Boolean {
        val e = undoStack.removeLastOrNull() ?: return false
        swap(layer, e); redoStack.addLast(e); return true
    }

    fun redo(layer: Bitmap): Boolean {
        val e = redoStack.removeLastOrNull() ?: return false
        swap(layer, e); undoStack.addLast(e); return true
    }

    private fun swap(layer: Bitmap, e: Entry) {
        val current = cropBitmap(layer, e.rect)
        Canvas(layer).drawBitmap(e.patch, e.rect.left.toFloat(), e.rect.top.toFloat(), srcPaint)
        e.patch = current
    }
}
