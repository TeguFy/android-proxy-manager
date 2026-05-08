package com.tegufy.proxymanager.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.tegufy.proxymanager.data.ProxyType
import com.tegufy.proxymanager.viewmodel.ProxyViewModel

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AddProxyScreen(
    editId: Long?,
    viewModel: ProxyViewModel,
    onBack: () -> Unit
) {
    val state by viewModel.uiState.collectAsState()
    val existingProxy = editId?.let { id -> state.proxies.find { it.id == id } }

    var name by remember { mutableStateOf(existingProxy?.name ?: "") }
    var host by remember { mutableStateOf(existingProxy?.host ?: "") }
    var port by remember { mutableStateOf(existingProxy?.port?.toString() ?: "") }
    var type by remember { mutableStateOf(existingProxy?.type ?: ProxyType.HTTP) }
    var username by remember { mutableStateOf(existingProxy?.username ?: "") }
    var password by remember { mutableStateOf(existingProxy?.password ?: "") }
    var showPassword by remember { mutableStateOf(false) }
    var showAuth by remember { mutableStateOf(!existingProxy?.username.isNullOrEmpty()) }

    var nameError by remember { mutableStateOf<String?>(null) }
    var hostError by remember { mutableStateOf<String?>(null) }
    var portError by remember { mutableStateOf<String?>(null) }

    fun validate(): Boolean {
        nameError = if (name.isBlank()) "Name required" else null
        hostError = if (host.isBlank()) "Host required" else null
        portError = port.toIntOrNull()?.let {
            if (it !in 1..65535) "Port must be 1-65535" else null
        } ?: "Invalid port"
        return nameError == null && hostError == null && portError == null
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(if (editId != null) "Edit Proxy" else "Add Proxy") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.Default.ArrowBack, "Back")
                    }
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
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            OutlinedTextField(
                value = name,
                onValueChange = { name = it; nameError = null },
                label = { Text("Name") },
                placeholder = { Text("e.g. My Proxy") },
                isError = nameError != null,
                supportingText = nameError?.let { { Text(it) } },
                modifier = Modifier.fillMaxWidth()
            )

            // Proxy type selector
            Text("Type", style = MaterialTheme.typography.labelMedium)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ProxyType.values().forEach { t ->
                    FilterChip(
                        selected = type == t,
                        onClick = { type = t },
                        label = { Text(t.name) }
                    )
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = host,
                    onValueChange = { host = it; hostError = null },
                    label = { Text("Host / IP") },
                    placeholder = { Text("1.2.3.4") },
                    isError = hostError != null,
                    supportingText = hostError?.let { { Text(it) } },
                    modifier = Modifier.weight(2f),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri)
                )
                OutlinedTextField(
                    value = port,
                    onValueChange = { port = it; portError = null },
                    label = { Text("Port") },
                    placeholder = { Text("8080") },
                    isError = portError != null,
                    supportingText = portError?.let { { Text(it) } },
                    modifier = Modifier.weight(1f),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number)
                )
            }

            // Auth toggle
            Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                Checkbox(checked = showAuth, onCheckedChange = { showAuth = it })
                Text("Requires authentication")
            }

            if (showAuth) {
                OutlinedTextField(
                    value = username,
                    onValueChange = { username = it },
                    label = { Text("Username") },
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = password,
                    onValueChange = { password = it },
                    label = { Text("Password") },
                    visualTransformation = if (showPassword) VisualTransformation.None
                    else PasswordVisualTransformation(),
                    trailingIcon = {
                        TextButton(onClick = { showPassword = !showPassword }) {
                            Text(if (showPassword) "Hide" else "Show")
                        }
                    },
                    modifier = Modifier.fillMaxWidth()
                )
            }

            Spacer(Modifier.height(8.dp))

            Button(
                onClick = {
                    if (validate()) {
                        if (existingProxy != null) {
                            viewModel.updateProxy(
                                existingProxy.copy(
                                    name = name, host = host,
                                    port = port.toInt(), type = type,
                                    username = username.ifEmpty { null },
                                    password = password.ifEmpty { null }
                                )
                            )
                        } else {
                            viewModel.addProxy(name, host, port.toInt(), type,
                                username.ifEmpty { null }, password.ifEmpty { null })
                        }
                        onBack()
                    }
                },
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(if (editId != null) "Save Changes" else "Add Proxy")
            }
        }
    }
}
