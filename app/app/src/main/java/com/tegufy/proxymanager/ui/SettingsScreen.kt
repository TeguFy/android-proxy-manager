package com.tegufy.proxymanager.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import com.tegufy.proxymanager.viewmodel.ProxyViewModel

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(viewModel: ProxyViewModel, onBack: () -> Unit) {
    val state by viewModel.uiState.collectAsState()
    val clipboard = LocalClipboardManager.current

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Settings") },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.Default.ArrowBack, "Back") }
                }
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(16.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            // System status
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text("System Status", style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.primary)
                    Spacer(Modifier.height(8.dp))
                    StatusRow("Root Access", state.isRootAvailable)
                    StatusRow("Magisk Module", state.isMagiskServiceRunning)
                    StatusRow("LSPosed Active", false) // TODO: detect
                }
            }

            // TProxy port
            var tproxyPort by remember { mutableStateOf(state.globalConfig.tproxyPort.toString()) }
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text("TProxy Settings", style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.primary)
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(
                        value = tproxyPort,
                        onValueChange = { tproxyPort = it },
                        label = { Text("TProxy Listen Port") },
                        supportingText = { Text("Local port for transparent proxy (default: 8118)") },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }

            // CLI Reference
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text("CLI / Intent API", style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.primary)
                    Spacer(Modifier.height(8.dp))

                    val commands = listOf(
                        "Set global proxy" to "adb shell am broadcast -a com.tegufy.proxymanager.SET_GLOBAL_PROXY --es host \"1.2.3.4\" --ei port 8080",
                        "Clear global proxy" to "adb shell am broadcast -a com.tegufy.proxymanager.CLEAR_GLOBAL_PROXY",
                        "Set app proxy" to "adb shell am broadcast -a com.tegufy.proxymanager.SET_APP_PROXY --es package \"com.example\" --el proxy_id 1",
                        "Clear app proxy" to "adb shell am broadcast -a com.tegufy.proxymanager.CLEAR_APP_PROXY --es package \"com.example\"",
                        "Toggle proxy" to "adb shell am broadcast -a com.tegufy.proxymanager.TOGGLE_PROXY",
                        "Reload config" to "adb shell am broadcast -a com.tegufy.proxymanager.RELOAD_CONFIG"
                    )

                    commands.forEach { (label, cmd) ->
                        Column(modifier = Modifier.padding(vertical = 4.dp)) {
                            Text(label, style = MaterialTheme.typography.labelMedium)
                            Row(modifier = Modifier.fillMaxWidth()) {
                                Text(
                                    cmd,
                                    style = MaterialTheme.typography.bodySmall,
                                    modifier = Modifier.weight(1f),
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                IconButton(
                                    onClick = { clipboard.setText(AnnotatedString(cmd)) },
                                    modifier = Modifier.size(24.dp)
                                ) {
                                    Icon(Icons.Default.ContentCopy, "Copy",
                                        modifier = Modifier.size(16.dp))
                                }
                            }
                            HorizontalDivider(modifier = Modifier.padding(top = 4.dp))
                        }
                    }
                }
            }

            // LSPosed scope info
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text("LSPosed Setup", style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.primary)
                    Spacer(Modifier.height(8.dp))
                    Text(
                        "1. Install this APK\n" +
                        "2. Open LSPosed Manager\n" +
                        "3. Enable 'Proxy Manager' module\n" +
                        "4. Select target apps in scope\n" +
                        "5. Reboot or force-stop target apps\n\n" +
                        "The module hooks OkHttp, HttpURLConnection, and ProxySelector " +
                        "to redirect traffic through configured proxies.",
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            }
        }
    }
}

@Composable
fun StatusRow(label: String, ok: Boolean) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(label, style = MaterialTheme.typography.bodyMedium)
        Text(
            if (ok) "✓ OK" else "✗ Not available",
            style = MaterialTheme.typography.bodySmall,
            color = if (ok) androidx.compose.ui.graphics.Color(0xFF4CAF50)
            else androidx.compose.ui.graphics.Color(0xFFF44336)
        )
    }
}
