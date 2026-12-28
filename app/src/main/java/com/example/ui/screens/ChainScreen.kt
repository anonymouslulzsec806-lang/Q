package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Dns
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Hub
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.NetworkCheck
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.example.model.HopProbeResult
import com.example.model.LeakShieldSettings
import com.example.model.ProxyHop
import com.example.model.ProxyProtocol
import com.example.model.RoutePresetId
import com.example.model.ShieldConfiguration
import com.example.ui.components.HopChainStrip
import com.example.ui.theme.MonoDataStyle
import java.util.UUID

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ChainScreen(
    config: ShieldConfiguration,
    probeResults: Map<String, HopProbeResult>,
    probingHopId: String?,
    onSelectRoute: (RoutePresetId) -> Unit,
    onSaveHop: (ProxyHop) -> Unit,
    onRemoveHop: (String) -> Unit,
    onToggleHop: (String) -> Unit,
    onMoveHop: (String, Int) -> Unit,
    onProbeHop: (ProxyHop) -> Unit,
    onUpdateSettings: ((LeakShieldSettings) -> LeakShieldSettings) -> Unit,
    modifier: Modifier = Modifier,
) {
    var editingHop by remember { mutableStateOf<ProxyHop?>(null) }
    var showHopDialog by remember { mutableStateOf(false) }
    var dnsInput by remember(config.settings.customDnsServer) {
        mutableStateOf(config.settings.customDnsServer)
    }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        // Target Route Selector
        item {
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 680.dp),
                shape = MaterialTheme.shapes.large,
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Filled.LocationOn,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(20.dp),
                        )
                        Text(
                            text = "Target Route Profile",
                            style = MaterialTheme.typography.titleLarge,
                        )
                    }

                    RoutePresetId.entries.forEach { preset ->
                        val selected = preset == config.activeRoute
                        Surface(
                            onClick = { onSelectRoute(preset) },
                            shape = MaterialTheme.shapes.medium,
                            color = if (selected) {
                                MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)
                            } else {
                                MaterialTheme.colorScheme.surfaceVariant
                            },
                            border = BorderStroke(
                                width = if (selected) 1.5.dp else 1.dp,
                                color = if (selected) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.outline
                                },
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("route_preset_${preset.name.lowercase()}"),
                        ) {
                            Column(
                                modifier = Modifier.padding(14.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(
                                        text = preset.displayName,
                                        style = MaterialTheme.typography.titleMedium,
                                        color = MaterialTheme.colorScheme.onSurface,
                                    )
                                    Text(
                                        text = preset.coordinates,
                                        style = MonoDataStyle,
                                        color = MaterialTheme.colorScheme.primary,
                                    )
                                }
                                Text(
                                    text = preset.defaultNote,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
            }
        }

        // Proxy Chain Header & Add Action
        item {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 680.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Hub,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(20.dp),
                        )
                        Text(
                            text = "Proxy Chain (${config.hops.size}/3 Hops)",
                            style = MaterialTheme.typography.titleLarge,
                        )
                    }
                    Button(
                        onClick = {
                            editingHop = null
                            showHopDialog = true
                        },
                        enabled = config.hops.size < 3,
                        modifier = Modifier.testTag("add_hop_button"),
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Add,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Add Hop")
                    }
                }

                if (config.activeHops.isNotEmpty()) {
                    HopChainStrip(hops = config.activeHops)
                }
            }
        }

        // Empty State or Hop List
        if (config.hops.isEmpty()) {
            item {
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .widthIn(max = 680.dp),
                    shape = MaterialTheme.shapes.large,
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Hub,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.secondary,
                            modifier = Modifier.size(36.dp),
                        )
                        Text(
                            text = "No Proxy Hops Configured",
                            style = MaterialTheme.typography.titleMedium,
                        )
                        Text(
                            text = "Add 1 to 3 SOCKS5 or HTTP CONNECT servers (Entry → Relay → Exit). " +
                                "Only real reachable servers can exit traffic; otherwise the VPN runs in Zero-Leak Lockdown mode.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        } else {
            itemsIndexed(config.hops, key = { _, hop -> hop.id }) { index, hop ->
                val roleLabel = when {
                    config.hops.size == 1 -> "EXIT NODE"
                    index == 0 -> "ENTRY HOP"
                    index == config.hops.lastIndex -> "EXIT NODE"
                    else -> "RELAY HOP"
                }
                ProxyHopCard(
                    hop = hop,
                    roleLabel = roleLabel,
                    canMoveUp = index > 0,
                    canMoveDown = index < config.hops.lastIndex,
                    probeResult = probeResults[hop.id],
                    isProbing = probingHopId == hop.id,
                    onToggleEnabled = { onToggleHop(hop.id) },
                    onMoveUp = { onMoveHop(hop.id, -1) },
                    onMoveDown = { onMoveHop(hop.id, 1) },
                    onProbe = { onProbeHop(hop) },
                    onEdit = {
                        editingHop = hop
                        showHopDialog = true
                    },
                    onDelete = { onRemoveHop(hop.id) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .widthIn(max = 680.dp),
                )
            }
        }

        // Custom Tunneled DNS Resolver
        item {
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 680.dp),
                shape = MaterialTheme.shapes.large,
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Dns,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(20.dp),
                        )
                        Text(
                            text = "Tunneled DNS Resolver",
                            style = MaterialTheme.typography.titleMedium,
                        )
                    }

                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        listOf("1.1.1.1" to "Cloudflare", "9.9.9.9" to "Quad9", "8.8.8.8" to "Google").forEach { (ip, name) ->
                            FilterChip(
                                selected = config.settings.customDnsServer == ip,
                                onClick = {
                                    dnsInput = ip
                                    onUpdateSettings { it.copy(customDnsServer = ip) }
                                },
                                label = { Text("$name ($ip)") },
                            )
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        OutlinedTextField(
                            value = dnsInput,
                            onValueChange = { dnsInput = it },
                            label = { Text("Custom DNS IPv4") },
                            singleLine = true,
                            textStyle = MonoDataStyle,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            modifier = Modifier.weight(1f),
                        )
                        Button(
                            onClick = {
                                val trimmed = dnsInput.trim()
                                if (trimmed.isNotEmpty()) {
                                    onUpdateSettings { it.copy(customDnsServer = trimmed) }
                                }
                            },
                            modifier = Modifier.testTag("save_dns_button"),
                        ) {
                            Text("Apply")
                        }
                    }
                }
            }
            Spacer(modifier = Modifier.height(12.dp))
        }
    }

    if (showHopDialog) {
        HopEditorDialog(
            initialHop = editingHop,
            onDismiss = { showHopDialog = false },
            onSave = { saved ->
                onSaveHop(saved)
                showHopDialog = false
            },
        )
    }
}

@Composable
private fun ProxyHopCard(
    hop: ProxyHop,
    roleLabel: String,
    canMoveUp: Boolean,
    canMoveDown: Boolean,
    probeResult: HopProbeResult?,
    isProbing: Boolean,
    onToggleEnabled: () -> Unit,
    onMoveUp: () -> Unit,
    onMoveDown: () -> Unit,
    onProbe: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Card(
        modifier = modifier,
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(
            1.dp,
            if (hop.enabled) MaterialTheme.colorScheme.outline else MaterialTheme.colorScheme.outline.copy(alpha = 0.4f),
        ),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Surface(
                        color = MaterialTheme.colorScheme.primaryContainer,
                        shape = MaterialTheme.shapes.small,
                    ) {
                        Text(
                            text = roleLabel,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                        )
                    }
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        shape = MaterialTheme.shapes.small,
                    ) {
                        Text(
                            text = hop.protocol.label,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                        )
                    }
                }
                Switch(
                    checked = hop.enabled,
                    onCheckedChange = { onToggleEnabled() },
                )
            }

            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = hop.label,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    text = "${hop.host}:${hop.port}" + if (hop.username.isNotBlank()) "  •  Auth (${hop.username})" else "",
                    style = MonoDataStyle,
                    color = MaterialTheme.colorScheme.primary,
                )
            }

            if (probeResult != null) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Icon(
                        imageVector = if (probeResult.reachable) Icons.Filled.CheckCircle else Icons.Filled.ErrorOutline,
                        contentDescription = null,
                        tint = if (probeResult.reachable) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                        modifier = Modifier.size(16.dp),
                    )
                    Text(
                        text = probeResult.detail,
                        style = MaterialTheme.typography.bodyMedium,
                        color = if (probeResult.reachable) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                OutlinedButton(
                    onClick = onProbe,
                    enabled = !isProbing,
                ) {
                    if (isProbing) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp,
                        )
                    } else {
                        Icon(
                            imageVector = Icons.Filled.NetworkCheck,
                            contentDescription = "Test hop connectivity",
                            modifier = Modifier.size(16.dp),
                        )
                    }
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(if (isProbing) "Testing…" else "Test Hop")
                }

                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onMoveUp, enabled = canMoveUp) {
                        Icon(
                            imageVector = Icons.Filled.ArrowUpward,
                            contentDescription = "Move hop earlier",
                        )
                    }
                    IconButton(onClick = onMoveDown, enabled = canMoveDown) {
                        Icon(
                            imageVector = Icons.Filled.ArrowDownward,
                            contentDescription = "Move hop later",
                        )
                    }
                    IconButton(onClick = onEdit) {
                        Icon(
                            imageVector = Icons.Filled.Edit,
                            contentDescription = "Edit hop",
                        )
                    }
                    IconButton(onClick = onDelete) {
                        Icon(
                            imageVector = Icons.Filled.Delete,
                            contentDescription = "Delete hop",
                            tint = MaterialTheme.colorScheme.error,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun HopEditorDialog(
    initialHop: ProxyHop?,
    onDismiss: () -> Unit,
    onSave: (ProxyHop) -> Unit,
) {
    var label by remember { mutableStateOf(initialHop?.label ?: "USVI Exit Node") }
    var protocol by remember { mutableStateOf(initialHop?.protocol ?: ProxyProtocol.SOCKS5) }
    var host by remember { mutableStateOf(initialHop?.host ?: "") }
    var portText by remember { mutableStateOf((initialHop?.port ?: 1080).toString()) }
    var username by remember { mutableStateOf(initialHop?.username ?: "") }
    var password by remember { mutableStateOf(initialHop?.password ?: "") }
    var showPassword by remember { mutableStateOf(false) }

    val parsedPort = portText.trim().toIntOrNull()
    val isValid = host.trim().isNotEmpty() && parsedPort != null && parsedPort in 1..65535

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (initialHop == null) "Add Proxy Hop" else "Edit Proxy Hop") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = label,
                    onValueChange = { label = it },
                    label = { Text("Node Label") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ProxyProtocol.entries.forEach { proto ->
                        FilterChip(
                            selected = protocol == proto,
                            onClick = { protocol = proto },
                            label = { Text(proto.label) },
                        )
                    }
                }

                OutlinedTextField(
                    value = host,
                    onValueChange = { host = it },
                    label = { Text("Proxy Host or IP") },
                    placeholder = { Text("e.g. 203.0.113.10 or proxy.example.com") },
                    singleLine = true,
                    textStyle = MonoDataStyle,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("hop_host_input"),
                )

                OutlinedTextField(
                    value = portText,
                    onValueChange = { portText = it.filter { ch -> ch.isDigit() } },
                    label = { Text("Port (1–65535)") },
                    singleLine = true,
                    textStyle = MonoDataStyle,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("hop_port_input"),
                )

                OutlinedTextField(
                    value = username,
                    onValueChange = { username = it },
                    label = { Text("Username (optional)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )

                OutlinedTextField(
                    value = password,
                    onValueChange = { password = it },
                    label = { Text("Password (optional)") },
                    singleLine = true,
                    visualTransformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
                    trailingIcon = {
                        IconButton(onClick = { showPassword = !showPassword }) {
                            Icon(
                                imageVector = if (showPassword) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
                                contentDescription = if (showPassword) "Hide password" else "Show password",
                            )
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val port = parsedPort ?: return@Button
                    onSave(
                        ProxyHop(
                            id = initialHop?.id ?: UUID.randomUUID().toString(),
                            label = label.trim().ifEmpty { "Proxy Hop" },
                            protocol = protocol,
                            host = host.trim(),
                            port = port,
                            username = username.trim(),
                            password = password,
                            enabled = initialHop?.enabled ?: true,
                        ),
                    )
                },
                enabled = isValid,
                modifier = Modifier.testTag("save_hop_button"),
            ) {
                Text("Save Hop")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        },
    )
}
