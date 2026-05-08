package com.tegufy.proxymanager.service

import android.util.Log
import kotlinx.coroutines.*
import java.io.*
import java.net.*
import java.util.Base64

/**
 * Dual-mode proxy forwarder — listens on [listenPort] and handles two cases:
 *
 * 1. **HTTP proxy mode** (SYSTEM): clients connect directly and send
 *    `CONNECT host:port` or `GET http://...` — standard HTTP proxy protocol.
 *    Used when system proxy = 127.0.0.1:[listenPort].
 *
 * 2. **Transparent proxy mode** (TPROXY/PER_APP): iptables redirects TCP here.
 *    Original destination is recovered from /proc/net/tcp.
 *
 * In both cases traffic is forwarded to the upstream proxy with auth injected.
 */
class TProxyForwarder(
    private val listenPort: Int = 8118,
    private val upstreamHost: String,
    private val upstreamPort: Int,
    private val username: String? = null,
    private val password: String? = null,
    private val proxyType: String = "HTTP",
) {
    companion object {
        private const val TAG = "TProxyForwarder"
        private const val CONNECT_TIMEOUT_MS = 15_000
        private const val BUFFER_SIZE = 8192
    }

    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    @Volatile private var serverSocket: ServerSocket? = null
    @Volatile private var running = false

    fun start() {
        if (running) return
        running = true
        scope.launch { acceptLoop() }
        Log.i(TAG, "Started :$listenPort → $upstreamHost:$upstreamPort ($proxyType)")
    }

    fun stop() {
        running = false
        serverSocket?.runCatching { close() }
        scope.cancel()
        Log.i(TAG, "Stopped")
    }

    // ── Accept loop ──────────────────────────────────────────────────────────

    private suspend fun acceptLoop() {
        try {
            val ss = ServerSocket().apply {
                reuseAddress = true
                bind(InetSocketAddress("127.0.0.1", listenPort))
            }
            serverSocket = ss
            Log.i(TAG, "Listening on 127.0.0.1:$listenPort")
            while (running) {
                val client = withContext(Dispatchers.IO) { ss.accept() }
                scope.launch { handleClient(client) }
            }
        } catch (e: Exception) {
            if (running) Log.e(TAG, "acceptLoop: ${e.message}")
        }
    }

    // ── Per-connection handler ───────────────────────────────────────────────

    private suspend fun handleClient(client: Socket) = withContext(Dispatchers.IO) {
        try {
            client.soTimeout = CONNECT_TIMEOUT_MS
            val clientIn = client.getInputStream()

            // Peek first bytes to detect HTTP proxy request vs raw TPROXY traffic
            val peekBuf = ByteArray(8)
            val peekStream = PushbackInputStream(clientIn, peekBuf.size)
            val peekLen = peekStream.read(peekBuf)
            if (peekLen <= 0) { client.close(); return@withContext }
            peekStream.unread(peekBuf, 0, peekLen)

            val firstBytes = String(peekBuf, 0, peekLen, Charsets.ISO_8859_1)
            val isHttpProxy = firstBytes.startsWith("CONNECT ") ||
                              firstBytes.startsWith("GET http") ||
                              firstBytes.startsWith("POST htt") ||
                              firstBytes.startsWith("HEAD htt") ||
                              firstBytes.startsWith("PUT http") ||
                              firstBytes.startsWith("DELETE h")

            if (isHttpProxy) {
                handleHttpProxyRequest(client, peekStream)
            } else {
                handleTransparent(client, peekStream)
            }
        } catch (e: Exception) {
            Log.w(TAG, "handleClient: ${e.message}")
        } finally {
            client.runCatching { close() }
        }
    }

    // ── Mode 1: HTTP proxy protocol (SYSTEM mode) ────────────────────────────

    private fun handleHttpProxyRequest(client: Socket, clientIn: InputStream) {
        // Read full request line + headers
        val headerLines = mutableListOf<String>()
        val br = BufferedReader(InputStreamReader(clientIn, Charsets.ISO_8859_1))
        var line = br.readLine()
        while (line != null && line.isNotEmpty()) {
            headerLines.add(line)
            line = br.readLine()
        }
        if (headerLines.isEmpty()) return

        val requestLine = headerLines[0]
        Log.d(TAG, "HTTP proxy: $requestLine")

        if (requestLine.startsWith("CONNECT ")) {
            // HTTPS tunnel: CONNECT host:port HTTP/1.x
            val target = requestLine.split(" ")[1]
            val (destHost, destPort) = parseHostPort(target) ?: return
            // Tell client tunnel established
            client.getOutputStream().write("HTTP/1.1 200 Connection established\r\n\r\n".toByteArray())
            client.getOutputStream().flush()
            // Now forward raw TCP through upstream proxy
            forwardViaTunnel(client.getInputStream(), client.getOutputStream(), destHost, destPort)
        } else {
            // Plain HTTP: forward request to upstream proxy (re-inject auth header)
            forwardHttpRequest(client, requestLine, headerLines, br)
        }
    }

    private fun forwardViaTunnel(clientIn: InputStream, clientOut: OutputStream, destHost: String, destPort: Int) {
        val upstream = Socket().apply {
            connect(InetSocketAddress(upstreamHost, upstreamPort), CONNECT_TIMEOUT_MS)
            soTimeout = 0
        }
        try {
            when (proxyType.uppercase()) {
                "SOCKS5" -> socks5Handshake(upstream, destHost, destPort)
                else -> httpConnectHandshake(upstream, destHost, destPort)
            }
            pipe(clientIn, clientOut, upstream.getInputStream(), upstream.getOutputStream())
        } finally {
            upstream.runCatching { close() }
        }
    }

    private fun forwardHttpRequest(
        client: Socket,
        requestLine: String,
        headers: List<String>,
        bodyReader: BufferedReader
    ) {
        val upstream = Socket().apply {
            connect(InetSocketAddress(upstreamHost, upstreamPort), CONNECT_TIMEOUT_MS)
            soTimeout = 0
        }
        try {
            val upOut = upstream.getOutputStream()
            val sb = StringBuilder()
            sb.append("$requestLine\r\n")
            // Re-add headers, inject auth, strip existing proxy-auth
            var hasAuth = false
            for (h in headers.drop(1)) {
                if (h.startsWith("Proxy-Authorization:", ignoreCase = true)) { hasAuth = true; continue }
                sb.append("$h\r\n")
            }
            if (!username.isNullOrEmpty()) {
                val creds = Base64.getEncoder().encodeToString("$username:$password".toByteArray())
                sb.append("Proxy-Authorization: Basic $creds\r\n")
            }
            sb.append("\r\n")
            upOut.write(sb.toString().toByteArray(Charsets.ISO_8859_1))
            upOut.flush()
            pipe(client.getInputStream(), client.getOutputStream(),
                 upstream.getInputStream(), upstream.getOutputStream())
        } finally {
            upstream.runCatching { close() }
        }
    }

    // ── Mode 2: Transparent proxy (TPROXY/PER_APP) ──────────────────────────

    private fun handleTransparent(client: Socket, clientIn: InputStream) {
        val (destHost, destPort) = getOriginalDest(client) ?: run {
            Log.w(TAG, "TPROXY: cannot get original dest for ${client.remoteSocketAddress}")
            return
        }
        Log.d(TAG, "TPROXY: ${client.remoteSocketAddress} → $destHost:$destPort")
        forwardViaTunnel(clientIn, client.getOutputStream(), destHost, destPort)
    }

    // ── Upstream handshakes ──────────────────────────────────────────────────

    private fun httpConnectHandshake(upstream: Socket, destHost: String, destPort: Int) {
        val upOut = upstream.getOutputStream()
        val upIn  = upstream.getInputStream()
        val req = buildString {
            append("CONNECT $destHost:$destPort HTTP/1.1\r\n")
            append("Host: $destHost:$destPort\r\n")
            if (!username.isNullOrEmpty()) {
                val creds = Base64.getEncoder().encodeToString("$username:$password".toByteArray())
                append("Proxy-Authorization: Basic $creds\r\n")
            }
            append("\r\n")
        }
        upOut.write(req.toByteArray())
        upOut.flush()
        val resp = readHttpResponseLine(upIn)
        if (!resp.contains("200")) throw IOException("CONNECT rejected: $resp")
        // drain remaining headers
        val br = BufferedReader(InputStreamReader(upIn, Charsets.ISO_8859_1))
        // already consumed status line; drain headers
        var h = br.readLine()
        while (h != null && h.isNotEmpty()) h = br.readLine()
    }

    private fun socks5Handshake(upstream: Socket, destHost: String, destPort: Int) {
        val upOut = DataOutputStream(upstream.getOutputStream())
        val upIn  = DataInputStream(upstream.getInputStream())
        val hasAuth = !username.isNullOrEmpty()
        upOut.write(byteArrayOf(0x05, if (hasAuth) 0x02 else 0x01, 0x00, if (hasAuth) 0x02 else 0x00))
        upOut.flush()
        upIn.read(); val method = upIn.read()
        if (method == 0x02 && hasAuth) {
            val u = username!!.toByteArray(); val p = (password ?: "").toByteArray()
            upOut.write(byteArrayOf(0x01, u.size.toByte())); upOut.write(u)
            upOut.write(byteArrayOf(p.size.toByte())); upOut.write(p); upOut.flush()
            upIn.read(); if (upIn.read() != 0x00) throw IOException("SOCKS5 auth failed")
        } else if (method != 0x00) throw IOException("SOCKS5 no acceptable method: $method")
        val hb = destHost.toByteArray()
        upOut.write(byteArrayOf(0x05, 0x01, 0x00, 0x03, hb.size.toByte()))
        upOut.write(hb); upOut.writeShort(destPort); upOut.flush()
        upIn.read(); val rep = upIn.read()
        if (rep != 0x00) throw IOException("SOCKS5 connect failed: $rep")
        upIn.read()
        when (upIn.read()) {
            0x01 -> repeat(4) { upIn.read() }
            0x03 -> repeat(upIn.read()) { upIn.read() }
            0x04 -> repeat(16) { upIn.read() }
        }
        upIn.readShort()
    }

    // ── Bidirectional pipe ───────────────────────────────────────────────────

    private fun pipe(aIn: InputStream, aOut: OutputStream, bIn: InputStream, bOut: OutputStream) {
        val j1 = scope.launch(Dispatchers.IO) { copyStream(aIn, bOut) }
        val j2 = scope.launch(Dispatchers.IO) { copyStream(bIn, aOut) }
        runBlocking { j1.join(); j2.join() }
    }

    private fun copyStream(input: InputStream, output: OutputStream) {
        val buf = ByteArray(BUFFER_SIZE)
        try {
            var n: Int
            while (input.read(buf).also { n = it } != -1) {
                output.write(buf, 0, n)
                output.flush()
            }
        } catch (_: Exception) {}
    }

    // ── Helpers ──────────────────────────────────────────────────────────────

    private fun readHttpResponseLine(input: InputStream): String {
        val sb = StringBuilder()
        var prev = -1
        while (true) {
            val c = input.read()
            if (c == -1 || (prev == '\r'.code && c == '\n'.code)) break
            sb.append(c.toChar())
            prev = c
        }
        return sb.toString()
    }

    private fun parseHostPort(hostPort: String): Pair<String, Int>? {
        val lastColon = hostPort.lastIndexOf(':')
        if (lastColon < 0) return null
        val host = hostPort.substring(0, lastColon)
        val port = hostPort.substring(lastColon + 1).toIntOrNull() ?: return null
        return host to port
    }

    private fun getOriginalDest(client: Socket): Pair<String, Int>? {
        return try {
            val localPort = (client.localSocketAddress as? InetSocketAddress)?.port ?: return null
            readOriginalDestFromProc("/proc/net/tcp", localPort)
                ?: readOriginalDestFromProc("/proc/net/tcp6", localPort)
        } catch (e: Exception) {
            Log.w(TAG, "getOriginalDest: ${e.message}")
            null
        }
    }

    private fun readOriginalDestFromProc(path: String, localPort: Int): Pair<String, Int>? {
        return try {
            File(path).bufferedReader().useLines { lines ->
                lines.drop(1).forEach { line ->
                    val parts = line.trim().split("\\s+".toRegex())
                    if (parts.size < 4) return@forEach
                    val localHex = parts[1]
                    val remHex   = parts[2]
                    val colonIdx = localHex.indexOf(':')
                    if (colonIdx < 0) return@forEach
                    val lPort = localHex.substring(colonIdx + 1).toInt(16)
                    if (lPort == localPort) {
                        return parseHexAddr(remHex)
                    }
                }
                null
            }
        } catch (_: Exception) { null }
    }

    private fun parseHexAddr(hex: String): Pair<String, Int>? {
        val colon = hex.indexOf(':')
        if (colon < 0) return null
        val ipHex   = hex.substring(0, colon)
        val portHex = hex.substring(colon + 1)
        val port = portHex.toIntOrNull(16) ?: return null
        return when (ipHex.length) {
            8 -> {
                val ip = (0 until 4).map { i ->
                    ipHex.substring(i * 2, i * 2 + 2).toInt(16)
                }.reversed().joinToString(".")
                ip to port
            }
            32 -> {
                val parts = (0 until 4).map { g ->
                    val chunk = ipHex.substring(g * 8, g * 8 + 8)
                    (0 until 4).map { i -> chunk.substring(i * 2, i * 2 + 2) }.reversed().joinToString("")
                }
                "[${parts.joinToString(":") { it.chunked(4).joinToString(":") }}]" to port
            }
            else -> null
        }
    }
}
