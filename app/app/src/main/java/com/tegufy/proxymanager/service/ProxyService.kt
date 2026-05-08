package com.tegufy.proxymanager.service

import android.app.*
import android.content.Intent
import android.os.IBinder
import androidx.core.app.NotificationCompat
import com.tegufy.proxymanager.MainActivity
import com.tegufy.proxymanager.R
import com.tegufy.proxymanager.data.GlobalConfig
import com.tegufy.proxymanager.data.ProxyMode
import com.tegufy.proxymanager.data.ProxyRepository
import com.tegufy.proxymanager.root.IptablesManager
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import javax.inject.Inject

@AndroidEntryPoint
class ProxyService : Service() {

    @Inject lateinit var repository: ProxyRepository
    @Inject lateinit var iptablesManager: IptablesManager

    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private var tproxyForwarder: TProxyForwarder? = null

    companion object {
        const val CHANNEL_ID = "proxy_service"
        const val NOTIF_ID = 1001
        const val ACTION_STOP = "com.tegufy.proxymanager.STOP_SERVICE"
        const val ACTION_APPLY = "com.tegufy.proxymanager.APPLY_CONFIG"
    }

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                scope.launch { disableProxy() }
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_APPLY -> {
                scope.launch { applyCurrentConfig() }
            }
            else -> {
                startForeground(NOTIF_ID, buildNotification("Proxy Manager running"))
                scope.launch { applyCurrentConfig() }
            }
        }
        return START_STICKY
    }

    private suspend fun applyCurrentConfig() {
        val config = repository.globalConfig.first()
        val proxies = repository.allProxies.first()
        val assignments = repository.getEnabledAssignments()
        val globalProxy = proxies.find { it.id == config.globalProxyId }

        // Write shared config file
        iptablesManager.writeConfig(config, globalProxy, assignments, proxies)

        if (config.enabled) {
            when (config.mode) {
                ProxyMode.SYSTEM -> {
                    // Start local forwarder that adds auth, then point system proxy at it
                    startForwarder(config.tproxyPort, globalProxy)
                    iptablesManager.setSystemProxy("127.0.0.1", config.tproxyPort)
                }
                ProxyMode.TPROXY -> {
                    iptablesManager.setupTProxy(config.tproxyPort)
                    startForwarder(config.tproxyPort, globalProxy)
                }
                ProxyMode.PER_APP -> {
                    assignments.forEach { assignment ->
                        if (assignment.uid > 0) {
                            iptablesManager.setupAppProxy(assignment.uid, config.tproxyPort)
                        }
                    }
                    startForwarder(config.tproxyPort, globalProxy)
                }
                ProxyMode.DISABLED -> disableProxy()
            }
            updateNotification("Active: ${config.mode.name} ${globalProxy?.let { "${it.host}:${it.port}" } ?: ""}")
        } else {
            disableProxy()
            updateNotification("Proxy disabled")
        }
    }

    private suspend fun disableProxy() {
        tproxyForwarder?.stop()
        tproxyForwarder = null
        iptablesManager.clearSystemProxy()
        iptablesManager.teardownTProxy()
    }

    private fun startForwarder(port: Int, proxy: com.tegufy.proxymanager.data.ProxyEntity?) {
        tproxyForwarder?.stop()
        tproxyForwarder = null
        if (proxy == null) return
        tproxyForwarder = TProxyForwarder(
            listenPort   = port,
            upstreamHost = proxy.host,
            upstreamPort = proxy.port,
            username     = proxy.username?.takeIf { it.isNotEmpty() },
            password     = proxy.password?.takeIf { it.isNotEmpty() },
            proxyType    = proxy.type.name,
        ).also { it.start() }
    }

    private fun createNotificationChannel() {
        val channel = NotificationChannel(
            CHANNEL_ID,
            "Proxy Manager",
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = "Proxy Manager service status"
        }
        getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
    }

    private fun buildNotification(text: String): Notification {
        val openIntent = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE
        )
        val stopIntent = PendingIntent.getService(
            this, 1,
            Intent(this, ProxyService::class.java).apply { action = ACTION_STOP },
            PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("Proxy Manager")
            .setContentText(text)
            .setSmallIcon(android.R.drawable.ic_menu_manage)
            .setContentIntent(openIntent)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Stop", stopIntent)
            .setOngoing(true)
            .build()
    }

    private fun updateNotification(text: String) {
        val nm = getSystemService(NotificationManager::class.java)
        nm.notify(NOTIF_ID, buildNotification(text))
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        tproxyForwarder?.stop()
        scope.cancel()
        super.onDestroy()
    }
}
