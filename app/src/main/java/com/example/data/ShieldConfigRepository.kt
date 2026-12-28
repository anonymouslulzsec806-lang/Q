package com.example.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.model.LeakShieldSettings
import com.example.model.ProxyHop
import com.example.model.ProxyProtocol
import com.example.model.RoutePresetId
import com.example.model.ShieldConfiguration
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import org.json.JSONArray
import org.json.JSONObject

private val Context.cayShieldDataStore: DataStore<Preferences> by preferencesDataStore(name = "cayshield_config")

class ShieldConfigRepository(private val context: Context) {

    private object Keys {
        val ACTIVE_ROUTE = stringPreferencesKey("active_route")
        val HOPS_JSON = stringPreferencesKey("hops_json")
        val KILL_SWITCH = booleanPreferencesKey("kill_switch")
        val TUNNEL_DNS = booleanPreferencesKey("tunnel_dns")
        val BLOCK_IPV6 = booleanPreferencesKey("block_ipv6")
        val BLOCK_WEBRTC_UDP = booleanPreferencesKey("block_webrtc_udp")
        val CUSTOM_DNS = stringPreferencesKey("custom_dns")
        val USE_DARK_THEME = booleanPreferencesKey("use_dark_theme")
    }

    val configFlow: Flow<ShieldConfiguration> = context.cayShieldDataStore.data.map { prefs ->
        val routeName = prefs[Keys.ACTIVE_ROUTE] ?: RoutePresetId.LITTLE_SAINT_JAMES.name
        val route = runCatching { RoutePresetId.valueOf(routeName) }
            .getOrDefault(RoutePresetId.LITTLE_SAINT_JAMES)
        val hops = decodeHops(prefs[Keys.HOPS_JSON].orEmpty())
        ShieldConfiguration(
            activeRoute = route,
            hops = hops,
            settings = LeakShieldSettings(
                killSwitchEnabled = prefs[Keys.KILL_SWITCH] ?: true,
                tunnelDnsOverProxy = prefs[Keys.TUNNEL_DNS] ?: true,
                blockIpv6 = prefs[Keys.BLOCK_IPV6] ?: true,
                blockWebRtcUdp = prefs[Keys.BLOCK_WEBRTC_UDP] ?: true,
                customDnsServer = prefs[Keys.CUSTOM_DNS] ?: "1.1.1.1",
            ),
            useDarkTheme = prefs[Keys.USE_DARK_THEME] ?: true,
        )
    }

    suspend fun getCurrentConfig(): ShieldConfiguration = configFlow.first()

    suspend fun setActiveRoute(route: RoutePresetId) {
        context.cayShieldDataStore.edit { prefs ->
            prefs[Keys.ACTIVE_ROUTE] = route.name
        }
    }

    suspend fun saveHops(hops: List<ProxyHop>) {
        context.cayShieldDataStore.edit { prefs ->
            prefs[Keys.HOPS_JSON] = encodeHops(hops)
        }
    }

    suspend fun updateSettings(settings: LeakShieldSettings) {
        context.cayShieldDataStore.edit { prefs ->
            prefs[Keys.KILL_SWITCH] = settings.killSwitchEnabled
            prefs[Keys.TUNNEL_DNS] = settings.tunnelDnsOverProxy
            prefs[Keys.BLOCK_IPV6] = settings.blockIpv6
            prefs[Keys.BLOCK_WEBRTC_UDP] = settings.blockWebRtcUdp
            prefs[Keys.CUSTOM_DNS] = settings.customDnsServer.trim().ifEmpty { "1.1.1.1" }
        }
    }

    suspend fun setDarkTheme(enabled: Boolean) {
        context.cayShieldDataStore.edit { prefs ->
            prefs[Keys.USE_DARK_THEME] = enabled
        }
    }

    internal fun encodeHops(hops: List<ProxyHop>): String {
        val arr = JSONArray()
        hops.forEach { hop ->
            val obj = JSONObject().apply {
                put("id", hop.id)
                put("label", hop.label)
                put("protocol", hop.protocol.name)
                put("host", hop.host)
                put("port", hop.port)
                put("username", hop.username)
                put("password", hop.password)
                put("enabled", hop.enabled)
            }
            arr.put(obj)
        }
        return arr.toString()
    }

    internal fun decodeHops(raw: String): List<ProxyHop> {
        if (raw.isBlank()) return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val obj = arr.getJSONObject(i)
                    val proto = runCatching {
                        ProxyProtocol.valueOf(obj.optString("protocol", ProxyProtocol.SOCKS5.name))
                    }.getOrDefault(ProxyProtocol.SOCKS5)
                    add(
                        ProxyHop(
                            id = obj.optString("id", "hop-$i"),
                            label = obj.optString("label", "Hop ${i + 1}"),
                            protocol = proto,
                            host = obj.optString("host", ""),
                            port = obj.optInt("port", 1080),
                            username = obj.optString("username", ""),
                            password = obj.optString("password", ""),
                            enabled = obj.optBoolean("enabled", true),
                        ),
                    )
                }
            }
        }.getOrDefault(emptyList())
    }
}
