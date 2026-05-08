package com.tegufy.proxymanager.xposed

import de.robv.android.xposed.IXposedHookLoadPackage
import de.robv.android.xposed.XC_MethodHook
import de.robv.android.xposed.XposedBridge
import de.robv.android.xposed.XposedHelpers
import de.robv.android.xposed.callbacks.XC_LoadPackage
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import java.io.File
import java.net.InetSocketAddress
import java.net.Proxy

/**
 * LSPosed entry point.
 * Registered in assets/xposed_init.
 *
 * Hooks proxy resolution for targeted apps based on config in
 * /data/local/proxy-manager/config.json
 */
class XposedInit : IXposedHookLoadPackage {

    private val gson = Gson()
    private val CONFIG_PATH = "/data/local/proxy-manager/config.json"

    override fun handleLoadPackage(lpparam: XC_LoadPackage.LoadPackageParam) {
        val pkg = lpparam.packageName

        // Skip system and our own app
        if (pkg == "com.tegufy.proxymanager" || pkg == "android") return

        val config = loadConfig() ?: return
        if (!config.enabled) return

        val proxyConfig = when (config.mode) {
            "per_app" -> config.appProxies[pkg] ?: return
            "global" -> config.globalProxy?.let { parseProxy(it) } ?: return
            else -> return
        }

        XposedBridge.log("ProxyManager: hooking $pkg → ${proxyConfig.host}:${proxyConfig.port}")

        hookJavaNetProxy(lpparam, proxyConfig)
        hookOkHttp(lpparam, proxyConfig)
        hookWebView(lpparam, proxyConfig)
    }

    // ── Hook java.net.ProxySelector ──────────────────────────────────────────

    private fun hookJavaNetProxy(lpparam: XC_LoadPackage.LoadPackageParam, cfg: ProxyConfig) {
        try {
            val proxySelector = object : java.net.ProxySelector() {
                private val proxy = Proxy(
                    if (cfg.type.startsWith("SOCKS")) Proxy.Type.SOCKS else Proxy.Type.HTTP,
                    InetSocketAddress(cfg.host, cfg.port)
                )

                override fun select(uri: java.net.URI?): List<Proxy> = listOf(proxy)
                override fun connectFailed(uri: java.net.URI?, sa: java.net.SocketAddress?, ioe: java.io.IOException?) {}
            }

            XposedHelpers.findAndHookMethod(
                "java.net.ProxySelector",
                lpparam.classLoader,
                "getDefault",
                object : XC_MethodHook() {
                    override fun afterHookedMethod(param: MethodHookParam) {
                        param.result = proxySelector
                    }
                }
            )
        } catch (e: Exception) {
            XposedBridge.log("ProxyManager: hookJavaNetProxy failed for ${lpparam.packageName}: ${e.message}")
        }
    }

    // ── Hook OkHttp3 ─────────────────────────────────────────────────────────

    private fun hookOkHttp(lpparam: XC_LoadPackage.LoadPackageParam, cfg: ProxyConfig) {
        val proxy = Proxy(
            if (cfg.type.startsWith("SOCKS")) Proxy.Type.SOCKS else Proxy.Type.HTTP,
            InetSocketAddress(cfg.host, cfg.port)
        )

        // Try both standard and shaded OkHttp3 package names
        val candidates = listOf(
            "okhttp3.OkHttpClient\$Builder",
            "com.squareup.okhttp3.OkHttpClient\$Builder",
            "com.android.okhttp.OkHttpClient"
        )

        for (className in candidates) {
            try {
                XposedHelpers.findAndHookMethod(
                    className,
                    lpparam.classLoader,
                    "build",
                    object : XC_MethodHook() {
                        override fun beforeHookedMethod(param: MethodHookParam) {
                            try {
                                XposedHelpers.callMethod(param.thisObject, "proxy", proxy)
                            } catch (_: Exception) {}
                        }
                    }
                )
                XposedBridge.log("ProxyManager: hooked OkHttp $className in ${lpparam.packageName}")
            } catch (_: Exception) {
                // Class not present in this app, try next
            }
        }
    }

    // ── Hook WebView ─────────────────────────────────────────────────────────

    private fun hookWebView(lpparam: XC_LoadPackage.LoadPackageParam, cfg: ProxyConfig) {
        try {
            // Set system properties for WebView proxy
            System.setProperty("http.proxyHost", cfg.host)
            System.setProperty("http.proxyPort", cfg.port.toString())
            System.setProperty("https.proxyHost", cfg.host)
            System.setProperty("https.proxyPort", cfg.port.toString())

            if (cfg.type.startsWith("SOCKS")) {
                System.setProperty("socksProxyHost", cfg.host)
                System.setProperty("socksProxyPort", cfg.port.toString())
            }
        } catch (e: Exception) {
            XposedBridge.log("ProxyManager: hookWebView failed: ${e.message}")
        }
    }

    // ── Config loading ────────────────────────────────────────────────────────

    private data class RawConfig(
        val enabled: Boolean = false,
        val mode: String = "disabled",
        val global_proxy: String? = null,
        val tproxy_port: Int = 8118,
        val app_proxies: Map<String, Map<String, Any>> = emptyMap()
    ) {
        val globalProxy get() = global_proxy
        val appProxies: Map<String, ProxyConfig> get() = app_proxies.mapValues { (_, v) ->
            ProxyConfig(
                host = v["host"] as? String ?: "",
                port = (v["port"] as? Double)?.toInt() ?: 8080,
                type = v["type"] as? String ?: "HTTP"
            )
        }
    }

    data class ProxyConfig(val host: String, val port: Int, val type: String = "HTTP")

    private fun parseProxy(hostPort: String): ProxyConfig? {
        val parts = hostPort.split(":")
        if (parts.size != 2) return null
        return ProxyConfig(parts[0], parts[1].toIntOrNull() ?: return null)
    }

    private fun loadConfig(): RawConfig? {
        return try {
            val json = File(CONFIG_PATH).readText()
            gson.fromJson(json, RawConfig::class.java)
        } catch (e: Exception) {
            null
        }
    }
}
