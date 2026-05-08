package com.tegufy.proxymanager.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.first
import com.tegufy.proxymanager.data.ProxyRepository
import com.tegufy.proxymanager.data.ProxyMode
import com.tegufy.proxymanager.data.GlobalConfig
import com.tegufy.proxymanager.root.IptablesManager
import javax.inject.Inject

/**
 * Intent/CLI API receiver.
 *
 * Usage via ADB:
 *   adb shell am broadcast -a com.tegufy.proxymanager.SET_GLOBAL_PROXY \
 *       --es host "1.2.3.4" --ei port 8080 --es type "HTTP"
 *
 *   adb shell am broadcast -a com.tegufy.proxymanager.CLEAR_GLOBAL_PROXY
 *
 *   adb shell am broadcast -a com.tegufy.proxymanager.SET_APP_PROXY \
 *       --es package "com.example.app" --el proxy_id 1
 *
 *   adb shell am broadcast -a com.tegufy.proxymanager.CLEAR_APP_PROXY \
 *       --es package "com.example.app"
 *
 *   adb shell am broadcast -a com.tegufy.proxymanager.TOGGLE_PROXY
 *
 *   adb shell am broadcast -a com.tegufy.proxymanager.RELOAD_CONFIG
 */
@AndroidEntryPoint
class IntentReceiver : BroadcastReceiver() {

    @Inject lateinit var repository: ProxyRepository
    @Inject lateinit var iptablesManager: IptablesManager

    private val scope = CoroutineScope(Dispatchers.IO)

    companion object {
        const val ACTION_SET_GLOBAL = "com.tegufy.proxymanager.SET_GLOBAL_PROXY"
        const val ACTION_CLEAR_GLOBAL = "com.tegufy.proxymanager.CLEAR_GLOBAL_PROXY"
        const val ACTION_SET_APP = "com.tegufy.proxymanager.SET_APP_PROXY"
        const val ACTION_CLEAR_APP = "com.tegufy.proxymanager.CLEAR_APP_PROXY"
        const val ACTION_TOGGLE = "com.tegufy.proxymanager.TOGGLE_PROXY"
        const val ACTION_GET_STATUS = "com.tegufy.proxymanager.GET_STATUS"
        const val ACTION_RELOAD = "com.tegufy.proxymanager.RELOAD_CONFIG"

        // Extras
        const val EXTRA_HOST = "host"
        const val EXTRA_PORT = "port"
        const val EXTRA_TYPE = "type"
        const val EXTRA_PACKAGE = "package"
        const val EXTRA_PROXY_ID = "proxy_id"
        const val EXTRA_MODE = "mode"
    }

    override fun onReceive(context: Context, intent: Intent) {
        Log.d("IntentReceiver", "Received: ${intent.action}")

        val pendingResult = goAsync()

        scope.launch {
            try {
                when (intent.action) {
                    ACTION_SET_GLOBAL -> handleSetGlobal(intent)
                    ACTION_CLEAR_GLOBAL -> handleClearGlobal()
                    ACTION_SET_APP -> handleSetApp(intent)
                    ACTION_CLEAR_APP -> handleClearApp(intent)
                    ACTION_TOGGLE -> handleToggle()
                    ACTION_RELOAD -> handleReload()
                    ACTION_GET_STATUS -> handleGetStatus()
                }
            } finally {
                pendingResult.finish()
            }
        }
    }

    private suspend fun handleSetGlobal(intent: Intent) {
        val host = intent.getStringExtra(EXTRA_HOST) ?: return
        val port = intent.getIntExtra(EXTRA_PORT, -1).takeIf { it > 0 } ?: return
        val mode = intent.getStringExtra(EXTRA_MODE)?.let {
            runCatching { ProxyMode.valueOf(it.uppercase()) }.getOrNull()
        } ?: ProxyMode.SYSTEM

        // Add or find proxy
        val proxyId = repository.addProxy(
            com.tegufy.proxymanager.data.ProxyEntity(
                name = "CLI $host:$port",
                host = host,
                port = port
            )
        )

        val config = GlobalConfig(enabled = true, mode = mode, globalProxyId = proxyId)
        repository.saveGlobalConfig(config)

        when (mode) {
            ProxyMode.SYSTEM -> iptablesManager.setSystemProxy(host, port)
            ProxyMode.TPROXY -> iptablesManager.setupTProxy(config.tproxyPort)
            else -> {}
        }

        iptablesManager.reloadMagiskService()
        Log.d("IntentReceiver", "Global proxy set: $host:$port mode=$mode")
    }

    private suspend fun handleClearGlobal() {
        val config = GlobalConfig(enabled = false, mode = ProxyMode.DISABLED)
        repository.saveGlobalConfig(config)
        iptablesManager.clearSystemProxy()
        iptablesManager.teardownTProxy()
        iptablesManager.reloadMagiskService()
    }

    private suspend fun handleSetApp(intent: Intent) {
        val pkg = intent.getStringExtra(EXTRA_PACKAGE) ?: return
        val proxyId = intent.getLongExtra(EXTRA_PROXY_ID, -1L).takeIf { it > 0 } ?: return

        val proxy = repository.getProxy(proxyId) ?: return
        repository.setAppProxy(pkg, proxyId, pkg, -1)
        iptablesManager.reloadMagiskService()
        Log.d("IntentReceiver", "App proxy set: $pkg → ${proxy.host}:${proxy.port}")
    }

    private suspend fun handleClearApp(intent: Intent) {
        val pkg = intent.getStringExtra(EXTRA_PACKAGE) ?: return
        repository.removeAppProxy(pkg)
        iptablesManager.reloadMagiskService()
    }

    private suspend fun handleToggle() {
        val config = withTimeoutOrNull(3_000) { repository.globalConfig.first() } ?: return
        val newConfig = config.copy(enabled = !config.enabled)
        repository.saveGlobalConfig(newConfig)
        if (!newConfig.enabled) {
            iptablesManager.clearSystemProxy()
            iptablesManager.teardownTProxy()
        }
        iptablesManager.reloadMagiskService()
    }

    private suspend fun handleReload() {
        iptablesManager.reloadMagiskService()
    }

    private suspend fun handleGetStatus() {
        val status = iptablesManager.getMagiskServiceStatus()
        Log.d("IntentReceiver", "Status: $status")
    }
}
