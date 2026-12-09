package com.screenbridge.app.server

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import java.security.MessageDigest
import java.util.Base64
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

/**
 * Tiny HTTP/1.1 server hosted on the phone. Serves the web app from assets/web and
 * upgrades /ws to a WebSocket used for WebRTC signalling, input events and the
 * JPEG compatibility stream. Binds to all interfaces so the hotspot address works
 * whatever subnet Android picked.
 */
class LocalServer(
    private val port: Int,
    private val handler: Handler,
    /** Returns the bytes of a web asset (e.g. "index.html"), or null if it doesn't exist. */
    private val loadAsset: (String) -> ByteArray?,
) {
    interface Handler : WebSocketConnection.Listener {
        /** Returns true if the access code in the query is valid. */
        fun authorize(code: String?): Boolean
        fun onOpen(conn: WebSocketConnection)
        /** Small public JSON for the start screen (device name, whether a code is needed). */
        fun infoJson(): String = "{}"
    }

    private var serverSocket: ServerSocket? = null
    private val pool: ExecutorService = Executors.newCachedThreadPool { r ->
        Thread(r, "http-worker").apply { isDaemon = true }
    }
    private val ids = AtomicInteger(1)
    @Volatile private var running = false

    /** @throws IOException if the port cannot be bound (e.g. already in use). */
    fun start() {
        val ss = ServerSocket()
        ss.reuseAddress = true
        ss.bind(InetSocketAddress(port), 32)
        serverSocket = ss
        running = true
        Thread({
            while (running) {
                val s = try { ss.accept() } catch (_: IOException) { break }
                pool.execute { handle(s) }
            }
        }, "http-accept").apply { isDaemon = true }.start()
    }

    fun stop() {
        running = false
        try { serverSocket?.close() } catch (_: IOException) {}
        pool.shutdownNow()
    }

    private fun handle(socket: Socket) {
        try {
            socket.tcpNoDelay = true
            socket.soTimeout = 15_000
            val input = socket.getInputStream()
            val requestLine = readLine(input) ?: return socket.close()
            val headers = HashMap<String, String>()
            while (true) {
                val line = readLine(input) ?: return socket.close()
                if (line.isEmpty()) break
                val idx = line.indexOf(':')
                if (idx > 0) headers[line.substring(0, idx).trim().lowercase()] = line.substring(idx + 1).trim()
            }
            val parts = requestLine.split(' ')
            if (parts.size < 2) return socket.close()
            val method = parts[0]
            val target = parts[1]
            val path = target.substringBefore('?')
            val query = parseQuery(target.substringAfter('?', ""))
            val out = socket.getOutputStream()

            if (path == "/ws" && headers["upgrade"]?.equals("websocket", ignoreCase = true) == true) {
                upgrade(socket, input, out, headers, query)
                return
            }
            if (method != "GET" && method != "HEAD") {
                respond(out, 405, "text/plain", "Method not allowed".toByteArray(), method == "HEAD")
                return socket.close()
            }
            if (path == "/info.json") {
                respond(out, 200, "application/json; charset=utf-8", handler.infoJson().toByteArray(), method == "HEAD")
                return socket.close()
            }
            val asset = when (path) {
                "/", "/index.html" -> "index.html"
                else -> path.removePrefix("/").takeIf { it.matches(Regex("[a-zA-Z0-9_.-]+")) }
            }
            val body = asset?.let { readAsset(it) }
            if (body == null) {
                respond(out, 404, "text/plain", "Not found".toByteArray(), method == "HEAD")
            } else {
                respond(out, 200, mimeFor(asset), body, method == "HEAD")
            }
            socket.close()
        } catch (_: Exception) {
            try { socket.close() } catch (_: IOException) {}
        }
    }

    private fun upgrade(socket: Socket, input: InputStream, out: OutputStream, headers: Map<String, String>, query: Map<String, String>) {
        val key = headers["sec-websocket-key"]
        if (key == null) {
            respond(out, 400, "text/plain", "Bad request".toByteArray(), false)
            socket.close(); return
        }
        val accept = Base64.getEncoder().encodeToString(
            MessageDigest.getInstance("SHA-1").digest((key + WS_GUID).toByteArray(Charsets.ISO_8859_1)),
        )
        val resp = "HTTP/1.1 101 Switching Protocols\r\n" +
            "Upgrade: websocket\r\nConnection: Upgrade\r\n" +
            "Sec-WebSocket-Accept: $accept\r\n\r\n"
        out.write(resp.toByteArray(Charsets.ISO_8859_1))
        out.flush()
        // 30 s without any frame (the server pings every 10 s) means the client vanished.
        socket.soTimeout = 30_000
        val conn = WebSocketConnection(socket, input, ids.getAndIncrement(), socket.inetAddress?.hostAddress ?: "?")
        if (!handler.authorize(query["k"])) {
            // Custom close code tells the page to ask for the access code.
            conn.close(4001)
            return
        }
        handler.onOpen(conn)
        conn.readLoop(handler)
    }

    private fun respond(out: OutputStream, code: Int, type: String, body: ByteArray, headOnly: Boolean) {
        val reason = when (code) { 200 -> "OK"; 400 -> "Bad Request"; 404 -> "Not Found"; 405 -> "Method Not Allowed"; else -> "Error" }
        val head = "HTTP/1.1 $code $reason\r\n" +
            "Content-Type: $type\r\n" +
            "Content-Length: ${body.size}\r\n" +
            "Cache-Control: no-store\r\n" +
            "X-Content-Type-Options: nosniff\r\n" +
            "Connection: close\r\n\r\n"
        out.write(head.toByteArray(Charsets.ISO_8859_1))
        if (!headOnly) out.write(body)
        out.flush()
    }

    private fun readAsset(name: String): ByteArray? = try {
        loadAsset(name)
    } catch (_: Exception) {
        null
    }

    private fun mimeFor(name: String): String = when (name.substringAfterLast('.', "")) {
        "html" -> "text/html; charset=utf-8"
        "js" -> "text/javascript; charset=utf-8"
        "css" -> "text/css; charset=utf-8"
        "svg" -> "image/svg+xml"
        "png" -> "image/png"
        "json", "webmanifest" -> "application/manifest+json"
        else -> "application/octet-stream"
    }

    private fun parseQuery(q: String): Map<String, String> =
        q.split('&').filter { it.isNotEmpty() }.associate {
            val k = it.substringBefore('=')
            val v = it.substringAfter('=', "")
            decode(k) to decode(v)
        }

    private fun decode(s: String): String = try { URLDecoder.decode(s, "UTF-8") } catch (_: Exception) { s }

    /** Reads one CRLF-terminated header line (max 8 KB) without buffering past it. */
    private fun readLine(input: InputStream): String? {
        val buf = ByteArrayOutputStream()
        while (true) {
            val c = input.read()
            if (c == -1) return if (buf.size() == 0) null else buf.toString("ISO-8859-1")
            if (c == '\n'.code) break
            if (c != '\r'.code) buf.write(c)
            if (buf.size() > 8192) throw IOException("Header too long")
        }
        return buf.toString("ISO-8859-1")
    }

    companion object {
        private const val WS_GUID = "258EAFA5-E914-47DA-95CA-C5AB0DC85B11"
    }
}
