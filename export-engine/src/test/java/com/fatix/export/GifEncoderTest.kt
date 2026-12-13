package com.fatix.export

import java.io.ByteArrayOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GifEncoderTest {
    /** Reference GIF LZW decoder used to verify the encoder. */
    private fun lzwDecode(data: ByteArray, minSize: Int, expected: Int): IntArray {
        val clear = 1 shl minSize
        val eoi = clear + 1
        val prefix = IntArray(4096)
        val suffix = IntArray(4096)
        val out = ArrayList<Int>()
        var codeSize = minSize + 1
        var next = eoi + 1
        var cur = 0; var bits = 0; var pos = 0
        var prev = -1
        fun expand(code: Int): List<Int> {
            val l = ArrayList<Int>()
            var c = code
            while (c >= clear + 2) { l.add(suffix[c]); c = prefix[c] }
            l.add(c)
            l.reverse()
            return l
        }
        while (true) {
            while (bits < codeSize && pos < data.size) { cur = cur or ((data[pos++].toInt() and 0xFF) shl bits); bits += 8 }
            if (bits < codeSize) break
            val code = cur and ((1 shl codeSize) - 1)
            cur = cur ushr codeSize; bits -= codeSize
            if (code == clear) { codeSize = minSize + 1; next = eoi + 1; prev = -1; continue }
            if (code == eoi) break
            if (prev == -1) { out.addAll(expand(code)); prev = code; continue }
            val entry: List<Int>
            if (code < next) entry = expand(code)
            else entry = expand(prev) + expand(prev)[0]
            out.addAll(entry)
            if (next < 4096) {
                prefix[next] = prev; suffix[next] = entry[0]; next++
                if (next == (1 shl codeSize) && codeSize < 12) codeSize++
            }
            prev = code
        }
        assertEquals(expected, out.size)
        return out.toIntArray()
    }

    private fun readFrameIndices(gif: ByteArray, w: Int, h: Int): IntArray {
        var p = 13 // header + LSD, no global table
        while (gif[p].toInt() != 0x2C) {
            if (gif[p].toInt() == 0x21) {
                p += 2
                while (gif[p].toInt() != 0) p += (gif[p].toInt() and 0xFF) + 1
                p++
            } else error("unexpected block")
        }
        p += 10
        p += 768
        val minSize = gif[p++].toInt()
        val data = ByteArrayOutputStream()
        while (gif[p].toInt() != 0) {
            val len = gif[p].toInt() and 0xFF
            data.write(gif, p + 1, len)
            p += len + 1
        }
        return lzwDecode(data.toByteArray(), minSize, w * h)
    }

    @Test fun roundTripsManyColoursAndLongRuns() {
        val w = 96; val h = 80
        val px = IntArray(w * h)
        val rnd = java.util.Random(5)
        for (y in 0 until h) for (x in 0 until w) {
            px[y * w + x] = if (y < 20) 0xFFFFFFFF.toInt()
            else if (y < 40) (0xFF000000.toInt() or (x * 2 shl 16) or (y * 3 shl 8) or (rnd.nextInt(256)))
            else 0xFF000000.toInt() or ((x / 8) * 30 shl 16)
        }
        val bos = ByteArrayOutputStream()
        val enc = GifEncoder(bos, w, h, true)
        enc.addFrame(px, 8)
        enc.finish()
        val gif = bos.toByteArray()
        assertEquals("GIF89a", String(gif, 0, 6, Charsets.US_ASCII))
        assertEquals(0x3B, gif.last().toInt())
        val idx = readFrameIndices(gif, w, h)
        assertEquals(w * h, idx.size)
        assertTrue(idx.all { it in 0..255 })
    }

    @Test fun flatImageDecodesToSingleIndex() {
        val w = 40; val h = 40
        val px = IntArray(w * h) { 0xFF336699.toInt() }
        val bos = ByteArrayOutputStream()
        val enc = GifEncoder(bos, w, h, false)
        enc.addFrame(px, 5)
        enc.finish()
        val idx = readFrameIndices(bos.toByteArray(), w, h)
        assertTrue(idx.all { it == idx[0] })
    }
}
