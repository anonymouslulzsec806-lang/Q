package com.example.model

enum class TunnelStatus {
    DISCONNECTED,
    CONNECTING,
    CONNECTED_PROXY_CHAIN,
    CONNECTED_LOCKDOWN,
    ERROR,
}

enum class PacketEventType {
    INFO,
    DNS_TUNNELED,
    TCP_PROXIED,
    IPV6_BLOCKED,
    UDP_BLOCKED,
    KILL_SWITCH_DROP,
    ERROR,
}

data class PacketLogEntry(
    val id: Long,
    val timestampMs: Long,
    val type: PacketEventType,
    val summary: String,
)

data class TunnelSnapshot(
    val status: TunnelStatus = TunnelStatus.DISCONNECTED,
    val routeName: String = RoutePresetId.LITTLE_SAINT_JAMES.displayName,
    val activeHops: Int = 0,
    val exitHostSummary: String = "No Exit Proxy Configured",
    val localHttpProxyPort: Int = 0,
    val bytesTx: Long = 0L,
    val bytesRx: Long = 0L,
    val dnsTunneledCount: Long = 0L,
    val tcpProxiedCount: Long = 0L,
    val ipv6BlockedCount: Long = 0L,
    val udpBlockedCount: Long = 0L,
    val killSwitchDropsCount: Long = 0L,
    val lastError: String? = null,
    val packetLogs: List<PacketLogEntry> = emptyList(),
) {
    val isActive: Boolean
        get() = status == TunnelStatus.CONNECTED_PROXY_CHAIN ||
            status == TunnelStatus.CONNECTED_LOCKDOWN ||
            status == TunnelStatus.CONNECTING
}
