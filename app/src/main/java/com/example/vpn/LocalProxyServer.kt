package com.example.vpn

import com.example.model.ProxyHop
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URI
import java.nio.charset.StandardCharsets
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

class LocalProxyServer(
    private val hopsProvider: () -> List<ProxyHop>,
    private val killSwitchProvider: () -> Boolean,
    private val protectSocket: (Socket) -> Boolean,
    private val onTraffic: (txBytes: Long, rxBytes: Long) -> Unit,
    private val onBlockedDrop: (reason: String) -> Unit,
) {
    private var serverSocket: ServerSocket? = null
    private val running = AtomicBoolean(false)
    private var acceptThread: Thread? = null
    private var pool: ExecutorService? = null

    val localPort: Int
        get() = serverSocket?.localPort ?: 0

    fun start(): Int {
        if (running.getAndSet(true)) return localPort
        val ss = ServerSocket(0, 64, InetAddress.getByName("127.0.0.1"))
        serverSocket = ss
        pool = Executors.newCachedThreadPool()
        acceptThread = Thread({
            while (running.get() && !ss.isClosed) {
                try {
                    val client = ss.accept()
                    pool?.execute { handleClient(client) }
                } catch (_: IOException) {
                    if (!running.get()) break
                }
            }
        }, "CayShield-LocalProxy").apply {
            isDaemon = true
            start()
        }
        return ss.localPort
    }

    fun stop() {
        running.set(false)
        runCatching { serverSocket?.close() }
        serverSocket = null
        runCatching { pool?.shutdownNow() }
        pool = null
        acceptThread = null
    }

    private fun handleClient(client: Socket) {
        var upstream: Socket? = null
        try {
            client.soTimeout = 15_000
            val clientIn = client.getInputStream()
            val clientOut = client.getOutputStream()

            val headerBytes = readHeaderBlock(clientIn) ?: return
            val headerText = headerBytes.toString(StandardCharsets.ISO_8859_1)
            val lines = headerText.split("\r\n")
            val requestLine = lines.firstOrNull().orEmpty()
            val parts = requestLine.split(" ")
            if (parts.size < 3) return

            val method = parts[0].uppercase()
            val targetRaw = parts[1]

            val hops = hopsProvider()
            if (hops.isEmpty()) {
                onBlockedDrop("Local proxy rejected $targetRaw (Lockdown: no exit proxy)")
                sendHttpError(clientOut, 503, "CayShield Lockdown: No Exit Proxy Configured")
                return
            }

            if (method == "CONNECT") {
                val (host, port) = parseHostPort(targetRaw, 443)
                upstream = try {
                    ProxyChainConnector.connectThroughChain(
                        hops = hops,
                        targetHost = host,
                        targetPort = port,
                        protectSocket = protectSocket,
                    )
                } catch (e: Exception) {
                    if (killSwitchProvider()) {
                        onBlockedDrop("Kill-Switch dropped $host:$port (${e.message})")
                    }
                    sendHttpError(clientOut, 502, "Proxy chain failed: ${e.message}")
                    return
                }

                clientOut.write("HTTP/1.1 200 Connection Established\r\n\r\n".toByteArray(StandardCharsets.US_ASCII))
                clientOut.flush()
                client.soTimeout = 0
                relayBidirectional(client, upstream)
            } else {
                val uri = runCatching { URI(targetRaw) }.getOrNull()
                val hostHeader = lines.firstOrNull { it.startsWith("Host:", ignoreCase = true) }
                    ?.substringAfter(":")?.trim()
                val hostPortSource = uri?.authority ?: hostHeader ?: return
                val (host, port) = parseHostPort(hostPortSource, 80)

                upstream = try {
                    ProxyChainConnector.connectThroughChain(
                        hops = hops,
                        targetHost = host,
                        targetPort = port,
                        protectSocket = protectSocket,
                    )
                } catch (e: Exception) {
                    if (killSwitchProvider()) {
                        onBlockedDrop("Kill-Switch dropped $host:$port (${e.message})")
                    }
                    sendHttpError(clientOut, 502, "Proxy chain failed: ${e.message}")
                    return
                }

                val path = buildString {
                    append(uri?.rawPath?.ifEmpty { "/" } ?: targetRaw)
                    if (!uri?.rawQuery.isNullOrEmpty()) {
                        append('?').append(uri?.rawQuery)
                    }
                }
                val rebuilt = StringBuilder()
                rebuilt.append(method).append(' ').append(path).append(' ').append(parts[2]).append("\r\n")
                for (i in 1 until lines.size) {
                    val line = lines[i]
                    if (line.isEmpty()) continue
                    if (line.startsWith("Proxy-Connection:", ignoreCase = true)) continue
                    rebuilt.append(line).append("\r\n")
                }
                rebuilt.append("Connection: close\r\n\r\n")

                val upstreamOut = upstream.getOutputStream()
                val headBytes = rebuilt.toString().toByteArray(StandardCharsets.ISO_8859_1)
                upstreamOut.write(headBytes)
                upstreamOut.flush()
                onTraffic(headBytes.size.toLong(), 0L)
                client.soTimeout = 0
                relayBidirectional(client, upstream)
            }
        } catch (_: Exception) {
            // Connection closed
        } finally {
            runCatching { upstream?.close() }
            runCatching { client.close() }
        }
    }

    private fun relayBidirectional(client: Socket, upstream: Socket) {
        val t1 = Thread({
            pipe(client.getInputStream(), upstream.getOutputStream(), isTx = true)
            runCatching { upstream.shutdownOutput() }
        }, "ProxyRelay-Up")
        val t2 = Thread({
            pipe(upstream.getInputStream(), client.getOutputStream(), isTx = false)
            runCatching { client.shutdownOutput() }
        }, "ProxyRelay-Down")
        t1.start()
        t2.start()
        t1.join()
        t2.join()
    }

    private fun pipe(input: InputStream, output: OutputStream, isTx: Boolean) {
        val buf = ByteArray(16384)
        try {
            while (true) {
                val read = input.read(buf)
                if (read <= 0) break
                output.write(buf, 0, read)
                output.flush()
                if (isTx) onTraffic(read.toLong(), 0L) else onTraffic(0L, read.toLong())
            }
        } catch (_: Exception) {
        }
    }

    private fun readHeaderBlock(input: InputStream): ByteArray? {
        val out = ByteArrayOutputStream()
        var state = 0
        while (true) {
            val b = input.read()
            if (b < 0) return null
            out.write(b)
            if (out.size() > 32768) return null
            state = when {
                state == 0 && b == '\r'.code -> 1
                state == 1 && b == '\n'.code -> 2
                state == 2 && b == '\r'.code -> 3
                state == 3 && b == '\n'.code -> break
                else -> 0
            }
        }
        return out.toByteArray()
    }

    private fun parseHostPort(raw: String, defaultPort: Int): Pair<String, Int> {
        val cleaned = raw.trim()
        if (cleaned.startsWith("[")) {
            val endBracket = cleaned.indexOf(']')
            if (endBracket > 0) {
                val host = cleaned.substring(1, endBracket)
                val port = cleaned.substring(endBracket + 1).removePrefix(":").toIntOrNull() ?: defaultPort
                return host to port
            }
        }
        val colon = cleaned.lastIndexOf(':')
        if (colon > 0) {
            val port = cleaned.substring(colon + 1).toIntOrNull()
            if (port != null) {
                return cleaned.substring(0, colon) to port
            }
        }
        return cleaned to defaultPort
    }

    private fun sendHttpError(out: OutputStream, code: Int, message: String) {
        val body = "$message\n"
        val resp = "HTTP/1.1 $code $message\r\nContent-Type: text/plain\r\nContent-Length: ${body.length}\r\nConnection: close\r\n\r\n$body"
        runCatching {
            out.write(resp.toByteArray(StandardCharsets.US_ASCII))
            out.flush()
        }
    }
}
