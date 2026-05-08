package com.tegufy.proxymanager.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.dp
import com.tegufy.proxymanager.data.AppProxyAssignment
import com.tegufy.proxymanager.viewmodel.InstalledApp
import com.tegufy.proxymanager.viewmodel.ProxyViewModel

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppProxyScreen(viewModel: ProxyViewModel, onBack: () -> Unit) {
    val state by viewModel.uiState.collectAsState()
    var searchQuery by remember { mutableStateOf("") }
    var showSystemApps by remember { mutableStateOf(false) }
    var selectedApp by remember { mutableStateOf<InstalledApp?>(null) }

    val filteredApps = state.installedApps
        .filter { app ->
            (showSystemApps || !app.isSystem) &&
            (searchQuery.isEmpty() ||
             app.appName.contains(searchQuery, ignoreCase = true) ||
             app.packageName.contains(searchQuery, ignoreCase = true))
        }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Per-App Proxy") },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.Default.ArrowBack, "Back") }
                },
                actions = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("System", style = MaterialTheme.typography.labelSmall)
                        Switch(
                            checked = showSystemApps,
                            onCheckedChange = { showSystemApps = it },
                            modifier = Modifier.scale(0.7f)
                        )
                    }
                }
            )
        }
    ) { padding ->
        Column(modifier = Modifier.fillMaxSize().padding(padding)) {
            // Search bar
            OutlinedTextField(
                value = searchQuery,
                onValueChange = { searchQuery = it },
                placeholder = { Text("Search apps...") },
                leadingIcon = { Icon(Icons.Default.Search, null) },
                trailingIcon = {
                    if (searchQuery.isNotEmpty()) {
                        IconButton(onClick = { searchQuery = "" }) {
                            Icon(Icons.Default.Clear, null)
                        }
                    }
                },
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                singleLine = true
            )

            // Assigned apps section
            val assignedPkgs = state.assignments.map { it.packageName }.toSet()
            val assignedApps = filteredApps.filter { it.packageName in assignedPkgs }

            if (assignedApps.isNotEmpty()) {
                Text(
                    "  Assigned (${assignedApps.size})",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)
                )
            }

            LazyColumn {
                // Assigned apps first
                items(assignedApps, key = { "assigned_${it.packageName}" }) { app ->
                    val assignment = state.assignments.find { it.packageName == app.packageName }
                    val proxy = state.proxies.find { it.id == assignment?.proxyId }
                    AppProxyItem(
                        app = app,
                        assignment = assignment,
                        proxyName = proxy?.let { "${it.name} (${it.host}:${it.port})" },
                        proxies = state.proxies,
                        onAssign = { proxyId -> viewModel.setAppProxy(app.packageName, proxyId) },
                        onRemove = { viewModel.removeAppProxy(app.packageName) }
                    )
                }

                // Divider
                if (assignedApps.isNotEmpty()) {
                    item {
                        HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))
                        Text(
                            "  All Apps",
                            style = MaterialTheme.typography.labelMedium,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)
                        )
                    }
                }

                // Unassigned apps
                items(
                    filteredApps.filter { it.packageName !in assignedPkgs },
                    key = { it.packageName }
                ) { app ->
                    AppProxyItem(
                        app = app,
                        assignment = null,
                        proxyName = null,
                        proxies = state.proxies,
                        onAssign = { proxyId -> viewModel.setAppProxy(app.packageName, proxyId) },
                        onRemove = { viewModel.removeAppProxy(app.packageName) }
                    )
                }
            }
        }
    }
}

@Composable
fun AppProxyItem(
    app: InstalledApp,
    assignment: AppProxyAssignment?,
    proxyName: String?,
    proxies: List<com.tegufy.proxymanager.data.ProxyEntity>,
    onAssign: (Long) -> Unit,
    onRemove: () -> Unit
) {
    var showProxyPicker by remember { mutableStateOf(false) }
    val isAssigned = assignment != null

    ListItem(
        headlineContent = { Text(app.appName) },
        supportingContent = {
            Text(
                if (isAssigned) "→ $proxyName" else app.packageName,
                style = MaterialTheme.typography.bodySmall,
                color = if (isAssigned) MaterialTheme.colorScheme.primary
                else MaterialTheme.colorScheme.onSurfaceVariant
            )
        },
        leadingContent = {
            Icon(
                if (isAssigned) Icons.Default.VpnKey else Icons.Default.Apps,
                null,
                tint = if (isAssigned) MaterialTheme.colorScheme.primary
                else MaterialTheme.colorScheme.onSurfaceVariant
            )
        },
        trailingContent = {
            Row {
                TextButton(onClick = { showProxyPicker = true }) {
                    Text(if (isAssigned) "Change" else "Assign")
                }
                if (isAssigned) {
                    IconButton(onClick = onRemove) {
                        Icon(Icons.Default.Close, "Remove", modifier = Modifier.size(18.dp))
                    }
                }
            }
        }
    )

    if (showProxyPicker) {
        ProxyPickerDialog(
            proxies = proxies,
            onSelect = { proxyId ->
                onAssign(proxyId)
                showProxyPicker = false
            },
            onDismiss = { showProxyPicker = false }
        )
    }
}

@Composable
fun ProxyPickerDialog(
    proxies: List<com.tegufy.proxymanager.data.ProxyEntity>,
    onSelect: (Long) -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Select Proxy") },
        text = {
            if (proxies.isEmpty()) {
                Text("No proxies available. Add a proxy first.")
            } else {
                LazyColumn {
                    items(proxies) { proxy ->
                        ListItem(
                            headlineContent = { Text(proxy.name) },
                            supportingContent = { Text("${proxy.type.name} ${proxy.host}:${proxy.port}") },
                            modifier = androidx.compose.ui.Modifier.clickable { onSelect(proxy.id) }
                        )
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

// Extension for scale modifier
fun Modifier.scale(scale: Float) = this.then(
    layout { measurable, constraints ->
        val placeable = measurable.measure(constraints)
        layout(
            (placeable.width * scale).toInt(),
            (placeable.height * scale).toInt()
        ) {
            placeable.placeRelative(
                -((placeable.width * (1 - scale)) / 2).toInt(),
                -((placeable.height * (1 - scale)) / 2).toInt()
            )
        }
    }
)
