package com.tegufy.proxymanager.data

import android.content.Context
import androidx.datastore.preferences.core.*
import androidx.datastore.preferences.preferencesDataStore
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

private val Context.dataStore by preferencesDataStore("proxy_settings")

data class GlobalConfig(
    val enabled: Boolean = false,
    val mode: ProxyMode = ProxyMode.DISABLED,
    val globalProxyId: Long? = null,
    val tproxyPort: Int = 8118
)

enum class ProxyMode { DISABLED, SYSTEM, TPROXY, PER_APP }

@Singleton
class ProxyRepository @Inject constructor(
    @ApplicationContext private val context: Context,
    private val proxyDao: ProxyDao,
    private val appProxyDao: AppProxyDao
) {
    private val gson = Gson()

    companion object {
        val KEY_ENABLED = booleanPreferencesKey("enabled")
        val KEY_MODE = stringPreferencesKey("mode")
        val KEY_GLOBAL_PROXY_ID = longPreferencesKey("global_proxy_id")
        val KEY_TPROXY_PORT = intPreferencesKey("tproxy_port")
    }

    // ── Proxy CRUD ──────────────────────────────────────────────────────────

    val allProxies: Flow<List<ProxyEntity>> = proxyDao.getAllProxies()

    suspend fun addProxy(proxy: ProxyEntity): Long = proxyDao.insertProxy(proxy)

    suspend fun updateProxy(proxy: ProxyEntity) = proxyDao.updateProxy(proxy)

    suspend fun deleteProxy(proxy: ProxyEntity) = proxyDao.deleteProxy(proxy)

    suspend fun getProxy(id: Long): ProxyEntity? = proxyDao.getProxyById(id)

    suspend fun setActiveProxy(id: Long) {
        proxyDao.clearActiveProxy()
        proxyDao.setActiveProxy(id)
    }

    suspend fun updateTestResult(id: Long, latencyMs: Int) {
        proxyDao.updateTestResult(id, System.currentTimeMillis(), latencyMs)
    }

    // ── App assignments ─────────────────────────────────────────────────────

    val allAssignments: Flow<List<AppProxyAssignment>> = appProxyDao.getAllAssignments()

    suspend fun setAppProxy(pkg: String, proxyId: Long, appName: String, uid: Int) {
        appProxyDao.setAssignment(
            AppProxyAssignment(
                packageName = pkg,
                proxyId = proxyId,
                enabled = true,
                appName = appName,
                uid = uid
            )
        )
    }

    suspend fun removeAppProxy(pkg: String) = appProxyDao.removeAssignment(pkg)

    suspend fun getEnabledAssignments(): List<AppProxyAssignment> =
        appProxyDao.getEnabledAssignments()

    // ── Global config ───────────────────────────────────────────────────────

    val globalConfig: Flow<GlobalConfig> = context.dataStore.data.map { prefs ->
        GlobalConfig(
            enabled = prefs[KEY_ENABLED] ?: false,
            mode = ProxyMode.valueOf(prefs[KEY_MODE] ?: ProxyMode.DISABLED.name),
            globalProxyId = prefs[KEY_GLOBAL_PROXY_ID],
            tproxyPort = prefs[KEY_TPROXY_PORT] ?: 8118
        )
    }

    suspend fun saveGlobalConfig(config: GlobalConfig) {
        context.dataStore.edit { prefs ->
            prefs[KEY_ENABLED] = config.enabled
            prefs[KEY_MODE] = config.mode.name
            config.globalProxyId?.let { prefs[KEY_GLOBAL_PROXY_ID] = it }
            prefs[KEY_TPROXY_PORT] = config.tproxyPort
        }
    }

    // ── Shared config file (for Magisk service) ──────────────────────────────

    fun writeSharedConfig(config: GlobalConfig, proxies: List<ProxyEntity>, assignments: List<AppProxyAssignment>) {
        val configDir = java.io.File("/data/local/proxy-manager")
        if (!configDir.exists()) return

        val globalProxy = proxies.find { it.id == config.globalProxyId }
        val appProxies = assignments.associate { assignment ->
            val proxy = proxies.find { it.id == assignment.proxyId }
            assignment.packageName to mapOf(
                "host" to (proxy?.host ?: ""),
                "port" to (proxy?.port ?: 0),
                "type" to (proxy?.type?.name ?: "HTTP"),
                "uid" to assignment.uid
            )
        }

        val json = gson.toJson(mapOf(
            "enabled" to config.enabled,
            "mode" to config.mode.name.lowercase(),
            "global_proxy" to globalProxy?.let { "${it.host}:${it.port}" },
            "tproxy_port" to config.tproxyPort,
            "app_proxies" to appProxies
        ))

        try {
            java.io.File(configDir, "config.json").writeText(json)
        } catch (e: Exception) {
            // Needs root write permission - handled via RootCommand
        }
    }
}
