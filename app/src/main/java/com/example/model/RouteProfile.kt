package com.example.model

enum class RoutePresetId(
    val displayName: String,
    val regionTag: String,
    val coordinates: String,
    val defaultNote: String,
) {
    LITTLE_SAINT_JAMES(
        displayName = "Little Saint James, USVI",
        regionTag = "US-VI • St. Thomas Cay",
        coordinates = "18.3003° N, 64.8253° W",
        defaultNote = "No public proxy exit node exists on Little Saint James. Add your own reachable USVI/private exit proxy in Chain to route traffic, or run Zero-Leak Lockdown.",
    ),
    CHARLOTTE_AMALIE(
        displayName = "St. Thomas Relay, USVI",
        regionTag = "US-VI • Charlotte Amalie",
        coordinates = "18.3419° N, 64.9307° W",
        defaultNote = "Configure a St. Thomas / Virgin Islands exit proxy hop to terminate traffic in the nearby carrier hub.",
    ),
    CUSTOM_MULTI_HOP(
        displayName = "Custom Multi-Hop Route",
        regionTag = "Custom Exit Node",
        coordinates = "User-Defined",
        defaultNote = "Chain up to 3 SOCKS5 or HTTP CONNECT proxies in sequence with strict DNS, IPv6, and WebRTC leak blocking.",
    ),
}

data class LeakShieldSettings(
    val killSwitchEnabled: Boolean = true,
    val tunnelDnsOverProxy: Boolean = true,
    val blockIpv6: Boolean = true,
    val blockWebRtcUdp: Boolean = true,
    val customDnsServer: String = "1.1.1.1",
)

data class ShieldConfiguration(
    val activeRoute: RoutePresetId = RoutePresetId.LITTLE_SAINT_JAMES,
    val hops: List<ProxyHop> = emptyList(),
    val settings: LeakShieldSettings = LeakShieldSettings(),
    val useDarkTheme: Boolean = true,
) {
    val activeHops: List<ProxyHop>
        get() = hops.filter { it.enabled && it.isValid }

    val hasExitProxy: Boolean
        get() = activeHops.isNotEmpty()
}
