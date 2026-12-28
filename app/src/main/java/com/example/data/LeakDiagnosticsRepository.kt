package com.example.data

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import com.example.model.AuditVerdict
import com.example.model.LeakAuditReport
import com.example.model.LeakCheckItem
import com.example.model.ShieldConfiguration
import com.example.model.TunnelSnapshot
import com.example.model.TunnelStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.util.concurrent.TimeUnit

class LeakDiagnosticsRepository(private val context: Context) {

    private val client = OkHttpClient.Builder()
        .connectTimeout(6, TimeUnit.SECONDS)
        .readTimeout(6, TimeUnit.SECONDS)
        .callTimeout(8, TimeUnit.SECONDS)
        .build()

    suspend fun runLiveAudit(
        config: ShieldConfiguration,
        tunnel: TunnelSnapshot,
    ): LeakAuditReport = withContext(Dispatchers.IO) {
        val hasVpnTransport = isSystemVpnActive()
        val checks = mutableListOf<LeakCheckItem>()

        // 1. OS VPN Interface Check
        checks += LeakCheckItem(
            title = "Android VPN Interface",
            statusText = if (hasVpnTransport) "ACTIVE" else "INACTIVE",
            passed = hasVpnTransport,
            detail = if (hasVpnTransport) {
                "ConnectivityManager confirms TRANSPORT_VPN is routing device traffic."
            } else {
                "No active system VPN transport detected; traffic uses direct ISP interface."
            },
        )

        // 2. Public IPv4 & Geolocation Check
        val ipResult = fetchIpAndGeo()
        val observedIp = ipResult.ip
        val observedLocation = ipResult.location
        val observedIsp = ipResult.isp

        val ipv4CheckPassed = when {
            tunnel.status == TunnelStatus.CONNECTED_LOCKDOWN && observedIp == null -> true
            tunnel.status == TunnelStatus.CONNECTED_PROXY_CHAIN && observedIp != null -> true
            else -> false
        }
        val ipv4Status = when {
            tunnel.status == TunnelStatus.CONNECTED_LOCKDOWN && observedIp == null -> "BLOCKED"
            observedIp != null && tunnel.status == TunnelStatus.CONNECTED_PROXY_CHAIN -> "ROUTED"
            observedIp != null -> "DIRECT IP"
            else -> "UNREACHABLE"
        }
        val ipv4Detail = when {
            tunnel.status == TunnelStatus.CONNECTED_LOCKDOWN && observedIp == null ->
                "Lockdown kill-switch blocked outbound IPv4 probe as expected."
            observedIp != null && tunnel.status == TunnelStatus.CONNECTED_PROXY_CHAIN ->
                "Observed IP $observedIp (${observedLocation ?: "Unknown region"})."
            observedIp != null ->
                "Exposed direct IP $observedIp (${observedLocation ?: "Unknown region"}) without proxy exit."
            else ->
                ipResult.error ?: "Could not reach public IP probe."
        }
        checks += LeakCheckItem(
            title = "Outbound IPv4 Route",
            statusText = ipv4Status,
            passed = ipv4CheckPassed,
            detail = ipv4Detail,
        )

        // 3. IPv6 Leak Check
        val ipv6Probe = fetchIpv6Exposure()
        val ipv6Blocked = !ipv6Probe.exposed
        val ipv6Passed = if (config.settings.blockIpv6 && tunnel.isActive) ipv6Blocked else !ipv6Probe.exposed
        checks += LeakCheckItem(
            title = "IPv6 Leak Shield",
            statusText = if (ipv6Probe.exposed) "LEAKED" else "BLOCKED",
            passed = ipv6Passed,
            detail = if (ipv6Probe.exposed) {
                "Device resolved IPv6 endpoint: ${ipv6Probe.address}"
            } else {
                "No IPv6 address exposed (${tunnel.ipv6BlockedCount} packets dropped by TUN)."
            },
        )

        // 4. DNS / Trace Check
        val trace = fetchCloudflareTrace()
        val dnsPassed = when {
            tunnel.status == TunnelStatus.CONNECTED_LOCKDOWN && trace == null -> true
            tunnel.status == TunnelStatus.CONNECTED_PROXY_CHAIN && trace != null -> true
            else -> false
        }
        checks += LeakCheckItem(
            title = "DNS & TLS Trace",
            statusText = when {
                tunnel.status == TunnelStatus.CONNECTED_LOCKDOWN && trace == null -> "ISOLATED"
                trace != null && tunnel.status == TunnelStatus.CONNECTED_PROXY_CHAIN -> "PROXIED"
                trace != null -> "DIRECT"
                else -> "OFFLINE"
            },
            passed = dnsPassed,
            detail = when {
                tunnel.status == TunnelStatus.CONNECTED_LOCKDOWN && trace == null ->
                    "Raw DNS and outbound traces blocked while Lockdown is active."
                trace != null ->
                    "Resolver ${config.settings.customDnsServer} • ${trace.replace("\n", " • ")}"
                else ->
                    "Trace unreachable through current route."
            },
        )

        val verdict = when {
            tunnel.status == TunnelStatus.CONNECTED_LOCKDOWN && ipv6Blocked ->
                AuditVerdict.LOCKDOWN_BLOCKED
            tunnel.status == TunnelStatus.CONNECTED_PROXY_CHAIN &&
                hasVpnTransport &&
                observedIp != null &&
                ipv6Blocked ->
                AuditVerdict.PASS_NO_LEAKS
            else ->
                AuditVerdict.WARNING_DIRECT_EXPOSURE
        }

        LeakAuditReport(
            verdict = verdict,
            checkedAtMs = System.currentTimeMillis(),
            observedIpv4 = observedIp,
            observedLocation = observedLocation,
            observedIsp = observedIsp,
            ipv6Reachable = ipv6Probe.exposed,
            dnsResolverTrace = trace,
            checks = checks,
            errorMessage = if (observedIp == null && tunnel.status == TunnelStatus.DISCONNECTED) ipResult.error else null,
        )
    }

    private fun isSystemVpnActive(): Boolean {
        val cm = context.getSystemService(ConnectivityManager::class.java) ?: return false
        val active = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(active) ?: return false
        return caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
    }

    private data class IpGeoResult(
        val ip: String?,
        val location: String?,
        val isp: String?,
        val error: String?,
    )

    private fun fetchIpAndGeo(): IpGeoResult {
        try {
            val req = Request.Builder()
                .url("https://ipapi.co/json/")
                .header("User-Agent", "CayShield-Android/1.0")
                .build()
            client.newCall(req).execute().use { resp ->
                if (resp.isSuccessful) {
                    val body = resp.body?.string().orEmpty()
                    val json = JSONObject(body)
                    val ip = json.optString("ip").takeIf { it.isNotBlank() }
                    val city = json.optString("city")
                    val region = json.optString("region")
                    val country = json.optString("country_name")
                    val org = json.optString("org").takeIf { it.isNotBlank() }
                    val loc = listOf(city, region, country).filter { it.isNotBlank() }.joinToString(", ")
                    if (ip != null) {
                        return IpGeoResult(
                            ip = ip,
                            location = loc.ifBlank { null },
                            isp = org,
                            error = null,
                        )
                    }
                }
            }
        } catch (_: Exception) {
            // Fallback to ipify below
        }

        return try {
            val req = Request.Builder().url("https://api.ipify.org?format=json").build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    return IpGeoResult(null, null, null, "HTTP ${resp.code}")
                }
                val json = JSONObject(resp.body?.string().orEmpty())
                IpGeoResult(
                    ip = json.optString("ip").takeIf { it.isNotBlank() },
                    location = null,
                    isp = null,
                    error = null,
                )
            }
        } catch (e: Exception) {
            IpGeoResult(null, null, null, e.message ?: "Network unreachable")
        }
    }

    private data class Ipv6Result(val exposed: Boolean, val address: String?)

    private fun fetchIpv6Exposure(): Ipv6Result {
        return try {
            val req = Request.Builder().url("https://api64.ipify.org?format=json").build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return Ipv6Result(false, null)
                val ip = JSONObject(resp.body?.string().orEmpty()).optString("ip")
                if (ip.contains(":")) {
                    Ipv6Result(true, ip)
                } else {
                    Ipv6Result(false, null)
                }
            }
        } catch (_: Exception) {
            Ipv6Result(false, null)
        }
    }

    private fun fetchCloudflareTrace(): String? {
        return try {
            val req = Request.Builder().url("https://1.1.1.1/cdn-cgi/trace").build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return null
                val raw = resp.body?.string().orEmpty()
                val kept = raw.lineSequence()
                    .filter { line ->
                        line.startsWith("ip=") || line.startsWith("loc=") || line.startsWith("colo=")
                    }
                    .take(3)
                    .joinToString("\n")
                kept.ifBlank { null }
            }
        } catch (_: Exception) {
            null
        }
    }
}
