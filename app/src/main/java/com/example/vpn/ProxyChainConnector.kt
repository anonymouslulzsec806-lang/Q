package com.example.vpn

import android.util.Base64
import com.example.model.HopProbeResult
import com.example.model.ProxyHop
import com.example.model.ProxyProtocol
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.nio.charset.StandardCharsets

object ProxyChainConnector {

    fun connectThroughChain(
        hops: List<ProxyHop>,
        targetHost: String,
        targetPort: Int,
        timeoutMs: Int = 10_000,
        protectSocket: (Socket) -> Boolean = { true },
    ): Socket {
        val activeHops = hops.filter { it.enabled && it.isValid }
        if (activeHops.isEmpty()) {
            throw IOException("No valid proxy hops configured in chain.")
        }

        val firstHop = activeHops.first()
        val socket = Socket()
        try {
            if (!protectSocket(socket)) {
                throw IOException("VpnService failed to protect upstream proxy socket.")
            }
            socket.tcpNoDelay = true
            socket.soTimeout = timeoutMs
            socket.connect(InetSocketAddress(firstHop.host.trim(), firstHop.port), timeoutMs)

            val input = socket.getInputStream()
            val output = socket.getOutputStream()

            for (index in activeHops.indices) {
                val hop = activeHops[index]
                val nextHost = if (index < activeHops.lastIndex) {
                    activeHops[index + 1].host.trim()
                } else {
                    targetHost.trim()
                }
                val nextPort = if (index < activeHops.lastIndex) {
                    activeHops[index + 1].port
                } else {
                    targetPort
                }

                when (hop.protocol) {
                    ProxyProtocol.SOCKS5 -> {
                        performSocks5Handshake(
                            input = input,
                            output = output,
                            hop = hop,
                            destHost = nextHost,
                            destPort = nextPort,
                        )
                    }
                    ProxyProtocol.HTTP_CONNECT -> {
                        performHttpConnectHandshake(
                            input = input,
                            output = output,
                            hop = hop,
                            destHost = nextHost,
                            destPort = nextPort,
                        )
                    }
                }
            }
            socket.soTimeout = 0
            return socket
        } catch (e: Exception) {
            runCatching { socket.close() }
            if (e is IOException) throw e
            throw IOException("Proxy chain error: ${e.message}", e)
        }
    }

    fun probeHop(hop: ProxyHop, timeoutMs: Int = 4_000): HopProbeResult {
        if (!hop.isValid) {
            return HopProbeResult(
                hopId = hop.id,
                reachable = false,
                latencyMs = null,
                detail = "Invalid host or port",
            )
        }
        val socket = Socket()
        val startMs = System.currentTimeMillis()
        return try {
            socket.connect(InetSocketAddress(hop.host.trim(), hop.port), timeoutMs)
            val latency = System.currentTimeMillis() - startMs
            if (hop.protocol == ProxyProtocol.SOCKS5) {
                socket.soTimeout = timeoutMs
                val out = socket.getOutputStream()
                val inp = socket.getInputStream()
                val hasAuth = hop.username.isNotBlank()
                if (hasAuth) {
                    out.write(byteArrayOf(0x05, 0x02, 0x00, 0x02))
                } else {
                    out.write(byteArrayOf(0x05, 0x01, 0x00))
                }
                out.flush()
                val ver = inp.read()
                val method = inp.read()
                if (ver != 0x05 || method == 0xFF || ver < 0) {
                    HopProbeResult(
                        hopId = hop.id,
                        reachable = false,
                        latencyMs = latency,
                        detail = "TCP open, but SOCKS5 handshake rejected (ver=$ver, method=$method)",
                    )
                } else {
                    HopProbeResult(
                        hopId = hop.id,
                        reachable = true,
                        latencyMs = latency,
                        detail = "SOCKS5 ready (${latency}ms)",
                    )
                }
            } else {
                HopProbeResult(
                    hopId = hop.id,
                    reachable = true,
                    latencyMs = latency,
                    detail = "HTTP CONNECT port reachable (${latency}ms)",
                )
            }
        } catch (e: Exception) {
            HopProbeResult(
                hopId = hop.id,
                reachable = false,
                latencyMs = null,
                detail = e.message ?: "Connection failed",
            )
        } finally {
            runCatching { socket.close() }
        }
    }

    internal fun performSocks5Handshake(
        input: InputStream,
        output: OutputStream,
        hop: ProxyHop,
        destHost: String,
        destPort: Int,
    ) {
        val hasAuth = hop.username.isNotEmpty()
        if (hasAuth) {
            output.write(byteArrayOf(0x05, 0x02, 0x00, 0x02))
        } else {
            output.write(byteArrayOf(0x05, 0x01, 0x00))
        }
        output.flush()

        val ver = readExactByte(input)
        val method = readExactByte(input)
        if (ver != 0x05) {
            throw IOException("Hop ${hop.label} returned non-SOCKS5 version $ver")
        }
        if (method == 0xFF) {
            throw IOException("Hop ${hop.label} rejected authentication methods")
        }
        if (method == 0x02) {
            val userBytes = hop.username.toByteArray(StandardCharsets.UTF_8)
            val passBytes = hop.password.toByteArray(StandardCharsets.UTF_8)
            if (userBytes.size > 255 || passBytes.size > 255) {
                throw IOException("SOCKS5 credentials exceed 255 bytes")
            }
            val authPacket = ByteArrayOutputStream()
            authPacket.write(0x01)
            authPacket.write(userBytes.size)
            authPacket.write(userBytes)
            authPacket.write(passBytes.size)
            authPacket.write(passBytes)
            output.write(authPacket.toByteArray())
            output.flush()

            val authVer = readExactByte(input)
            val authStatus = readExactByte(input)
            if (authVer != 0x01 || authStatus != 0x00) {
                throw IOException("Hop ${hop.label} SOCKS5 authentication failed (status=$authStatus)")
            }
        } else if (method != 0x00) {
            throw IOException("Hop ${hop.label} requested unsupported auth method $method")
        }

        val req = ByteArrayOutputStream()
        req.write(0x05) // VER
        req.write(0x01) // CMD: CONNECT
        req.write(0x00) // RSV
        if (PacketCodec.isIpv4Literal(destHost)) {
            req.write(0x01) // ATYP: IPv4
            req.write(PacketCodec.ipv4StringToBytes(destHost))
        } else {
            val hostBytes = destHost.toByteArray(StandardCharsets.UTF_8)
            if (hostBytes.size > 255) throw IOException("Target host too long")
            req.write(0x03) // ATYP: DOMAINNAME
            req.write(hostBytes.size)
            req.write(hostBytes)
        }
        req.write((destPort ushr 8) and 0xFF)
        req.write(destPort and 0xFF)
        output.write(req.toByteArray())
        output.flush()

        val repVer = readExactByte(input)
        val repCode = readExactByte(input)
        readExactByte(input) // RSV
        val atyp = readExactByte(input)
        if (repVer != 0x05 || repCode != 0x00) {
            throw IOException("Hop ${hop.label} SOCKS5 CONNECT failed (code=$repCode)")
        }
        when (atyp) {
            0x01 -> readExactBytes(input, 4)
            0x03 -> {
                val len = readExactByte(input)
                readExactBytes(input, len)
            }
            0x04 -> readExactBytes(input, 16)
            else -> throw IOException("Unknown SOCKS5 address type $atyp")
        }
        readExactBytes(input, 2) // BND.PORT
    }

    internal fun performHttpConnectHandshake(
        input: InputStream,
        output: OutputStream,
        hop: ProxyHop,
        destHost: String,
        destPort: Int,
    ) {
        val sb = StringBuilder()
        sb.append("CONNECT ").append(destHost).append(':').append(destPort).append(" HTTP/1.1\r\n")
        sb.append("Host: ").append(destHost).append(':').append(destPort).append("\r\n")
        if (hop.username.isNotEmpty() || hop.password.isNotEmpty()) {
            val creds = "${hop.username}:${hop.password}".toByteArray(StandardCharsets.UTF_8)
            val encoded = Base64.encodeToString(creds, Base64.NO_WRAP)
            sb.append("Proxy-Authorization: Basic ").append(encoded).append("\r\n")
        }
        sb.append("Proxy-Connection: Keep-Alive\r\n\r\n")
        output.write(sb.toString().toByteArray(StandardCharsets.US_ASCII))
        output.flush()

        val headerRaw = readHttpHeaderBlock(input)
        val statusLine = headerRaw.lineSequence().firstOrNull().orEmpty()
        val parts = statusLine.split(" ")
        val statusCode = parts.getOrNull(1)?.toIntOrNull() ?: 0
        if (statusCode !in 200..299) {
            throw IOException("Hop ${hop.label} HTTP CONNECT failed: $statusLine")
        }
    }

    private fun readHttpHeaderBlock(input: InputStream): String {
        val buf = ByteArrayOutputStream()
        var state = 0
        while (true) {
            val b = input.read()
            if (b < 0) throw IOException("EOF while reading HTTP CONNECT response")
            buf.write(b)
            if (buf.size() > 16384) throw IOException("HTTP CONNECT header too large")
            state = when {
                state == 0 && b == '\r'.code -> 1
                state == 1 && b == '\n'.code -> 2
                state == 2 && b == '\r'.code -> 3
                state == 3 && b == '\n'.code -> break
                else -> 0
            }
        }
        return buf.toString(StandardCharsets.US_ASCII.name())
    }

    private fun readExactByte(input: InputStream): Int {
        val b = input.read()
        if (b < 0) throw IOException("Unexpected EOF from proxy hop")
        return b
    }

    private fun readExactBytes(input: InputStream, count: Int): ByteArray {
        val out = ByteArray(count)
        var offset = 0
        while (offset < count) {
            val read = input.read(out, offset, count - offset)
            if (read < 0) throw IOException("Unexpected EOF from proxy hop")
            offset += read
        }
        return out
    }
}
