package com.example.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.LeakDiagnosticsRepository
import com.example.data.ShieldConfigRepository
import com.example.model.AuditVerdict
import com.example.model.HopProbeResult
import com.example.model.LeakAuditReport
import com.example.model.LeakShieldSettings
import com.example.model.ProxyHop
import com.example.model.RoutePresetId
import com.example.model.ShieldConfiguration
import com.example.model.TunnelSnapshot
import com.example.vpn.CayShieldVpnService
import com.example.vpn.ProxyChainConnector
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class CayShieldViewModel(application: Application) : AndroidViewModel(application) {

    private val configRepository = ShieldConfigRepository(application)
    private val diagnosticsRepository = LeakDiagnosticsRepository(application)

    val configState: StateFlow<ShieldConfiguration> = configRepository.configFlow
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = ShieldConfiguration(),
        )

    val tunnelState: StateFlow<TunnelSnapshot> = CayShieldVpnService.tunnelState

    private val _probeResults = MutableStateFlow<Map<String, HopProbeResult>>(emptyMap())
    val probeResults: StateFlow<Map<String, HopProbeResult>> = _probeResults.asStateFlow()

    private val _probingHopId = MutableStateFlow<String?>(null)
    val probingHopId: StateFlow<String?> = _probingHopId.asStateFlow()

    private val _auditReport = MutableStateFlow(LeakAuditReport())
    val auditReport: StateFlow<LeakAuditReport> = _auditReport.asStateFlow()

    private val _uiMessage = MutableStateFlow<String?>(null)
    val uiMessage: StateFlow<String?> = _uiMessage.asStateFlow()

    fun selectRoute(route: RoutePresetId) {
        viewModelScope.launch {
            configRepository.setActiveRoute(route)
        }
    }

    fun saveHop(hop: ProxyHop) {
        viewModelScope.launch {
            val current = configState.value.hops.toMutableList()
            val idx = current.indexOfFirst { it.id == hop.id }
            if (idx >= 0) {
                current[idx] = hop
            } else {
                if (current.size >= 3) {
                    _uiMessage.value = "Maximum of 3 proxy hops supported in a chain."
                    return@launch
                }
                current.add(hop)
            }
            configRepository.saveHops(current)
            _uiMessage.value = if (tunnelState.value.isActive) {
                "Hop saved. Reconnect Shield to apply updated chain."
            } else {
                "Proxy hop saved."
            }
        }
    }

    fun removeHop(hopId: String) {
        viewModelScope.launch {
            val updated = configState.value.hops.filterNot { it.id == hopId }
            configRepository.saveHops(updated)
            _probeResults.update { it - hopId }
        }
    }

    fun toggleHopEnabled(hopId: String) {
        viewModelScope.launch {
            val updated = configState.value.hops.map {
                if (it.id == hopId) it.copy(enabled = !it.enabled) else it
            }
            configRepository.saveHops(updated)
        }
    }

    fun moveHop(hopId: String, delta: Int) {
        viewModelScope.launch {
            val list = configState.value.hops.toMutableList()
            val idx = list.indexOfFirst { it.id == hopId }
            val targetIdx = idx + delta
            if (idx in list.indices && targetIdx in list.indices) {
                val item = list.removeAt(idx)
                list.add(targetIdx, item)
                configRepository.saveHops(list)
            }
        }
    }

    fun probeHop(hop: ProxyHop) {
        if (_probingHopId.value != null) return
        _probingHopId.value = hop.id
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                ProxyChainConnector.probeHop(hop)
            }
            _probeResults.update { it + (hop.id to result) }
            _probingHopId.value = null
        }
    }

    fun updateSettings(transform: (LeakShieldSettings) -> LeakShieldSettings) {
        viewModelScope.launch {
            val updated = transform(configState.value.settings)
            configRepository.updateSettings(updated)
        }
    }

    fun toggleDarkTheme() {
        viewModelScope.launch {
            configRepository.setDarkTheme(!configState.value.useDarkTheme)
        }
    }

    fun runLeakAudit() {
        if (_auditReport.value.verdict == AuditVerdict.RUNNING) return
        _auditReport.update { it.copy(verdict = AuditVerdict.RUNNING, errorMessage = null) }
        viewModelScope.launch {
            val report = diagnosticsRepository.runLiveAudit(
                config = configState.value,
                tunnel = tunnelState.value,
            )
            _auditReport.value = report
        }
    }

    fun startVpnTunnel() {
        CayShieldVpnService.startService(getApplication())
    }

    fun stopVpnTunnel() {
        CayShieldVpnService.stopService(getApplication())
    }

    fun consumeMessage() {
        _uiMessage.value = null
    }
}
