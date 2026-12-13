package com.fatix.export

import java.io.ByteArrayOutputStream
import java.io.OutputStream
import kotlin.math.max

/** Minimal GIF89a writer: per-frame 256-colour palette (median cut) + LZW. Frames are opaque ARGB pixels. */
class GifEncoder(private val out: OutputStream, private val w: Int, private val h: Int, private val loop: Boolean) {
    private var started = false

    private fun writeShort(v: Int) { out.write(v and 0xFF); out.write((v shr 8) and 0xFF) }

    private fun writeHeader() {
        out.write("GIF89a".toByteArray(Charsets.US_ASCII))
        writeShort(w); writeShort(h)
        out.write(0x70); out.write(0); out.write(0)
        if (loop) {
            out.write(0x21); out.write(0xFF); out.write(0x0B)
            out.write("NETSCAPE2.0".toByteArray(Charsets.US_ASCII))
            out.write(0x03); out.write(0x01); writeShort(0); out.write(0)
        }
        started = true
    }

    fun addFrame(argb: IntArray, delayCs: Int) {
        require(argb.size >= w * h) { "Frame buffer too small" }
        if (!started) writeHeader()
        val q = quantize(argb)
        out.write(0x21); out.write(0xF9); out.write(4); out.write(0x04)
        writeShort(max(2, delayCs)); out.write(0); out.write(0)
        out.write(0x2C); writeShort(0); writeShort(0); writeShort(w); writeShort(h); out.write(0x87)
        out.write(q.palette)
        out.write(8)
        writeLzw(q.indices)
        out.write(0)
    }

    fun finish() {
        if (!started) writeHeader()
        out.write(0x3B)
        out.flush()
    }

    private class Quantized(val palette: ByteArray, val indices: ByteArray)
    private class Box(val bins: IntArray, val pop: Long)

    private fun binOf(p: Int): Int =
        (((p shr 19) and 31) shl 10) or (((p shr 11) and 31) shl 5) or ((p shr 3) and 31)

    private fun channel(bin: Int, ch: Int): Int = when (ch) {
        0 -> (bin shr 10) and 31
        1 -> (bin shr 5) and 31
        else -> bin and 31
    }

    private fun quantize(argb: IntArray): Quantized {
        val n = w * h
        val hist = IntArray(32768)
        for (i in 0 until n) hist[binOf(argb[i])]++
        val used = ArrayList<Int>()
        for (b in 0 until 32768) if (hist[b] > 0) used.add(b)
        val boxes = ArrayList<Box>()
        boxes.add(Box(used.toIntArray(), n.toLong()))
        while (boxes.size < 256) {
            var best = -1
            var bestPop = -1L
            for ((i, b) in boxes.withIndex()) if (b.bins.size > 1 && b.pop > bestPop) { best = i; bestPop = b.pop }
            if (best < 0) break
            val box = boxes[best]
            val mn = intArrayOf(31, 31, 31)
            val mx = intArrayOf(0, 0, 0)
            for (bin in box.bins) for (c in 0..2) {
                val v = channel(bin, c)
                if (v < mn[c]) mn[c] = v
                if (v > mx[c]) mx[c] = v
            }
            var ch = 0
            for (c in 1..2) if (mx[c] - mn[c] > mx[ch] - mn[ch]) ch = c
            val sorted = box.bins.sortedBy { channel(it, ch) }
            var acc = 0L
            var cut = sorted.size / 2
            for (i in sorted.indices) {
                acc += hist[sorted[i]]
                if (acc * 2 >= box.pop) { cut = i + 1; break }
            }
            cut = cut.coerceIn(1, sorted.size - 1)
            val a = sorted.subList(0, cut).toIntArray()
            val b = sorted.subList(cut, sorted.size).toIntArray()
            var pa = 0L
            for (bin in a) pa += hist[bin]
            boxes[best] = Box(a, pa)
            boxes.add(Box(b, box.pop - pa))
        }
        val palette = ByteArray(768)
        val lut = IntArray(32768)
        for ((idx, box) in boxes.withIndex()) {
            var r = 0L; var g = 0L; var b = 0L; var tot = 0L
            for (bin in box.bins) {
                val c = hist[bin].toLong()
                r += channel(bin, 0) * c; g += channel(bin, 1) * c; b += channel(bin, 2) * c; tot += c
                lut[bin] = idx
            }
            if (tot == 0L) tot = 1L
            palette[idx * 3] = ((r * 255 / 31 / tot).toInt()).toByte()
            palette[idx * 3 + 1] = ((g * 255 / 31 / tot).toInt()).toByte()
            palette[idx * 3 + 2] = ((b * 255 / 31 / tot).toInt()).toByte()
        }
        val indices = ByteArray(n)
        for (i in 0 until n) indices[i] = lut[binOf(argb[i])].toByte()
        return Quantized(palette, indices)
    }

    private fun writeLzw(indices: ByteArray) {
        val minSize = 8
        val clear = 1 shl minSize
        val eoi = clear + 1
        val buf = ByteArrayOutputStream(indices.size / 2 + 64)
        var cur = 0
        var bits = 0
        var codeSize = minSize + 1
        fun emit(code: Int) {
            cur = cur or (code shl bits)
            bits += codeSize
            while (bits >= 8) { buf.write(cur and 0xFF); cur = cur ushr 8; bits -= 8 }
        }
        val hashSize = 9973
        val hKeys = IntArray(hashSize) { -1 }
        val hVals = IntArray(hashSize)
        var next = eoi + 1
        emit(clear)
        var prefix = indices[0].toInt() and 0xFF
        for (i in 1 until indices.size) {
            val c = indices[i].toInt() and 0xFF
            val key = (prefix shl 8) or c
            var slot = key % hashSize
            var found = -1
            while (true) {
                val k = hKeys[slot]
                if (k == -1) break
                if (k == key) { found = hVals[slot]; break }
                slot = (slot + 1) % hashSize
            }
            if (found >= 0) {
                prefix = found
            } else {
                emit(prefix)
                if (next < 4096) {
                    hKeys[slot] = key
                    hVals[slot] = next
                    if (next == (1 shl codeSize) && codeSize < 12) codeSize++
                    next++
                } else {
                    emit(clear)
                    java.util.Arrays.fill(hKeys, -1)
                    next = eoi + 1
                    codeSize = minSize + 1
                }
                prefix = c
            }
        }
        emit(prefix)
        if (next == (1 shl codeSize) && codeSize < 12) codeSize++
        emit(eoi)
        if (bits > 0) buf.write(cur and 0xFF)
        val data = buf.toByteArray()
        var pos = 0
        while (pos < data.size) {
            val len = minOf(255, data.size - pos)
            out.write(len)
            out.write(data, pos, len)
            pos += len
        }
    }
}
