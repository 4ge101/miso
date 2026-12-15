package miso.platform

import android.util.Base64
import android.util.Log
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.EOFException
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URI
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory

/**
 * Native Kotlin RFC 6455 TLS WebSocket client (`wss://` with full TLS certificate &
 * hostname verification; `ws://` supported for local LAN self-hosted relay testing).
 *
 * Moves opaque binary frames between Android and the Rust `InternetClient` state machine
 * without inspecting payload contents or storing any account credentials.
 */
class InternetRelayClient(private val listener: Listener) {
    interface Listener {
        fun onRelayConnecting()
        fun onRelaySocketOpen()
        fun onRelayBinaryFrame(bytes: ByteArray)
        fun onRelayDisconnected(error: String?)
    }

    companion object {
        private const val TAG = "MisoRelayWs"
        private const val WS_GUID = "258EAFA5-E914-47DA-95CA-C5AB0DC85B11"
        private const val OP_BINARY = 0x2
        private const val OP_CLOSE = 0x8
        private const val OP_PING = 0x9
        private const val OP_PONG = 0xA
        private const val MAX_FRAME_BYTES = 24 * 1024
        private const val CONNECT_TIMEOUT_MS = 10_000
        private const val READ_TIMEOUT_MS = 90_000
        private const val BACKOFF_BASE_MS = 2_000L
        private const val BACKOFF_MAX_MS = 30_000L
    }

    private val random = SecureRandom()
    private val desiredEnabled = AtomicBoolean(false)
    private val generation = AtomicInteger(0)

    @Volatile
    private var targetUrl: String = ""

    @Volatile
    private var activeSocket: Socket? = null

    @Volatile
    private var activeQueue: LinkedBlockingQueue<OutboundFrame>? = null

    private data class OutboundFrame(val opcode: Int, val payload: ByteArray)

    fun configureAndConnect(url: String, enabled: Boolean) {
        val clean = url.trim()
        val same = (clean == targetUrl && enabled == desiredEnabled.get())
        targetUrl = clean
        desiredEnabled.set(enabled && clean.isNotEmpty())

        if (!desiredEnabled.get()) {
            disconnectNow(notifyListener = true, error = null)
            return
        }
        if (same && activeSocket != null && activeSocket?.isClosed == false) {
            return
        }
        reconnectNow()
    }

    fun reconnectNow() {
        val url = targetUrl
        if (!desiredEnabled.get() || url.isBlank()) {
            disconnectNow(notifyListener = true, error = null)
            return
        }
        val gen = generation.incrementAndGet()
        closeActiveSocketQuietly()
        Thread({ runConnectionLoop(gen, url) }, "miso-relay-ws-$gen").apply {
            isDaemon = true
            start()
        }
    }

    fun disconnectNow(notifyListener: Boolean = true, error: String? = null) {
        generation.incrementAndGet()
        closeActiveSocketQuietly()
        if (notifyListener) {
            listener.onRelayDisconnected(error)
        }
    }

    fun sendBinary(payload: ByteArray) {
        val q = activeQueue ?: return
        q.offer(OutboundFrame(OP_BINARY, payload.copyOf()))
    }

    private fun closeActiveSocketQuietly() {
        val q = activeQueue
        activeQueue = null
        q?.offer(OutboundFrame(OP_CLOSE, ByteArray(0)))
        val sock = activeSocket
        activeSocket = null
        runCatching { sock?.close() }
    }

    private fun runConnectionLoop(gen: Int, url: String) {
        var attempt = 0
        while (generation.get() == gen && desiredEnabled.get()) {
            var disconnectError: String? = null
            try {
                listener.onRelayConnecting()
                val uri = parseRelayUri(url)
                val sock = openSocket(uri)
                if (generation.get() != gen || !desiredEnabled.get()) {
                    runCatching { sock.close() }
                    return
                }
                activeSocket = sock
                val input = DataInputStream(BufferedInputStream(sock.getInputStream()))
                val output = BufferedOutputStream(sock.getOutputStream())

                performClientHandshake(uri, input, output)
                attempt = 0

                val queue = LinkedBlockingQueue<OutboundFrame>(256)
                activeQueue = queue

                val writerThread = Thread({
                    try {
                        while (generation.get() == gen && !sock.isClosed) {
                            val item = queue.take()
                            if (item.opcode == OP_CLOSE) {
                                runCatching { writeClientFrame(output, OP_CLOSE, ByteArray(0)) }
                                break
                            }
                            writeClientFrame(output, item.opcode, item.payload)
                        }
                    } catch (_: Throwable) {
                        runCatching { sock.close() }
                    }
                }, "miso-relay-writer-$gen").apply {
                    isDaemon = true
                    start()
                }

                listener.onRelaySocketOpen()

                while (generation.get() == gen && !sock.isClosed) {
                    val frame = readServerFrame(input)
                    when (frame.opcode) {
                        OP_BINARY -> listener.onRelayBinaryFrame(frame.payload)
                        OP_PING -> queue.offer(OutboundFrame(OP_PONG, frame.payload))
                        OP_PONG -> Unit
                        OP_CLOSE -> break
                    }
                }

                queue.offer(OutboundFrame(OP_CLOSE, ByteArray(0)))
                runCatching { sock.close() }
                runCatching { writerThread.join(1_000L) }
            } catch (err: Throwable) {
                if (generation.get() == gen && desiredEnabled.get()) {
                    disconnectError = summarizeError(err)
                    Log.w(TAG, "Relay connection interrupted: $disconnectError")
                }
            } finally {
                if (generation.get() == gen) {
                    activeQueue = null
                    runCatching { activeSocket?.close() }
                    activeSocket = null
                    listener.onRelayDisconnected(disconnectError)
                }
            }

            if (generation.get() != gen || !desiredEnabled.get()) {
                return
            }
            attempt = (attempt + 1).coerceAtMost(5)
            val delayMs = (BACKOFF_BASE_MS shl (attempt - 1)).coerceAtMost(BACKOFF_MAX_MS)
            val deadline = System.currentTimeMillis() + delayMs
            while (System.currentTimeMillis() < deadline) {
                if (generation.get() != gen || !desiredEnabled.get()) return
                runCatching { Thread.sleep(250L) }
            }
        }
    }

    private fun parseRelayUri(raw: String): URI {
        val uri = URI(raw)
        val scheme = uri.scheme?.lowercase()
        require(scheme == "wss" || scheme == "ws") { "Relay URL must start with wss:// or ws://" }
        require(!uri.host.isNullOrBlank()) { "Relay URL is missing host" }
        return uri
    }

    private fun openSocket(uri: URI): Socket {
        val isTls = uri.scheme.equals("wss", ignoreCase = true)
        val host = uri.host
        val port = if (uri.port > 0) uri.port else if (isTls) 443 else 80
        val rawSocket = Socket()
        rawSocket.tcpNoDelay = true
        rawSocket.connect(InetSocketAddress(host, port), CONNECT_TIMEOUT_MS)
        rawSocket.soTimeout = READ_TIMEOUT_MS

        if (!isTls) {
            return rawSocket
        }
        val factory = SSLSocketFactory.getDefault() as SSLSocketFactory
        val ssl = factory.createSocket(rawSocket, host, port, true) as SSLSocket
        ssl.soTimeout = READ_TIMEOUT_MS
        val params = ssl.sslParameters
        params.endpointIdentificationAlgorithm = "HTTPS"
        ssl.sslParameters = params
        ssl.startHandshake()
        val verifier = HttpsURLConnection.getDefaultHostnameVerifier()
        if (!verifier.verify(host, ssl.session)) {
            runCatching { ssl.close() }
            throw IOException("TLS hostname verification failed for $host")
        }
        return ssl
    }

    private fun performClientHandshake(uri: URI, input: DataInputStream, output: BufferedOutputStream) {
        val keyBytes = ByteArray(16).also { random.nextBytes(it) }
        val wsKey = Base64.encodeToString(keyBytes, Base64.NO_WRAP)
        val path = buildString {
            append(if (uri.rawPath.isNullOrEmpty()) "/" else uri.rawPath)
            if (!uri.rawQuery.isNullOrEmpty()) {
                append('?')
                append(uri.rawQuery)
            }
        }
        val hostHeader = if (uri.port > 0) "${uri.host}:${uri.port}" else uri.host
        val req = buildString {
            append("GET ").append(path).append(" HTTP/1.1\r\n")
            append("Host: ").append(hostHeader).append("\r\n")
            append("Upgrade: websocket\r\n")
            append("Connection: Upgrade\r\n")
            append("Sec-WebSocket-Key: ").append(wsKey).append("\r\n")
            append("Sec-WebSocket-Version: 13\r\n\r\n")
        }
        output.write(req.toByteArray(Charsets.US_ASCII))
        output.flush()

        val statusLine = readAsciiLine(input)
        if (!statusLine.startsWith("HTTP/1.1 101") && !statusLine.startsWith("HTTP/1.0 101")) {
            throw IOException("Relay upgrade rejected: $statusLine")
        }
        var acceptHeader: String? = null
        var lines = 0
        while (lines < 64) {
            val line = readAsciiLine(input)
            if (line.isEmpty()) break
            val colon = line.indexOf(':')
            if (colon > 0) {
                val name = line.substring(0, colon).trim().lowercase()
                val value = line.substring(colon + 1).trim()
                if (name == "sec-websocket-accept") {
                    acceptHeader = value
                }
            }
            lines++
        }
        val expected = computeExpectedAccept(wsKey)
        if (acceptHeader != expected) {
            throw IOException("Invalid Sec-WebSocket-Accept from relay")
        }
    }

    private fun readAsciiLine(input: DataInputStream): String {
        val buf = ByteArrayOutputStream(128)
        while (buf.size() < 2048) {
            val b = input.read()
            if (b < 0) throw EOFException("Unexpected EOF during WebSocket handshake")
            if (b == '\n'.code) break
            if (b != '\r'.code) buf.write(b)
        }
        return buf.toString("US-ASCII")
    }

    private fun computeExpectedAccept(wsKey: String): String {
        val sha1 = MessageDigest.getInstance("SHA-1")
        val digest = sha1.digest((wsKey + WS_GUID).toByteArray(Charsets.US_ASCII))
        return Base64.encodeToString(digest, Base64.NO_WRAP)
    }

    private fun writeClientFrame(output: BufferedOutputStream, opcode: Int, payload: ByteArray) {
        val mask = ByteArray(4).also { random.nextBytes(it) }
        output.write(0x80 or (opcode and 0x0F))
        val len = payload.size
        when {
            len <= 125 -> output.write(0x80 or len)
            len <= 65535 -> {
                output.write(0x80 or 126)
                output.write((len ushr 8) and 0xFF)
                output.write(len and 0xFF)
            }
            else -> {
                output.write(0x80 or 127)
                val l = len.toLong()
                for (shift in 56 downTo 0 step 8) {
                    output.write(((l ushr shift) and 0xFFL).toInt())
                }
            }
        }
        output.write(mask)
        if (len > 0) {
            val masked = ByteArray(len)
            for (i in 0 until len) {
                masked[i] = (payload[i].toInt() xor mask[i and 3].toInt()).toByte()
            }
            output.write(masked)
        }
        output.flush()
    }

    private fun readServerFrame(input: DataInputStream): OutboundFrame {
        val b0 = input.readUnsignedByte()
        val b1 = input.readUnsignedByte()
        val fin = (b0 and 0x80) != 0
        val opcode = b0 and 0x0F
        val masked = (b1 and 0x80) != 0
        val len7 = b1 and 0x7F

        if (!fin) throw IOException("Fragmented relay frame not supported")
        val payloadLen: Int = when (len7) {
            in 0..125 -> len7
            126 -> input.readUnsignedShort()
            127 -> {
                val longLen = input.readLong()
                if (longLen < 0 || longLen > MAX_FRAME_BYTES) {
                    throw IOException("Relay frame exceeds limit")
                }
                longLen.toInt()
            }
            else -> throw IOException("Invalid frame length")
        }
        if (payloadLen > MAX_FRAME_BYTES) {
            throw IOException("Relay frame exceeds $MAX_FRAME_BYTES bytes")
        }
        val mask = if (masked) ByteArray(4).also { input.readFully(it) } else null
        val payload = ByteArray(payloadLen)
        if (payloadLen > 0) {
            input.readFully(payload)
            if (mask != null) {
                for (i in 0 until payloadLen) {
                    payload[i] = (payload[i].toInt() xor mask[i and 3].toInt()).toByte()
                }
            }
        }
        return OutboundFrame(opcode, payload)
    }

    private fun summarizeError(err: Throwable): String {
        val msg = err.message.orEmpty()
        return when {
            msg.contains("UnknownHost", ignoreCase = true) || err is java.net.UnknownHostException ->
                "Relay host unreachable"
            msg.contains("timed out", ignoreCase = true) || err is java.net.SocketTimeoutException ->
                "Connection timed out"
            msg.contains("ECONNREFUSED", ignoreCase = true) || err is java.net.ConnectException ->
                "Relay server refused connection"
            msg.contains("TLS", ignoreCase = true) || err is javax.net.ssl.SSLException ->
                "TLS certificate check failed"
            msg.isNotBlank() -> msg.take(80)
            else -> "Relay disconnected"
        }
    }
}
