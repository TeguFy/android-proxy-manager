package com.tegufy.proxymanager.viewmodel

import android.app.Application
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.tegufy.proxymanager.data.*
import com.tegufy.proxymanager.root.IpChecker
import com.tegufy.proxymanager.root.IpCheckResult
import com.tegufy.proxymanager.root.IptablesManager
import com.tegufy.proxymanager.root.ProxyTester
import com.tegufy.proxymanager.root.RootCommand
import com.tegufy.proxymanager.root.TestResult
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import javax.inject.Inject

data class InstalledApp(
    val packageName: String,
    val appName: String,
    val uid: Int,
    val isSystem: Boolean
)

data class UiState(
    val proxies: List<ProxyEntity> = emptyList(),
    val assignments: List<AppProxyAssignment> = emptyList(),
    val globalConfig: GlobalConfig = GlobalConfig(),
    val installedApps: List<InstalledApp> = emptyList(),
    val isRootAvailable: Boolean = false,
    val isMagiskServiceRunning: Boolean = false,
    val testResults: Map<Long, TestResult> = emptyMap(),
    val ipCheckResult: IpCheckResult? = null,
    val bulkAddCount: Int? = null,
    val isLoading: Boolean = false,
    val error: String? = null
)

@HiltViewModel
class ProxyViewModel @Inject constructor(
    application: Application,
    private val repository: ProxyRepository,
    private val iptablesManager: IptablesManager,
    private val proxyTester: ProxyTester,
    private val ipChecker: IpChecker
) : AndroidViewModel(application) {

    private val _uiState = MutableStateFlow(UiState())
    val uiState: StateFlow<UiState> = _uiState.asStateFlow()

    init {
        viewModelScope.launch {
            combine(
                repository.allProxies,
                repository.allAssignments,
                repository.globalConfig
            ) { proxies, assignments, config ->
                _uiState.update { it.copy(proxies = proxies, assignments = assignments, globalConfig = config) }
            }.collect()
        }

        viewModelScope.launch {
            val rootOk = RootCommand.isRootAvailable()
            val magiskOk = if (rootOk) iptablesManager.getMagiskServiceStatus() == "RUNNING" else false
            _uiState.update { it.copy(isRootAvailable = rootOk, isMagiskServiceRunning = magiskOk) }
        }

        loadInstalledApps()
    }

    // ── Proxy CRUD ──────────────────────────────────────────────────────────

    fun addProxy(name: String, host: String, port: Int, type: ProxyType,
                 username: String? = null, password: String? = null) {
        viewModelScope.launch {
            repository.addProxy(ProxyEntity(
                name = name, host = host, port = port, type = type,
                username = username?.ifEmpty { null },
                password = password?.ifEmpty { null }
            ))
        }
    }

    /**
     * Parse and bulk-insert proxies from plain text.
     * Supported formats (one per line):
     *   host:port
     *   host:port:user:pass
     *   host:port:user:pass:TYPE  (HTTP/HTTPS/SOCKS5)
     * Returns count of successfully parsed entries.
     */
    fun bulkAddProxies(text: String): Int {
        val entries = text.lines()
            .map { it.trim() }
            .filter { it.isNotEmpty() && !it.startsWith("#") }
        var count = 0
        viewModelScope.launch {
            for (line in entries) {
                val parts = line.split(":")
                if (parts.size < 2) continue
                val host = parts[0].trim()
                val port = parts[1].trim().toIntOrNull() ?: continue
                val user = parts.getOrNull(2)?.trim()?.ifEmpty { null }
                val pass = parts.getOrNull(3)?.trim()?.ifEmpty { null }
                val typeStr = parts.getOrNull(4)?.trim()?.uppercase()
                val type = runCatching { ProxyType.valueOf(typeStr ?: "HTTP") }.getOrDefault(ProxyType.HTTP)
                val name = if (user != null) "$host:$port" else "$host:$port"
                repository.addProxy(ProxyEntity(
                    name = name, host = host, port = port, type = type,
                    username = user, password = pass
                ))
                count++
            }
            _uiState.update { it.copy(bulkAddCount = count) }
        }
        return entries.size // optimistic count for UI feedback
    }

    fun deleteProxy(proxy: ProxyEntity) {
        viewModelScope.launch { repository.deleteProxy(proxy) }
    }

    fun updateProxy(proxy: ProxyEntity) {
        viewModelScope.launch { repository.updateProxy(proxy) }
    }

    // ── Testing ─────────────────────────────────────────────────────────────

    fun testProxy(proxy: ProxyEntity) {
        viewModelScope.launch {
            _uiState.update { it.copy(testResults = it.testResults + (proxy.id to TestResult(false, -1))) }
            val result = proxyTester.testProxy(proxy)
            repository.updateTestResult(proxy.id, if (result.success) result.latencyMs else -2)
            _uiState.update { it.copy(testResults = it.testResults + (proxy.id to result)) }
        }
    }

    fun testAllProxies() {
        viewModelScope.launch {
            _uiState.value.proxies.forEach { proxy ->
                launch { testProxy(proxy) }
            }
        }
    }

    /** Check external IP directly vs via the given proxy to verify routing. */
    fun checkIp(proxy: ProxyEntity) {
        viewModelScope.launch {
            val proxyType = when (proxy.type) {
                ProxyType.SOCKS4, ProxyType.SOCKS5 -> java.net.Proxy.Type.SOCKS
                else -> java.net.Proxy.Type.HTTP
            }
            val result = ipChecker.check(proxy.host, proxy.port, proxyType)
            _uiState.update { it.copy(ipCheckResult = result) }
        }
    }

    // ── Global config ───────────────────────────────────────────────────────

    fun setGlobalProxy(proxyId: Long, mode: ProxyMode) {
        viewModelScope.launch {
            val config = _uiState.value.globalConfig.copy(
                enabled = true,
                mode = mode,
                globalProxyId = proxyId
            )
            repository.saveGlobalConfig(config)
            applyConfig(config)
        }
    }

    fun toggleProxy() {
        viewModelScope.launch {
            val current = _uiState.value.globalConfig
            val newConfig = current.copy(enabled = !current.enabled)
            repository.saveGlobalConfig(newConfig)
            applyConfig(newConfig)
        }
    }

    fun setProxyMode(mode: ProxyMode) {
        viewModelScope.launch {
            val config = _uiState.value.globalConfig.copy(mode = mode)
            repository.saveGlobalConfig(config)
            applyConfig(config)
        }
    }

    private suspend fun applyConfig(config: GlobalConfig) {
        val proxies = _uiState.value.proxies
        val assignments = repository.getEnabledAssignments()
        val globalProxy = proxies.find { it.id == config.globalProxyId }

        iptablesManager.writeConfig(config, globalProxy, assignments, proxies)

        if (config.enabled) {
            when (config.mode) {
                ProxyMode.SYSTEM -> globalProxy?.let { iptablesManager.setSystemProxy(it.host, it.port) }
                ProxyMode.TPROXY -> iptablesManager.setupTProxy(config.tproxyPort)
                ProxyMode.PER_APP -> {
                    assignments.forEach { a ->
                        if (a.uid > 0) iptablesManager.setupAppProxy(a.uid, config.tproxyPort)
                    }
                }
                ProxyMode.DISABLED -> {
                    iptablesManager.clearSystemProxy()
                    iptablesManager.teardownTProxy()
                    assignments.forEach { a ->
                        if (a.uid > 0) iptablesManager.teardownAppProxy(a.uid)
                    }
                }
            }
        } else {
            iptablesManager.clearSystemProxy()
            iptablesManager.teardownTProxy()
            assignments.forEach { a ->
                if (a.uid > 0) iptablesManager.teardownAppProxy(a.uid)
            }
        }

        iptablesManager.reloadMagiskService()
    }

    // ── Per-app proxy ───────────────────────────────────────────────────────

    fun setAppProxy(pkg: String, proxyId: Long) {
        viewModelScope.launch {
            val app = _uiState.value.installedApps.find { it.packageName == pkg }
            repository.setAppProxy(pkg, proxyId, app?.appName ?: pkg, app?.uid ?: -1)

            if (app?.uid != null && app.uid > 0) {
                val config = _uiState.value.globalConfig
                iptablesManager.setupAppProxy(app.uid, config.tproxyPort)
            }
            iptablesManager.reloadMagiskService()
        }
    }

    fun removeAppProxy(pkg: String) {
        viewModelScope.launch {
            val app = _uiState.value.installedApps.find { it.packageName == pkg }
            repository.removeAppProxy(pkg)
            if (app?.uid != null && app.uid > 0) {
                iptablesManager.teardownAppProxy(app.uid)
            }
            iptablesManager.reloadMagiskService()
        }
    }

    // ── Installed apps ──────────────────────────────────────────────────────

    private fun loadInstalledApps() {
        viewModelScope.launch {
            val pm = getApplication<Application>().packageManager
            val apps = pm.getInstalledApplications(PackageManager.GET_META_DATA)
                .filter { it.packageName != "com.tegufy.proxymanager" }
                .map { info ->
                    InstalledApp(
                        packageName = info.packageName,
                        appName = pm.getApplicationLabel(info).toString(),
                        uid = info.uid,
                        isSystem = (info.flags and ApplicationInfo.FLAG_SYSTEM) != 0
                    )
                }
                .sortedBy { it.appName }
            _uiState.update { it.copy(installedApps = apps) }
        }
    }
}
