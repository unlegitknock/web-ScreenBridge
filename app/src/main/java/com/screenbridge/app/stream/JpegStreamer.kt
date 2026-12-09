package com.screenbridge.app.stream

import android.graphics.ImageFormat
import android.graphics.Rect
import android.graphics.YuvImage
import android.os.SystemClock
import org.webrtc.VideoFrame
import java.io.ByteArrayOutputStream
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/**
 * Compatibility stream: JPEG frames over the WebSocket for browsers where WebRTC cannot
 * connect. Uses more CPU than the hardware H.264 path, so it is only active while a viewer
 * has asked for it. Flow control: a viewer gets the next frame only after it has drawn the
 * previous one ("ack"), so frames never pile up and latency stays low.
 */
class JpegStreamer(
    private val sessions: () -> Collection<ClientSession>,
    private val maxFps: () -> Int,
) {
    private val encoder = Executors.newSingleThreadExecutor { r -> Thread(r, "jpeg-encoder").apply { isDaemon = true } }
    private val busy = AtomicBoolean(false)
    private var lastNs = 0L
    val bytesSent = AtomicLong(0)

    /** Called on the capture thread for every delivered frame. */
    fun offer(frame: VideoFrame) {
        val now = System.nanoTime()
        val minIntervalNs = 1_000_000_000L / maxFps().coerceIn(5, 30)
        if (now - lastNs < minIntervalNs || busy.get()) return
        val nowMs = SystemClock.uptimeMillis()
        val targets = sessions().filter { s ->
            if (s.mode != ClientSession.Mode.JPEG || !s.conn.isOpen) return@filter false
            // Recover from a lost ack after 2 s.
            if (s.awaitingAckSince != 0L && nowMs - s.awaitingAckSince > 2000) s.awaitingAckSince = 0L
            s.awaitingAckSince == 0L
        }
        if (targets.isEmpty()) return
        lastNs = now

        val src = frame.buffer
        val longSide = maxOf(src.width, src.height)
        val scale = if (longSide > MAX_LONG_SIDE) MAX_LONG_SIDE.toDouble() / longSide else 1.0
        val tw = ((src.width * scale).toInt() / 2) * 2
        val th = ((src.height * scale).toInt() / 2) * 2
        if (tw < 2 || th < 2) return
        val scaled = src.cropAndScale(0, 0, src.width, src.height, tw, th)
        val i420: VideoFrame.I420Buffer? = try { scaled.toI420() } finally { scaled.release() }
        if (i420 == null) return

        busy.set(true)
        targets.forEach { it.awaitingAckSince = nowMs }
        try {
            encoder.execute {
                try {
                    val jpeg = encode(i420)
                    for (s in targets) {
                        if (s.mode == ClientSession.Mode.JPEG && s.conn.isOpen) {
                            s.conn.sendBinary(jpeg)
                            bytesSent.addAndGet(jpeg.size.toLong())
                        } else {
                            s.awaitingAckSince = 0L
                        }
                    }
                } catch (_: Exception) {
                    targets.forEach { it.awaitingAckSince = 0L }
                } finally {
                    i420.release()
                    busy.set(false)
                }
            }
        } catch (_: Exception) {
            i420.release()
            busy.set(false)
        }
    }

    private fun encode(b: VideoFrame.I420Buffer): ByteArray {
        val w = b.width
        val h = b.height
        val cw = (w + 1) / 2
        val ch = (h + 1) / 2
        val nv21 = ByteArray(w * h + 2 * cw * ch)
        val y = b.dataY
        val sy = b.strideY
        for (row in 0 until h) {
            y.position(row * sy)
            y.get(nv21, row * w, w)
        }
        val u = b.dataU
        val v = b.dataV
        val rowU = ByteArray(cw)
        val rowV = ByteArray(cw)
        var o = w * h
        for (row in 0 until ch) {
            u.position(row * b.strideU); u.get(rowU, 0, cw)
            v.position(row * b.strideV); v.get(rowV, 0, cw)
            for (c in 0 until cw) {
                nv21[o++] = rowV[c]
                nv21[o++] = rowU[c]
            }
        }
        val out = ByteArrayOutputStream(w * h / 4)
        YuvImage(nv21, ImageFormat.NV21, w, h, null).compressToJpeg(Rect(0, 0, w, h), QUALITY, out)
        return out.toByteArray()
    }

    fun shutdown() {
        encoder.shutdownNow()
    }

    companion object {
        private const val MAX_LONG_SIDE = 1280
        private const val QUALITY = 70
    }
}
