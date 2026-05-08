package com.tegufy.proxymanager.root

import android.util.Log
import com.tegufy.proxymanager.data.ProxyEntity
import com.tegufy.proxymanager.data.ProxyType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.InetSocketAddress
import java.net.Proxy
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

data class TestResult(
    val success: Boolean,
    val latencyMs: Int,
    val error: String? = null,
    val externalIp: String? = null
)

@Singleton
class ProxyTester @Inject constructor() {

    private val TEST_URLS = listOf(
        "https://connectivitycheck.gstatic.com/generate_204",
        "https://www.gstatic.com/generate_204",
        "https://clients3.google.com/generate_204"
    )

    suspend fun testProxy(proxy: ProxyEntity): TestResult = withContext(Dispatchers.IO) {
        val javaProxyType = when (proxy.type) {
            ProxyType.HTTP, ProxyType.HTTPS -> Proxy.Type.HTTP
            ProxyType.SOCKS4, ProxyType.SOCKS5 -> Proxy.Type.SOCKS
        }

        val javaProxy = Proxy(javaProxyType, InetSocketAddress(proxy.host, proxy.port))

        val clientBuilder = OkHttpClient.Builder()
            .proxy(javaProxy)
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(10, TimeUnit.SECONDS)

        // Add auth if needed
        if (!proxy.username.isNullOrEmpty()) {
            clientBuilder.proxyAuthenticator { _, response ->
                val credential = okhttp3.Credentials.basic(proxy.username, proxy.password ?: "")
                response.request.newBuilder()
                    .header("Proxy-Authorization", credential)
                    .build()
            }
        }

        val client = clientBuilder.build()

        try {
            for (url in TEST_URLS) {
                try {
                    val start = System.currentTimeMillis()
                    val request = Request.Builder().url(url).build()
                    val response = client.newCall(request).execute()
                    val latency = (System.currentTimeMillis() - start).toInt()

                    response.use { r ->
                        if (r.code in 200..299 || r.code == 204) {
                            val ip = getExternalIp(client)
                            return@withContext TestResult(true, latency, externalIp = ip)
                        }
                    }
                } catch (e: Exception) {
                    Log.w("ProxyTester", "URL $url failed: ${e.javaClass.simpleName}: ${e.message}")
                    continue
                }
            }
        } finally {
            client.dispatcher.executorService.shutdown()
            client.connectionPool.evictAll()
        }

        TestResult(false, -1, "All test URLs failed")
    }

    private fun getExternalIp(client: OkHttpClient): String? {
        return try {
            val request = Request.Builder()
                .url("https://ipinfo.io/json")
                .build()
            client.newCall(request).execute().use { r ->
                val body = r.body?.string()?.trim() ?: return null
                // Response: {"ip":"1.2.3.4"}
                return Regex("\"ip\"\\s*:\\s*\"([^\"]+)\"").find(body)?.groupValues?.get(1)
            }
        } catch (e: Exception) {
            null
        }
    }

    suspend fun testProxyRaw(host: String, port: Int, type: ProxyType): TestResult {
        return testProxy(ProxyEntity(name = "test", host = host, port = port, type = type))
    }
}
