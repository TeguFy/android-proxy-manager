package com.tegufy.proxymanager.root

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.InetSocketAddress
import java.net.Proxy
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

data class IpCheckResult(
    val directIp: String?,
    val proxyIp: String?,
    /** True if proxy is working and routes through a different IP than direct. */
    val isProxied: Boolean
)

/**
 * Checks the external IP address both directly and via a given proxy.
 * Useful for verifying that a proxy is actually routing traffic.
 *
 * Uses api64.ipify.org which supports IPv4 and IPv6.
 */
@Singleton
class IpChecker @Inject constructor() {

    private val IP_CHECK_URL = "https://api64.ipify.org?format=json"
    private val IP_REGEX = Regex("\"ip\"\\s*:\\s*\"([^\"]+)\"")

    suspend fun check(proxyHost: String, proxyPort: Int, proxyType: Proxy.Type): IpCheckResult =
        withContext(Dispatchers.IO) {
            val directIp = fetchIp(null)
            val proxyIp = fetchIp(Proxy(proxyType, InetSocketAddress(proxyHost, proxyPort)))
            IpCheckResult(
                directIp = directIp,
                proxyIp = proxyIp,
                isProxied = proxyIp != null && proxyIp != directIp
            )
        }

    private fun fetchIp(proxy: Proxy?): String? {
        val clientBuilder = OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(10, TimeUnit.SECONDS)
        if (proxy != null) clientBuilder.proxy(proxy)
        val client = clientBuilder.build()
        return try {
            val request = Request.Builder().url(IP_CHECK_URL).build()
            client.newCall(request).execute().use { r ->
                val body = r.body?.string()?.trim() ?: return null
                IP_REGEX.find(body)?.groupValues?.get(1)
            }
        } catch (e: Exception) {
            null
        } finally {
            client.dispatcher.executorService.shutdown()
            client.connectionPool.evictAll()
        }
    }
}
