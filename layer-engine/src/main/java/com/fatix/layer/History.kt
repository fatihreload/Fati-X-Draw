package com.fatix.layer

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Rect

private val srcPaint = Paint().apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC) }

interface HistoryAction {
    val bytes: Long
    fun undo()
    fun redo()
}

/** Swaps a pixel patch (layer pixels or mask) with the current content of its region. */
class PixelPatchAction(
    private val layer: Layer,
    private val isMask: Boolean,
    private val rect: Rect,
    private var patch: Bitmap
) : HistoryAction {
    override val bytes: Long = patch.byteCount.toLong()

    private fun swap() {
        val bmp = (if (isMask) layer.mask else layer.bitmap) ?: return
        val cur = cropBitmap(bmp, rect)
        Canvas(bmp).drawBitmap(patch, rect.left.toFloat(), rect.top.toFloat(), srcPaint)
        patch = cur
    }

    override fun undo() = swap()
    override fun redo() = swap()
}

class PropsAction(private val layer: Layer, private val before: LayerProps, private val after: LayerProps) : HistoryAction {
    override val bytes: Long = 64L
    override fun undo() = layer.applyProps(before)
    override fun redo() = layer.applyProps(after)
}

class MaskAction(private val layer: Layer, private val before: Bitmap?, private val after: Bitmap?) : HistoryAction {
    override val bytes: Long = (before?.byteCount ?: 0).toLong()
    override fun undo() { layer.mask = before }
    override fun redo() { layer.mask = after }
}

class StructureAction(
    private val stack: LayerStack,
    private val before: List<LayerStack.Node>,
    private val after: List<LayerStack.Node>
) : HistoryAction {
    private fun flat(n: List<LayerStack.Node>): List<Layer> = n.flatMap { listOf(it.layer) + flat(it.children) }

    override val bytes: Long = run {
        val keep = flat(after).toSet()
        flat(before).filter { it !in keep }.sumOf { it.bytes() }
    }

    override fun undo() = stack.restore(before)
    override fun redo() = stack.restore(after)
}

class CompositeAction(private val parts: List<HistoryAction>) : HistoryAction {
    override val bytes: Long = parts.sumOf { it.bytes }
    override fun undo() { parts.asReversed().forEach { it.undo() } }
    override fun redo() { parts.forEach { it.redo() } }
}

class PatchHistory(private val maxBytes: Long, private val maxEntries: Int = 400) {
    private val undoStack = ArrayDeque<HistoryAction>()
    private val redoStack = ArrayDeque<HistoryAction>()
    private var bytes = 0L

    val canUndo get() = undoStack.isNotEmpty()
    val canRedo get() = redoStack.isNotEmpty()

    /** Returns false when the action was too large to keep; the whole history is then dropped to stay consistent. */
    fun push(a: HistoryAction): Boolean {
        redoStack.forEach { bytes -= it.bytes }
        redoStack.clear()
        if (a.bytes > maxBytes) { clear(); return false }
        undoStack.addLast(a)
        bytes += a.bytes
        trimTo(maxBytes)
        return true
    }

    fun clear() { undoStack.clear(); redoStack.clear(); bytes = 0L }

    fun trimTo(limit: Long) {
        while (undoStack.size > 1 && (bytes > limit || undoStack.size > maxEntries)) {
            bytes -= undoStack.removeFirst().bytes
        }
    }

    fun undo(): Boolean {
        val a = undoStack.removeLastOrNull() ?: return false
        a.undo(); redoStack.addLast(a); return true
    }

    fun redo(): Boolean {
        val a = redoStack.removeLastOrNull() ?: return false
        a.redo(); undoStack.addLast(a); return true
    }
}
