package com.tegufy.proxymanager.service

import android.util.Log
import kotlinx.coroutines.*
import java.io.*
import java.net.*
import java.util.Base64

/**
 * Transparent proxy forwarder.
 *
 * Listens on [listenPort] (default 8118). iptables TPROXY redirects all TCP traffic here.
 * For each connection:
 *  1. Reads the original destination via SO_ORIGINAL_DST (getsockopt).
 *  2. Opens a CONNECT tunnel through the upstream HTTP proxy with Basic auth.
 *  3. Bidirectionally pipes client ↔ upstream proxy.
 *
 * Supports HTTP/HTTPS upstream proxies with optional username:password auth.
 * SOCKS5 upstream support can be added later.
 */
class TProxyForwarder(
    private val listenPort: Int = 8118,
    private val upstreamHost: String,
    private val upstreamPort: Int,
    private val username: String? = null,
    private val password: String? = null,
    private val proxyType: String = "HTTP", // HTTP or SOCKS5
) {
    companion object {
        private const val TAG = "TProxyForwarder"
        private const val CONNECT_TIMEOUT_MS = 10_000
        private const val BUFFER_SIZE = 8192
    }

    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    @Volatile private var serverSocket: ServerSocket? = null
    @Volatile private var running = false

    fun start() {
        if (running) return
        running = true
        scope.launch { acceptLoop() }
        Log.i(TAG, "Started on port $listenPort → $upstreamHost:$upstreamPort (${proxyType})")
    }

    fun stop() {
        running = false
        serverSocket?.runCatching { close() }
        scope.cancel()
        Log.i(TAG, "Stopped")
    }

    private suspend fun acceptLoop() {
        try {
            val ss = ServerSocket().apply {
                reuseAddress = true
                bind(InetSocketAddress("127.0.0.1", listenPort))
            }
            serverSocket = ss
            while (running) {
                val client = withContext(Dispatchers.IO) { ss.accept() }
                scope.launch { handleClient(client) }
            }
        } catch (e: Exception) {
            if (running) Log.e(TAG, "acceptLoop error: ${e.message}")
        }
    }

    private suspend fun handleClient(client: Socket) = withContext(Dispatchers.IO) {
        try {
            client.soTimeout = CONNECT_TIMEOUT_MS

            // Get original destination from SO_ORIGINAL_DST via /proc/net/tcp6 or fallback
            val (destHost, destPort) = getOriginalDest(client)
                ?: run {
                    Log.w(TAG, "Could not determine original dest for ${client.remoteSocketAddress}")
                    client.close()
                    return@withContext
                }

            Log.d(TAG, "Forwarding ${client.remoteSocketAddress} → $destHost:$destPort")

            when (proxyType.uppercase()) {
                "SOCKS5" -> handleSocks5(client, destHost, destPort)
                else -> handleHttpConnect(client, destHost, destPort)
            }
        } catch (e: Exception) {
            Log.w(TAG, "handleClient error: ${e.message}")
        } finally {
            client.runCatching { close() }
        }
    }

    // ── HTTP CONNECT tunnel ──────────────────────────────────────────────────

    private fun handleHttpConnect(client: Socket, destHost: String, destPort: Int) {
        val upstream = Socket().apply {
            connect(InetSocketAddress(upstreamHost, upstreamPort), CONNECT_TIMEOUT_MS)
            soTimeout = CONNECT_TIMEOUT_MS
        }
        try {
            val upOut = upstream.getOutputStream()
            val upIn  = upstream.getInputStream()

            // Send CONNECT request
            val connectReq = buildString {
                append("CONNECT $destHost:$destPort HTTP/1.1\r\n")
                append("Host: $destHost:$destPort\r\n")
                if (!username.isNullOrEmpty()) {
                    val creds = Base64.getEncoder().encodeToString("$username:$password".toByteArray())
                    append("Proxy-Authorization: Basic $creds\r\n")
                }
                append("\r\n")
            }
            upOut.write(connectReq.toByteArray())
            upOut.flush()

            // Read CONNECT response
            val response = readHttpResponse(upIn)
            if (!response.startsWith("HTTP/1.1 200") && !response.startsWith("HTTP/1.0 200")) {
                Log.w(TAG, "CONNECT rejected: ${response.lines().firstOrNull()}")
                client.getOutputStream().write("HTTP/1.1 502 Bad Gateway\r\n\r\n".toByteArray())
                return
            }

            // Bidirectional pipe
            upstream.soTimeout = 0
            client.soTimeout = 0
            pipe(client, upstream)
        } finally {
            upstream.runCatching { close() }
        }
    }

    // ── SOCKS5 tunnel ────────────────────────────────────────────────────────

    private fun handleSocks5(client: Socket, destHost: String, destPort: Int) {
        val upstream = Socket().apply {
            connect(InetSocketAddress(upstreamHost, upstreamPort), CONNECT_TIMEOUT_MS)
            soTimeout = CONNECT_TIMEOUT_MS
        }
        try {
            val upOut = DataOutputStream(upstream.getOutputStream())
            val upIn  = DataInputStream(upstream.getInputStream())

            // Greeting
            val hasAuth = !username.isNullOrEmpty()
            upOut.write(byteArrayOf(0x05, if (hasAuth) 0x02 else 0x01, 0x00, if (hasAuth) 0x02 else 0x00))
            upOut.flush()

            val ver = upIn.read()
            val method = upIn.read()
            if (ver != 5) { Log.w(TAG, "SOCKS5 bad version $ver"); return }

            if (method == 0x02 && hasAuth) {
                // Username/password auth (RFC 1929)
                val userBytes = username!!.toByteArray()
                val passBytes = (password ?: "").toByteArray()
                upOut.write(byteArrayOf(0x01, userBytes.size.toByte()))
                upOut.write(userBytes)
                upOut.write(byteArrayOf(passBytes.size.toByte()))
                upOut.write(passBytes)
                upOut.flush()
                upIn.read(); val authStatus = upIn.read()
                if (authStatus != 0x00) { Log.w(TAG, "SOCKS5 auth failed"); return }
            } else if (method != 0x00) {
                Log.w(TAG, "SOCKS5 no acceptable auth method: $method"); return
            }

            // CONNECT request
            val hostBytes = destHost.toByteArray()
            upOut.write(byteArrayOf(0x05, 0x01, 0x00, 0x03, hostBytes.size.toByte()))
            upOut.write(hostBytes)
            upOut.writeShort(destPort)
            upOut.flush()

            // Response
            upIn.read(); val rep = upIn.read()
            if (rep != 0x00) { Log.w(TAG, "SOCKS5 connect failed: $rep"); return }
            upIn.read() // reserved
            val atyp = upIn.read()
            when (atyp) {
                0x01 -> repeat(4) { upIn.read() }  // IPv4
                0x03 -> { val len = upIn.read(); repeat(len) { upIn.read() } } // domain
                0x04 -> repeat(16) { upIn.read() } // IPv6
            }
            upIn.readShort() // bound port

            upstream.soTimeout = 0
            client.soTimeout = 0
            pipe(client, upstream)
        } finally {
            upstream.runCatching { close() }
        }
    }

    // ── Helpers ──────────────────────────────────────────────────────────────

    /**
     * Bidirectional pipe between two sockets using two coroutines.
     * Closes both when either side finishes.
     */
    private fun pipe(a: Socket, b: Socket) {
        val aIn  = a.getInputStream()
        val bOut = b.getOutputStream()
        val bIn  = b.getInputStream()
        val aOut = a.getOutputStream()

        val job1 = scope.launch(Dispatchers.IO) { copy(aIn, bOut) }
        val job2 = scope.launch(Dispatchers.IO) { copy(bIn, aOut) }

        runBlocking { job1.join(); job2.join() }
        a.runCatching { close() }
        b.runCatching { close() }
    }

    private fun copy(input: InputStream, output: OutputStream) {
        val buf = ByteArray(BUFFER_SIZE)
        try {
            var n: Int
            while (input.read(buf).also { n = it } != -1) {
                output.write(buf, 0, n)
                output.flush()
            }
        } catch (_: Exception) {}
    }

    private fun readHttpResponse(input: InputStream): String {
        val sb = StringBuilder()
        var prev = -1
        var pprev = -1
        var ppprev = -1
        while (true) {
            val c = input.read()
            if (c == -1) break
            sb.append(c.toChar())
            // Detect \r\n\r\n (end of headers)
            if (ppprev == '\r'.code && pprev == '\n'.code && prev == '\r'.code && c == '\n'.code) break
            ppprev = pprev; pprev = prev; prev = c
        }
        return sb.toString()
    }

    /**
     * Retrieve the original destination of a TPROXY-redirected connection.
     *
     * Android doesn't expose getsockopt(SO_ORIGINAL_DST) via Java, so we read
     * /proc/net/tcp (or tcp6) and match by local port of the client socket.
     *
     * Falls back to parsing /proc/net/tcp6 for IPv6.
     */
    private fun getOriginalDest(client: Socket): Pair<String, Int>? {
        // With TPROXY the kernel preserves the original dst in the socket.
        // We can read it from /proc/net/tcp by matching the client's local port.
        return try {
            val localPort = (client.localSocketAddress as? InetSocketAddress)?.port ?: return null
            readOriginalDestFromProc("/proc/net/tcp", localPort)
                ?: readOriginalDestFromProc("/proc/net/tcp6", localPort)
        } catch (e: Exception) {
            Log.w(TAG, "getOriginalDest error: ${e.message}")
            null
        }
    }

    private fun readOriginalDestFromProc(path: String, localPort: Int): Pair<String, Int>? {
        // /proc/net/tcp columns: sl local_address rem_address st tx_queue rx_queue ...
        // local_address = hex(ip):hex(port) in little-endian
        return try {
            File(path).bufferedReader().useLines { lines ->
                lines.drop(1).forEach { line ->
                    val parts = line.trim().split("\\s+".toRegex())
                    if (parts.size < 4) return@forEach
                    val localHex = parts[1]   // e.g. "0100007F:1F90"
                    val remHex   = parts[2]   // original dest stored in rem for TPROXY
                    val colonIdx = localHex.indexOf(':')
                    if (colonIdx < 0) return@forEach
                    val lPort = localHex.substring(colonIdx + 1).toInt(16)
                    if (lPort == localPort) {
                        val (host, port) = parseHexAddr(remHex) ?: return@forEach
                        return host to port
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
                // IPv4 little-endian 32-bit
                val ip = (0 until 4).map { i ->
                    ipHex.substring(i * 2, i * 2 + 2).toInt(16)
                }.reversed().joinToString(".")
                ip to port
            }
            32 -> {
                // IPv6 — 4 groups of 8 hex chars, each group little-endian 32-bit
                val parts = (0 until 4).map { g ->
                    val chunk = ipHex.substring(g * 8, g * 8 + 8)
                    (0 until 4).map { i -> chunk.substring(i * 2, i * 2 + 2) }.reversed().joinToString("")
                }
                val ipv6 = parts.joinToString(":") { it.chunked(4).joinToString(":") }
                "[$ipv6]" to port
            }
            else -> null
        }
    }
}
