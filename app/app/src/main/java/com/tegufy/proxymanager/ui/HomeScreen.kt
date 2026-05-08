package com.tegufy.proxymanager.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.navigation.NavController
import com.tegufy.proxymanager.data.ProxyEntity
import com.tegufy.proxymanager.data.ProxyMode
import com.tegufy.proxymanager.viewmodel.ProxyViewModel

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(navController: NavController, viewModel: ProxyViewModel) {
    val state by viewModel.uiState.collectAsState()
    var showBulkAdd by remember { mutableStateOf(false) }

    // Snackbar for bulk add result
    val snackbarHostState = remember { SnackbarHostState() }
    LaunchedEffect(state.bulkAddCount) {
        state.bulkAddCount?.let { count ->
            snackbarHostState.showSnackbar("Added $count proxies")
        }
    }

    if (showBulkAdd) {
        BulkAddDialog(
            onDismiss = { showBulkAdd = false },
            onConfirm = { text ->
                viewModel.bulkAddProxies(text)
                showBulkAdd = false
            }
        )
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                title = { Text("Proxy Manager") },
                actions = {
                    IconButton(onClick = { showBulkAdd = true }) {
                        Icon(Icons.Default.PlaylistAdd, "Bulk Add")
                    }
                    IconButton(onClick = { navController.navigate(Screen.Settings.route) }) {
                        Icon(Icons.Default.Settings, "Settings")
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.primaryContainer
                )
            )
        },
        floatingActionButton = {
            FloatingActionButton(onClick = { navController.navigate(Screen.AddProxy.route()) }) {
                Icon(Icons.Default.Add, "Add Proxy")
            }
        }
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // Status card
            item {
                StatusCard(
                    isRootAvailable = state.isRootAvailable,
                    isMagiskRunning = state.isMagiskServiceRunning,
                    config = state.globalConfig,
                    onToggle = { viewModel.toggleProxy() }
                )
            }

            // Mode selector
            item {
                ModeSelector(
                    currentMode = state.globalConfig.mode,
                    onModeSelected = { viewModel.setProxyMode(it) }
                )
            }

            // Quick actions
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = { navController.navigate(Screen.AppList.route) },
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Default.Apps, null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Per-App")
                    }
                    OutlinedButton(
                        onClick = { viewModel.testAllProxies() },
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Default.Speed, null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Test All")
                    }
                }
            }

            // Proxy list header
            item {
                Text(
                    "Proxy List (${state.proxies.size})",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
            }

            if (state.proxies.isEmpty()) {
                item {
                    EmptyProxyHint { navController.navigate(Screen.AddProxy.route()) }
                }
            }

            items(state.proxies, key = { it.id }) { proxy ->
                ProxyCard(
                    proxy = proxy,
                    isActive = state.globalConfig.globalProxyId == proxy.id,
                    testResult = state.testResults[proxy.id],
                    onSetActive = { viewModel.setGlobalProxy(proxy.id, state.globalConfig.mode) },
                    onTest = { viewModel.testProxy(proxy) },
                    onEdit = { navController.navigate(Screen.AddProxy.route(proxy.id)) },
                    onDelete = { viewModel.deleteProxy(proxy) }
                )
            }
        }
    }
}

@Composable
fun StatusCard(
    isRootAvailable: Boolean,
    isMagiskRunning: Boolean,
    config: com.tegufy.proxymanager.data.GlobalConfig,
    onToggle: () -> Unit
) {
    val bgColor by animateColorAsState(
        if (config.enabled) MaterialTheme.colorScheme.primaryContainer
        else MaterialTheme.colorScheme.surfaceVariant,
        label = "status_bg"
    )

    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = bgColor)
    ) {
        Row(
            modifier = Modifier.padding(16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    if (config.enabled) "● Active" else "○ Inactive",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = if (config.enabled) MaterialTheme.colorScheme.primary
                    else MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    "Mode: ${config.mode.name}",
                    style = MaterialTheme.typography.bodySmall
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    StatusChip("Root", isRootAvailable)
                    StatusChip("Magisk", isMagiskRunning)
                }
            }
            Switch(checked = config.enabled, onCheckedChange = { onToggle() })
        }
    }
}

@Composable
fun StatusChip(label: String, ok: Boolean) {
    val color = if (ok) Color(0xFF4CAF50) else Color(0xFFF44336)
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Box(
            modifier = Modifier
                .size(8.dp)
                .clip(CircleShape)
                .background(color)
        )
        Text(label, style = MaterialTheme.typography.labelSmall)
    }
}

@Composable
fun ModeSelector(currentMode: ProxyMode, onModeSelected: (ProxyMode) -> Unit) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(12.dp)) {
            Text("Proxy Mode", style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary)
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ProxyMode.values().filter { it != ProxyMode.DISABLED }.forEach { mode ->
                    FilterChip(
                        selected = currentMode == mode,
                        onClick = { onModeSelected(mode) },
                        label = { Text(mode.name, style = MaterialTheme.typography.labelSmall) }
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ProxyCard(
    proxy: ProxyEntity,
    isActive: Boolean,
    testResult: com.tegufy.proxymanager.root.TestResult?,
    onSetActive: () -> Unit,
    onTest: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit
) {
    var showMenu by remember { mutableStateOf(false) }

    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = if (isActive) MaterialTheme.colorScheme.secondaryContainer
            else MaterialTheme.colorScheme.surface
        ),
        border = if (isActive) CardDefaults.outlinedCardBorder() else null
    ) {
        Row(
            modifier = Modifier.padding(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            // Latency indicator
            LatencyBadge(proxy.lastLatencyMs)
            Spacer(Modifier.width(12.dp))

            Column(modifier = Modifier.weight(1f)) {
                Text(proxy.name, fontWeight = FontWeight.SemiBold)
                Text(
                    "${proxy.type.name}  ${proxy.host}:${proxy.port}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                testResult?.let {
                    Text(
                        if (it.success) "✓ ${it.latencyMs}ms${it.externalIp?.let { ip -> "  IP: $ip" } ?: ""}"
                        else "✗ ${it.error}",
                        style = MaterialTheme.typography.labelSmall,
                        color = if (it.success) Color(0xFF4CAF50) else Color(0xFFF44336)
                    )
                }
            }

            // Actions
            IconButton(onClick = onTest) {
                Icon(Icons.Default.Speed, "Test", modifier = Modifier.size(20.dp))
            }
            if (!isActive) {
                IconButton(onClick = onSetActive) {
                    Icon(Icons.Default.CheckCircle, "Set Active", modifier = Modifier.size(20.dp))
                }
            }
            Box {
                IconButton(onClick = { showMenu = true }) {
                    Icon(Icons.Default.MoreVert, "More")
                }
                DropdownMenu(expanded = showMenu, onDismissRequest = { showMenu = false }) {
                    DropdownMenuItem(
                        text = { Text("Edit") },
                        leadingIcon = { Icon(Icons.Default.Edit, null) },
                        onClick = { showMenu = false; onEdit() }
                    )
                    DropdownMenuItem(
                        text = { Text("Delete") },
                        leadingIcon = { Icon(Icons.Default.Delete, null) },
                        onClick = { showMenu = false; onDelete() }
                    )
                }
            }
        }
    }
}

@Composable
fun LatencyBadge(latencyMs: Int) {
    val (color, text) = when {
        latencyMs < 0 -> Color.Gray to "?"
        latencyMs < 200 -> Color(0xFF4CAF50) to "${latencyMs}ms"
        latencyMs < 500 -> Color(0xFFFF9800) to "${latencyMs}ms"
        else -> Color(0xFFF44336) to "${latencyMs}ms"
    }
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(4.dp))
            .background(color.copy(alpha = 0.15f))
            .padding(horizontal = 6.dp, vertical = 2.dp)
    ) {
        Text(text, style = MaterialTheme.typography.labelSmall, color = color)
    }
}

@Composable
fun EmptyProxyHint(onAdd: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Icon(
            Icons.Default.VpnKey,
            contentDescription = null,
            modifier = Modifier.size(64.dp),
            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f)
        )
        Spacer(Modifier.height(16.dp))
        Text("No proxies yet", style = MaterialTheme.typography.titleMedium)
        Text("Tap + to add your first proxy", style = MaterialTheme.typography.bodySmall)
        Spacer(Modifier.height(16.dp))
        Button(onClick = onAdd) { Text("Add Proxy") }
    }
}

@Composable
fun BulkAddDialog(onDismiss: () -> Unit, onConfirm: (String) -> Unit) {
    var text by remember { mutableStateOf("") }
    val lineCount = text.lines().count { it.trim().isNotEmpty() }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Bulk Add Proxies") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "One proxy per line. Supported formats:\n" +
                    "  host:port\n" +
                    "  host:port:user:pass\n" +
                    "  host:port:user:pass:TYPE",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 160.dp, max = 320.dp),
                    placeholder = { Text("gw-resi-gb.example.com:31157:user:pass") },
                    label = { Text("Proxy list ($lineCount entries)") },
                    maxLines = 20,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri)
                )
            }
        },
        confirmButton = {
            Button(
                onClick = { onConfirm(text) },
                enabled = lineCount > 0
            ) {
                Icon(Icons.Default.PlaylistAdd, null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(4.dp))
                Text("Add $lineCount")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}
