package com.screenbridge.app.server

import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.IOException
import java.io.InputStream
import java.net.Socket
import java.net.SocketTimeoutException
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/**
 * Minimal RFC 6455 WebSocket server-side connection (no extensions).
 * Writes go through a single-thread executor so callers on capture/WebRTC
 * threads never block on a slow client.
 */
class WebSocketConnection(
    private val socket: Socket,
    input: InputStream,
    val id: Int,
    val remoteAddress: String,
) {
    interface Listener {
        fun onText(conn: WebSocketConnection, text: String)
        fun onBinary(conn: WebSocketConnection, data: ByteArray)
        fun onClosed(conn: WebSocketConnection)
    }

    /** The phone's own address on the interface this viewer connected through. */
    val localAddress: String = (socket.localAddress?.hostAddress ?: "").removePrefix("::ffff:")

    private val inStream = DataInputStream(BufferedInputStream(input, 16 * 1024))
    private val out = BufferedOutputStream(socket.getOutputStream(), 64 * 1024)
    private val writer: ExecutorService = Executors.newSingleThreadExecutor { r ->
        Thread(r, "ws-writer-$id").apply { isDaemon = true }
    }
    private val closed = AtomicBoolean(false)
    private val queued = AtomicInteger(0)

    val isOpen: Boolean get() = !closed.get()

    /** Number of frames waiting to be written (used for back-pressure). */
    val pendingFrames: Int get() = queued.get()

    fun sendText(text: String) = enqueue(OP_TEXT, text.toByteArray(Charsets.UTF_8))
    fun sendBinary(data: ByteArray) = enqueue(OP_BINARY, data)
    fun sendPing() = enqueue(OP_PING, ByteArray(0))

    private fun enqueue(opcode: Int, payload: ByteArray) {
        if (closed.get()) return
        queued.incrementAndGet()
        try {
            writer.execute {
                try {
                    writeFrame(opcode, payload)
                } catch (_: IOException) {
                    close()
                } finally {
                    queued.decrementAndGet()
                }
            }
        } catch (_: RejectedExecutionException) {
            queued.decrementAndGet()
        }
    }

    // Frames queued before close() are still written (e.g. a final "bye" message);
    // enqueue() refuses new frames once closed.
    private fun writeFrame(opcode: Int, payload: ByteArray) {
        val header = ByteArray(10)
        header[0] = (0x80 or opcode).toByte()
        val len = payload.size
        val headerLen: Int
        when {
            len < 126 -> { header[1] = len.toByte(); headerLen = 2 }
            len <= 0xFFFF -> {
                header[1] = 126; header[2] = (len shr 8).toByte(); header[3] = len.toByte(); headerLen = 4
            }
            else -> {
                header[1] = 127
                val l = len.toLong()
                for (i in 0 until 8) header[2 + i] = (l shr (8 * (7 - i))).toByte()
                headerLen = 10
            }
        }
        synchronized(out) {
            out.write(header, 0, headerLen)
            out.write(payload)
            out.flush()
        }
    }

    /** Blocks reading frames until the connection closes. */
    fun readLoop(listener: Listener) {
        val message = ByteArrayOutputStream()
        var messageOpcode = 0
        try {
            while (!closed.get()) {
                val b0 = try { inStream.readUnsignedByte() } catch (_: SocketTimeoutException) {
                    // No traffic (not even pong replies) for the read timeout: client is gone.
                    break
                }
                val b1 = inStream.readUnsignedByte()
                val fin = (b0 and 0x80) != 0
                val opcode = b0 and 0x0F
                val masked = (b1 and 0x80) != 0
                var len = (b1 and 0x7F).toLong()
                if (len == 126L) len = inStream.readUnsignedShort().toLong()
                else if (len == 127L) len = inStream.readLong()
                if (len < 0 || len > MAX_MESSAGE) throw IOException("Frame too large")
                val mask = ByteArray(4)
                if (masked) inStream.readFully(mask)
                val payload = ByteArray(len.toInt())
                inStream.readFully(payload)
                if (masked) for (i in payload.indices) payload[i] = (payload[i].toInt() xor mask[i and 3].toInt()).toByte()

                when (opcode) {
                    OP_CONT, OP_TEXT, OP_BINARY -> {
                        if (opcode != OP_CONT) { message.reset(); messageOpcode = opcode }
                        message.write(payload)
                        if (message.size() > MAX_MESSAGE) throw IOException("Message too large")
                        if (fin) {
                            val data = message.toByteArray()
                            message.reset()
                            if (messageOpcode == OP_TEXT) listener.onText(this, String(data, Charsets.UTF_8))
                            else listener.onBinary(this, data)
                        }
                    }
                    OP_PING -> enqueue(OP_PONG, payload)
                    OP_PONG -> Unit
                    OP_CLOSE -> break
                    else -> throw IOException("Bad opcode $opcode")
                }
            }
        } catch (_: IOException) {
        } finally {
            close()
            listener.onClosed(this)
        }
    }

    fun close(code: Int = 1000) {
        if (!closed.compareAndSet(false, true)) return
        try {
            writer.execute {
                try {
                    writeFrame(OP_CLOSE, byteArrayOf((code shr 8).toByte(), code.toByte()))
                } catch (_: IOException) {
                }
                try { socket.close() } catch (_: IOException) {}
            }
            writer.shutdown()
        } catch (_: RejectedExecutionException) {
            try { socket.close() } catch (_: IOException) {}
        }
    }

    companion object {
        const val OP_CONT = 0x0
        const val OP_TEXT = 0x1
        const val OP_BINARY = 0x2
        const val OP_CLOSE = 0x8
        const val OP_PING = 0x9
        const val OP_PONG = 0xA
        private const val MAX_MESSAGE = 1L shl 20
    }
}
