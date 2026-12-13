package com.fatix.export

import android.media.Image
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import java.io.File

/** H.264/MP4 writer. Frames are fed as ARGB pixels with explicit timestamps (width and height must be even). */
class Mp4Encoder(
    private val file: File,
    private val width: Int,
    private val height: Int,
    private val fps: Int,
    private val bitrate: Int = 6_000_000
) {
    private var codec: MediaCodec? = null
    private var muxer: MediaMuxer? = null
    private var track = -1
    private var muxerStarted = false
    private var tick = 0L
    private val info = MediaCodec.BufferInfo()

    fun start() {
        val format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, width, height)
        format.setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible)
        format.setInteger(MediaFormat.KEY_BIT_RATE, bitrate)
        format.setInteger(MediaFormat.KEY_FRAME_RATE, fps)
        format.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
        val c = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
        c.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        c.start()
        codec = c
        muxer = MediaMuxer(file.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
    }

    /** Adds the frame [count] times (one per animation tick). */
    fun addFrame(argb: IntArray, count: Int) {
        for (i in 0 until count.coerceAtLeast(1)) queue(argb, false)
    }

    fun finish() {
        try {
            queue(IntArray(0), true)
            drain(true)
        } finally {
            release()
        }
    }

    fun release() {
        try { codec?.stop() } catch (_: Throwable) {}
        try { codec?.release() } catch (_: Throwable) {}
        try { if (muxerStarted) muxer?.stop() } catch (_: Throwable) {}
        try { muxer?.release() } catch (_: Throwable) {}
        codec = null
        muxer = null
    }

    private fun queue(argb: IntArray, eos: Boolean) {
        val c = codec ?: throw IllegalStateException("Encoder not started")
        var idx = -1
        while (idx < 0) {
            idx = c.dequeueInputBuffer(10_000)
            if (idx < 0) drain(false)
        }
        val pts = tick * 1_000_000L / fps
        if (eos) {
            c.queueInputBuffer(idx, 0, 0, pts, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
        } else {
            val img = c.getInputImage(idx) ?: throw IllegalStateException("Encoder returned no input image")
            fill(img, argb)
            c.queueInputBuffer(idx, 0, width * height * 3 / 2, pts, 0)
            tick++
        }
        drain(false)
    }

    private fun drain(end: Boolean) {
        val c = codec ?: return
        val m = muxer ?: return
        while (true) {
            val out = c.dequeueOutputBuffer(info, if (end) 10_000L else 0L)
            if (out == MediaCodec.INFO_TRY_AGAIN_LATER) {
                if (!end) return
            } else if (out == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                track = m.addTrack(c.outputFormat)
                m.start()
                muxerStarted = true
            } else if (out >= 0) {
                val buf = c.getOutputBuffer(out) ?: throw IllegalStateException("No output buffer")
                if ((info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0) info.size = 0
                if (info.size > 0 && muxerStarted) {
                    buf.position(info.offset)
                    buf.limit(info.offset + info.size)
                    m.writeSampleData(track, buf, info)
                }
                c.releaseOutputBuffer(out, false)
                if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) return
            }
        }
    }

    private fun fill(img: Image, argb: IntArray) {
        val planes = img.planes
        val yb = planes[0].buffer; val yRs = planes[0].rowStride; val yPs = planes[0].pixelStride
        val ub = planes[1].buffer; val uRs = planes[1].rowStride; val uPs = planes[1].pixelStride
        val vb = planes[2].buffer; val vRs = planes[2].rowStride; val vPs = planes[2].pixelStride
        for (y in 0 until height) {
            val row = y * width
            for (x in 0 until width) {
                val p = argb[row + x]
                val r = (p shr 16) and 0xFF
                val g = (p shr 8) and 0xFF
                val b = p and 0xFF
                val yy = (((66 * r + 129 * g + 25 * b + 128) shr 8) + 16).coerceIn(0, 255)
                yb.put(y * yRs + x * yPs, yy.toByte())
                if ((y and 1) == 0 && (x and 1) == 0) {
                    val u = (((-38 * r - 74 * g + 112 * b + 128) shr 8) + 128).coerceIn(0, 255)
                    val v = (((112 * r - 94 * g - 18 * b + 128) shr 8) + 128).coerceIn(0, 255)
                    ub.put((y / 2) * uRs + (x / 2) * uPs, u.toByte())
                    vb.put((y / 2) * vRs + (x / 2) * vPs, v.toByte())
                }
            }
        }
    }
}
