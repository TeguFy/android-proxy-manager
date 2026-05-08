package com.tegufy.proxymanager.root

import android.util.Log
import com.google.gson.Gson
import com.tegufy.proxymanager.data.AppProxyAssignment
import com.tegufy.proxymanager.data.GlobalConfig
import com.tegufy.proxymanager.data.ProxyEntity
import com.tegufy.proxymanager.data.ProxyMode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

private const val TAG = "IptablesManager"
private const val CONFIG_DIR = "/data/local/proxy-manager"

@Singleton
class IptablesManager @Inject constructor() {

    private val gson = Gson()

    // ── System proxy (Settings.Global) ──────────────────────────────────────

    suspend fun setSystemProxy(host: String, port: Int): Boolean {
        val result = RootCommand.exec(
            "settings put global http_proxy $host:$port",
            "settings put global global_http_proxy_host $host",
            "settings put global global_http_proxy_port $port"
        )
        Log.d(TAG, "setSystemProxy($host:$port) → ${result.success}")
        return result.success
    }

    suspend fun clearSystemProxy(): Boolean {
        val result = RootCommand.exec(
            "settings put global http_proxy :0",
            "settings delete global global_http_proxy_host",
            "settings delete global global_http_proxy_port"
        )
        return result.success
    }

    // ── TPROXY (transparent proxy via iptables) ──────────────────────────────

    suspend fun setupTProxy(tproxyPort: Int): Boolean {
        val mark = "0x01"
        val table = "100"

        val result = RootCommand.exec(
            // Routing rule
            "ip rule add fwmark $mark table $table 2>/dev/null || true",
            "ip route add local default dev lo table $table 2>/dev/null || true",
            // Create chain
            "iptables -t mangle -N PROXY_TPROXY 2>/dev/null || true",
            "iptables -t mangle -F PROXY_TPROXY",
            // Skip private ranges
            "iptables -t mangle -A PROXY_TPROXY -d 127.0.0.0/8 -j RETURN",
            "iptables -t mangle -A PROXY_TPROXY -d 10.0.0.0/8 -j RETURN",
            "iptables -t mangle -A PROXY_TPROXY -d 172.16.0.0/12 -j RETURN",
            "iptables -t mangle -A PROXY_TPROXY -d 192.168.0.0/16 -j RETURN",
            // TPROXY rule
            "iptables -t mangle -A PROXY_TPROXY -p tcp -j TPROXY --tproxy-mark $mark --on-port $tproxyPort",
            // Attach to PREROUTING
            "iptables -t mangle -D PREROUTING -j PROXY_TPROXY 2>/dev/null || true",
            "iptables -t mangle -A PREROUTING -j PROXY_TPROXY"
        )
        Log.d(TAG, "setupTProxy(port=$tproxyPort) → ${result.success}")
        return result.success
    }

    suspend fun teardownTProxy(): Boolean {
        val result = RootCommand.exec(
            "iptables -t mangle -D PREROUTING -j PROXY_TPROXY 2>/dev/null || true",
            "iptables -t mangle -F PROXY_TPROXY 2>/dev/null || true",
            "iptables -t mangle -X PROXY_TPROXY 2>/dev/null || true",
            "ip rule del fwmark 0x01 table 100 2>/dev/null || true",
            "ip route del local default dev lo table 100 2>/dev/null || true"
        )
        return result.success
    }

    // ── Per-app proxy (by UID) ───────────────────────────────────────────────

    suspend fun setupAppProxy(uid: Int, tproxyPort: Int): Boolean {
        val mark = "0x01"
        val table = "100"
        val chain = "PROXY_APP_$uid"

        val result = RootCommand.exec(
            // Routing rules (idempotent)
            "ip rule add fwmark $mark table $table 2>/dev/null || true",
            "ip route add local default dev lo table $table 2>/dev/null || true",
            // Ensure PREROUTING TPROXY chain exists
            "iptables -t mangle -N PROXY_TPROXY 2>/dev/null || true",
            "iptables -t mangle -F PROXY_TPROXY",
            "iptables -t mangle -A PROXY_TPROXY -d 127.0.0.0/8 -j RETURN",
            "iptables -t mangle -A PROXY_TPROXY -d 10.0.0.0/8 -j RETURN",
            "iptables -t mangle -A PROXY_TPROXY -d 172.16.0.0/12 -j RETURN",
            "iptables -t mangle -A PROXY_TPROXY -d 192.168.0.0/16 -j RETURN",
            "iptables -t mangle -A PROXY_TPROXY -p tcp -j TPROXY --tproxy-mark $mark --on-port $tproxyPort",
            "iptables -t mangle -D PREROUTING -j PROXY_TPROXY 2>/dev/null || true",
            "iptables -t mangle -A PREROUTING -j PROXY_TPROXY",
            // Per-app OUTPUT: MARK (not TPROXY — TPROXY is invalid in OUTPUT chain)
            "iptables -t mangle -N $chain 2>/dev/null || true",
            "iptables -t mangle -F $chain",
            "iptables -t mangle -A $chain -d 127.0.0.0/8 -j RETURN",
            "iptables -t mangle -A $chain -d 10.0.0.0/8 -j RETURN",
            "iptables -t mangle -A $chain -d 172.16.0.0/12 -j RETURN",
            "iptables -t mangle -A $chain -d 192.168.0.0/16 -j RETURN",
            "iptables -t mangle -A $chain -p tcp -j MARK --set-mark $mark",
            "iptables -t mangle -D OUTPUT -m owner --uid-owner $uid -j $chain 2>/dev/null || true",
            "iptables -t mangle -A OUTPUT -m owner --uid-owner $uid -j $chain"
        )
        Log.d(TAG, "setupAppProxy(uid=$uid) → ${result.success}")
        return result.success
    }

    suspend fun teardownAppProxy(uid: Int): Boolean {
        val chain = "PROXY_APP_$uid"
        val result = RootCommand.exec(
            "iptables -t mangle -D OUTPUT -m owner --uid-owner $uid -j $chain 2>/dev/null || true",
            "iptables -t mangle -F $chain 2>/dev/null || true",
            "iptables -t mangle -X $chain 2>/dev/null || true"
        )
        return result.success
    }

    // ── Config file (shared with Magisk service + LSPosed) ───────────────────

    suspend fun writeConfig(
        config: GlobalConfig,
        globalProxy: ProxyEntity?,
        assignments: List<AppProxyAssignment>,
        allProxies: List<ProxyEntity>
    ): Boolean = withContext(Dispatchers.IO) {
        val appProxies = assignments.associate { a ->
            val proxy = allProxies.find { it.id == a.proxyId }
            a.packageName to mapOf(
                "host" to (proxy?.host ?: ""),
                "port" to (proxy?.port ?: 0),
                "type" to (proxy?.type?.name ?: "HTTP"),
                "uid" to a.uid,
                "enabled" to a.enabled
            )
        }

        val json = gson.toJson(mapOf(
            "enabled" to config.enabled,
            "mode" to config.mode.name.lowercase(),
            "global_proxy" to globalProxy?.let { "${it.host}:${it.port}" },
            "tproxy_port" to config.tproxyPort,
            "app_proxies" to appProxies
        ))

        // Write via root (config dir is owned by root)
        val tmpFile = File.createTempFile("proxy_config", ".json")
        tmpFile.writeText(json)

        val result = RootCommand.exec(
            "cp ${tmpFile.absolutePath} $CONFIG_DIR/config.json",
            "chmod 600 $CONFIG_DIR/config.json"
        )
        tmpFile.delete()
        result.success
    }

    suspend fun reloadMagiskService(): Boolean {
        val result = RootCommand.sendMagiskCommand("RELOAD")
        return result == "OK"
    }

    suspend fun getMagiskServiceStatus(): String {
        return RootCommand.sendMagiskCommand("STATUS")
    }
}
