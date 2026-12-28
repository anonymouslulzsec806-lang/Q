package com.example.model

enum class ProxyProtocol(val label: String) {
    SOCKS5("SOCKS5"),
    HTTP_CONNECT("HTTP CONNECT"),
}

data class ProxyHop(
    val id: String,
    val label: String,
    val protocol: ProxyProtocol,
    val host: String,
    val port: Int,
    val username: String = "",
    val password: String = "",
    val enabled: Boolean = true,
) {
    val isValid: Boolean
        get() = host.isNotBlank() && port in 1..65535
}

data class HopProbeResult(
    val hopId: String,
    val reachable: Boolean,
    val latencyMs: Long?,
    val detail: String,
)
