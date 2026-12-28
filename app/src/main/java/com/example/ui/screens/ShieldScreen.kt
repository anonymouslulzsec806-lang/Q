package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.Dns
import androidx.compose.material.icons.filled.GppBad
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.PublicOff
import androidx.compose.material.icons.filled.SwapVert
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.example.model.LeakShieldSettings
import com.example.model.ShieldConfiguration
import com.example.model.TunnelSnapshot
import com.example.model.TunnelStatus
import com.example.ui.components.RouteHeroCard
import com.example.ui.components.ShieldPowerButton
import com.example.ui.components.TelemetryStatTile
import com.example.ui.components.formatByteCount
import com.example.ui.theme.MonoDataStyle

@Composable
fun ShieldScreen(
    config: ShieldConfiguration,
    tunnel: TunnelSnapshot,
    onActivateVpn: () -> Unit,
    onStopVpn: () -> Unit,
    onOpenChainTab: () -> Unit,
    onUpdateSettings: ((LeakShieldSettings) -> LeakShieldSettings) -> Unit,
    modifier: Modifier = Modifier,
) {
    var showNoProxyDialog by remember { mutableStateOf(false) }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        item {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 680.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                RouteHeroCard(
                    route = config.activeRoute,
                    activeHops = config.activeHops,
                    tunnelStatus = tunnel.status,
                    onConfigureHopClick = onOpenChainTab,
                )

                // Power button + status readout
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = MaterialTheme.shapes.large,
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(20.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        ShieldPowerButton(
                            status = tunnel.status,
                            onClick = {
                                if (tunnel.isActive) {
                                    onStopVpn()
                                } else if (!config.hasExitProxy) {
                                    showNoProxyDialog = true
                                } else {
                                    onActivateVpn()
                                }
                            },
                        )

                        Text(
                            text = when (tunnel.status) {
                                TunnelStatus.DISCONNECTED -> "Shield Disconnected"
                                TunnelStatus.CONNECTING -> "Establishing Local TUN & Proxy Chain…"
                                TunnelStatus.CONNECTED_PROXY_CHAIN -> "Proxy Chain Active • Zero-Leak Guard On"
                                TunnelStatus.CONNECTED_LOCKDOWN -> "Zero-Leak Lockdown Active"
                                TunnelStatus.ERROR -> "Tunnel Error"
                            },
                            style = MaterialTheme.typography.titleLarge,
                            color = MaterialTheme.colorScheme.onSurface,
                            textAlign = TextAlign.Center,
                        )

                        Text(
                            text = when {
                                tunnel.lastError != null -> tunnel.lastError
                                tunnel.status == TunnelStatus.CONNECTED_PROXY_CHAIN ->
                                    "Exit: ${tunnel.exitHostSummary}"
                                tunnel.status == TunnelStatus.CONNECTED_LOCKDOWN ->
                                    "IPv6, WebRTC UDP, and unproxied traffic blocked at TUN"
                                config.hasExitProxy ->
                                    "Ready to route ${config.activeHops.size}-hop chain (${config.activeHops.last().host}:${config.activeHops.last().port})"
                                else ->
                                    "No exit proxy configured. Tap Connect for Lockdown or add a hop in Chain."
                            },
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center,
                        )
                    }
                }

                // Live Telemetry Grid
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    TelemetryStatTile(
                        label = "DNS Tunneled",
                        value = tunnel.dnsTunneledCount.toString(),
                        icon = Icons.Filled.Dns,
                        accentColor = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.weight(1f),
                    )
                    TelemetryStatTile(
                        label = "IPv6 Blocked",
                        value = tunnel.ipv6BlockedCount.toString(),
                        icon = Icons.Filled.PublicOff,
                        accentColor = MaterialTheme.colorScheme.secondary,
                        modifier = Modifier.weight(1f),
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    TelemetryStatTile(
                        label = "WebRTC/UDP Drops",
                        value = tunnel.udpBlockedCount.toString(),
                        icon = Icons.Filled.Block,
                        accentColor = MaterialTheme.colorScheme.error,
                        modifier = Modifier.weight(1f),
                    )
                    TelemetryStatTile(
                        label = "Kill-Switch Drops",
                        value = tunnel.killSwitchDropsCount.toString(),
                        icon = Icons.Filled.GppBad,
                        accentColor = MaterialTheme.colorScheme.error,
                        modifier = Modifier.weight(1f),
                    )
                }

                // Throughput Strip
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = MaterialTheme.shapes.medium,
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 14.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Filled.SwapVert,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(18.dp),
                            )
                            Text(
                                text = "Proxied Throughput",
                                style = MaterialTheme.typography.titleMedium,
                            )
                        }
                        Text(
                            text = "↑ ${formatByteCount(tunnel.bytesTx)}  •  ↓ ${formatByteCount(tunnel.bytesRx)}",
                            style = MonoDataStyle,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                }

                // Leak-Guard Enforcement Toggles
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = MaterialTheme.shapes.large,
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 8.dp),
                    ) {
                        Text(
                            text = "Leak-Protection Enforcement",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                        )
                        HorizontalDivider(color = MaterialTheme.colorScheme.outline)

                        LeakToggleRow(
                            title = "Strict Kill-Switch",
                            subtitle = "Drop packets if any proxy hop disconnects or fails",
                            icon = Icons.Filled.Lock,
                            checked = config.settings.killSwitchEnabled,
                            testTag = "toggle_kill_switch",
                            onCheckedChange = { checked ->
                                onUpdateSettings { it.copy(killSwitchEnabled = checked) }
                            },
                        )
                        HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.5f))

                        LeakToggleRow(
                            title = "DNS-over-Proxy Tunnel",
                            subtitle = "Forward DNS over TCP (${config.settings.customDnsServer}) through chain",
                            icon = Icons.Filled.Dns,
                            checked = config.settings.tunnelDnsOverProxy,
                            testTag = "toggle_dns_tunnel",
                            onCheckedChange = { checked ->
                                onUpdateSettings { it.copy(tunnelDnsOverProxy = checked) }
                            },
                        )
                        HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.5f))

                        LeakToggleRow(
                            title = "IPv6 Blackhole Shield",
                            subtitle = "Capture ::/0 in TUN and drop IPv6 packets",
                            icon = Icons.Filled.PublicOff,
                            checked = config.settings.blockIpv6,
                            testTag = "toggle_block_ipv6",
                            onCheckedChange = { checked ->
                                onUpdateSettings { it.copy(blockIpv6 = checked) }
                            },
                        )
                        HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.5f))

                        LeakToggleRow(
                            title = "Block WebRTC & QUIC UDP",
                            subtitle = "Drop non-DNS UDP to force TCP through proxy chain",
                            icon = Icons.Filled.VerifiedUser,
                            checked = config.settings.blockWebRtcUdp,
                            testTag = "toggle_block_udp",
                            onCheckedChange = { checked ->
                                onUpdateSettings { it.copy(blockWebRtcUdp = checked) }
                            },
                        )
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))
            }
        }
    }

    if (showNoProxyDialog) {
        AlertDialog(
            onDismissRequest = { showNoProxyDialog = false },
            title = { Text("No Exit Proxy Configured") },
            text = {
                Text(
                    "There is no public proxy server on Little Saint James, and your proxy chain currently has no exit node. " +
                        "Starting the VPN now activates Zero-Leak Lockdown (blocking IPv6, WebRTC UDP, and unproxied traffic) until you add your own SOCKS5/HTTP hop.",
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        showNoProxyDialog = false
                        onActivateVpn()
                    },
                    modifier = Modifier.testTag("confirm_lockdown_button"),
                ) {
                    Text("Start Lockdown")
                }
            },
            dismissButton = {
                OutlinedButton(
                    onClick = {
                        showNoProxyDialog = false
                        onOpenChainTab()
                    },
                    modifier = Modifier.testTag("dialog_add_hop_button"),
                ) {
                    Text("Add Proxy Hop")
                }
            },
        )
    }
}

@Composable
private fun LeakToggleRow(
    title: String,
    subtitle: String,
    icon: ImageVector,
    checked: Boolean,
    testTag: String,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onCheckedChange(!checked) }
            .padding(horizontal = 16.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = if (checked) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(22.dp),
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            modifier = Modifier.testTag(testTag),
        )
    }
}
