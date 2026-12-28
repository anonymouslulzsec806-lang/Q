package com.example.ui

import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import android.net.VpnService
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DarkMode
import androidx.compose.material.icons.filled.Hub
import androidx.compose.material.icons.filled.LightMode
import androidx.compose.material.icons.filled.Radar
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.outlined.Hub
import androidx.compose.material.icons.outlined.Radar
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.R
import com.example.model.TunnelStatus
import com.example.ui.screens.AuditScreen
import com.example.ui.screens.ChainScreen
import com.example.ui.screens.ShieldScreen
import com.example.ui.theme.CayShieldTheme
import kotlinx.coroutines.launch

enum class CayShieldTab(
    val labelRes: Int,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector,
    val testTag: String,
) {
    SHIELD(R.string.nav_shield, Icons.Filled.Shield, Icons.Outlined.Shield, "nav_shield"),
    CHAIN(R.string.nav_chain, Icons.Filled.Hub, Icons.Outlined.Hub, "nav_chain"),
    AUDIT(R.string.nav_audit, Icons.Filled.Radar, Icons.Outlined.Radar, "nav_audit"),
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CayShieldApp(
    viewModel: CayShieldViewModel = viewModel(),
) {
    val context = LocalContext.current
    val config by viewModel.configState.collectAsStateWithLifecycle()
    val tunnel by viewModel.tunnelState.collectAsStateWithLifecycle()
    val probeResults by viewModel.probeResults.collectAsStateWithLifecycle()
    val probingHopId by viewModel.probingHopId.collectAsStateWithLifecycle()
    val audit by viewModel.auditReport.collectAsStateWithLifecycle()
    val uiMessage by viewModel.uiMessage.collectAsStateWithLifecycle()

    var currentTab by rememberSaveable { mutableStateOf(CayShieldTab.SHIELD) }
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()

    val vpnPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            viewModel.startVpnTunnel()
        } else {
            scope.launch {
                snackbarHostState.showSnackbar("VPN permission denied by user.")
            }
        }
    }

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { _ ->
        val prepareIntent = VpnService.prepare(context)
        if (prepareIntent != null) {
            vpnPermissionLauncher.launch(prepareIntent)
        } else {
            viewModel.startVpnTunnel()
        }
    }

    fun requestActivateVpn() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS,
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) {
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                return
            }
        }
        val prepareIntent = VpnService.prepare(context)
        if (prepareIntent != null) {
            vpnPermissionLauncher.launch(prepareIntent)
        } else {
            viewModel.startVpnTunnel()
        }
    }

    LaunchedEffect(uiMessage) {
        val msg = uiMessage ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(msg)
        viewModel.consumeMessage()
    }

    if (currentTab != CayShieldTab.SHIELD) {
        BackHandler { currentTab = CayShieldTab.SHIELD }
    }

    CayShieldTheme(darkTheme = config.useDarkTheme) {
        BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
            val useRail = maxWidth >= 600.dp

            Scaffold(
                modifier = Modifier.fillMaxSize(),
                contentWindowInsets = WindowInsets.safeDrawing,
                containerColor = MaterialTheme.colorScheme.background,
                snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
                topBar = {
                    TopAppBar(
                        title = {
                            Row(
                                horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(10.dp),
                                verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = stringResource(R.string.app_name),
                                    style = MaterialTheme.typography.headlineSmall,
                                )
                                Surface(
                                    color = when (tunnel.status) {
                                        TunnelStatus.CONNECTED_PROXY_CHAIN -> MaterialTheme.colorScheme.primaryContainer
                                        TunnelStatus.CONNECTED_LOCKDOWN -> MaterialTheme.colorScheme.secondaryContainer
                                        else -> MaterialTheme.colorScheme.surfaceVariant
                                    },
                                    shape = MaterialTheme.shapes.small,
                                ) {
                                    Text(
                                        text = when (tunnel.status) {
                                            TunnelStatus.CONNECTED_PROXY_CHAIN -> "PROXIED"
                                            TunnelStatus.CONNECTED_LOCKDOWN -> "LOCKDOWN"
                                            TunnelStatus.CONNECTING -> "STARTING"
                                            TunnelStatus.ERROR -> "ERROR"
                                            TunnelStatus.DISCONNECTED -> "OFFLINE"
                                        },
                                        style = MaterialTheme.typography.labelSmall,
                                        color = when (tunnel.status) {
                                            TunnelStatus.CONNECTED_PROXY_CHAIN -> MaterialTheme.colorScheme.onPrimaryContainer
                                            TunnelStatus.CONNECTED_LOCKDOWN -> MaterialTheme.colorScheme.onSecondaryContainer
                                            else -> MaterialTheme.colorScheme.onSurfaceVariant
                                        },
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                    )
                                }
                            }
                        },
                        actions = {
                            IconButton(
                                onClick = { viewModel.toggleDarkTheme() },
                                modifier = Modifier.testTag("toggle_theme_button"),
                            ) {
                                Icon(
                                    imageVector = if (config.useDarkTheme) Icons.Filled.LightMode else Icons.Filled.DarkMode,
                                    contentDescription = if (config.useDarkTheme) "Switch to light theme" else "Switch to dark theme",
                                )
                            }
                        },
                        colors = TopAppBarDefaults.topAppBarColors(
                            containerColor = MaterialTheme.colorScheme.background,
                            titleContentColor = MaterialTheme.colorScheme.onBackground,
                        ),
                    )
                },
                bottomBar = {
                    if (!useRail) {
                        NavigationBar(
                            containerColor = MaterialTheme.colorScheme.surface,
                        ) {
                            CayShieldTab.entries.forEach { tab ->
                                val selected = currentTab == tab
                                NavigationBarItem(
                                    selected = selected,
                                    onClick = { currentTab = tab },
                                    icon = {
                                        Icon(
                                            imageVector = if (selected) tab.selectedIcon else tab.unselectedIcon,
                                            contentDescription = stringResource(tab.labelRes),
                                        )
                                    },
                                    label = { Text(stringResource(tab.labelRes)) },
                                    modifier = Modifier.testTag(tab.testTag),
                                )
                            }
                        }
                    }
                },
            ) { innerPadding ->
                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding),
                ) {
                    if (useRail) {
                        NavigationRail(
                            containerColor = MaterialTheme.colorScheme.surface,
                            modifier = Modifier.fillMaxHeight(),
                        ) {
                            CayShieldTab.entries.forEach { tab ->
                                val selected = currentTab == tab
                                NavigationRailItem(
                                    selected = selected,
                                    onClick = { currentTab = tab },
                                    icon = {
                                        Icon(
                                            imageVector = if (selected) tab.selectedIcon else tab.unselectedIcon,
                                            contentDescription = stringResource(tab.labelRes),
                                        )
                                    },
                                    label = { Text(stringResource(tab.labelRes)) },
                                    modifier = Modifier.testTag(tab.testTag),
                                )
                            }
                        }
                    }

                    Box(modifier = Modifier.weight(1f).fillMaxHeight()) {
                        when (currentTab) {
                            CayShieldTab.SHIELD -> ShieldScreen(
                                config = config,
                                tunnel = tunnel,
                                onActivateVpn = ::requestActivateVpn,
                                onStopVpn = { viewModel.stopVpnTunnel() },
                                onOpenChainTab = { currentTab = CayShieldTab.CHAIN },
                                onUpdateSettings = viewModel::updateSettings,
                            )
                            CayShieldTab.CHAIN -> ChainScreen(
                                config = config,
                                probeResults = probeResults,
                                probingHopId = probingHopId,
                                onSelectRoute = viewModel::selectRoute,
                                onSaveHop = viewModel::saveHop,
                                onRemoveHop = viewModel::removeHop,
                                onToggleHop = viewModel::toggleHopEnabled,
                                onMoveHop = viewModel::moveHop,
                                onProbeHop = viewModel::probeHop,
                                onUpdateSettings = viewModel::updateSettings,
                            )
                            CayShieldTab.AUDIT -> AuditScreen(
                                audit = audit,
                                tunnel = tunnel,
                                onRunAudit = { viewModel.runLeakAudit() },
                            )
                        }
                    }
                }
            }
        }
    }
}
