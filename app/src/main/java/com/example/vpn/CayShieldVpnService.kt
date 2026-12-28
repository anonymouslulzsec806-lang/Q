package com.example.vpn

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.ProxyInfo
import android.net.VpnService
import android.os.Build
import android.os.ParcelFileDescriptor
import androidx.core.app.NotificationCompat
import com.example.MainActivity
import com.example.R
import com.example.data.ShieldConfigRepository
import com.example.model.PacketEventType
import com.example.model.PacketLogEntry
import com.example.model.ShieldConfiguration
import com.example.model.TunnelSnapshot
import com.example.model.TunnelStatus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.FileInputStream
import java.io.FileOutputStream
import java.net.Socket
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

class CayShieldVpnService : VpnService() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var tunInterface: ParcelFileDescriptor? = null
    private var tunOut: FileOutputStream? = null
    private val tunWriteLock = Any()
    private val running = AtomicBoolean(false)
    private var tunReaderThread: Thread? = null
    private var workerPool: ExecutorService? = null
    private var localProxyServer: LocalProxyServer? = null

    @Volatile
    private var currentConfig: ShieldConfiguration = ShieldConfiguration()

    private val tcpSessions = ConcurrentHashMap<TcpFlowKey, TcpTunnelSession>()

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopVpnInternal()
            stopSelf()
            return START_NOT_STICKY
        }

        serviceScope.launch {
            val loaded = ShieldConfigRepository(applicationContext).getCurrentConfig()
            currentConfig = loaded
            startVpnInternal(loaded)
        }
        return START_STICKY
    }

    override fun onRevoke() {
        appendLog(PacketEventType.INFO, "VPN permission revoked by system")
        stopVpnInternal()
        stopSelf()
        super.onRevoke()
    }

    override fun onDestroy() {
        stopVpnInternal()
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun startVpnInternal(config: ShieldConfiguration) {
        stopVpnInternal(resetState = false)

        val hasProxy = config.hasExitProxy
        val status = if (hasProxy) {
            TunnelStatus.CONNECTED_PROXY_CHAIN
        } else {
            TunnelStatus.CONNECTED_LOCKDOWN
        }

        _tunnelState.value = TunnelSnapshot(
            status = TunnelStatus.CONNECTING,
            routeName = config.activeRoute.displayName,
            activeHops = config.activeHops.size,
            exitHostSummary = buildExitSummary(config),
        )

        val notification = buildNotification(
            title = getString(R.string.app_name),
            text = if (hasProxy) {
                "${config.activeRoute.displayName} • ${config.activeHops.size}-hop proxy active"
            } else {
                "Zero-Leak Lockdown active (no exit proxy configured)"
            },
        )

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE,
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }

        val proxyServer = LocalProxyServer(
            hopsProvider = { currentConfig.activeHops },
            killSwitchProvider = { currentConfig.settings.killSwitchEnabled },
            protectSocket = { socket -> this.protect(socket) },
            onTraffic = { tx, rx ->
                _tunnelState.update {
                    it.copy(bytesTx = it.bytesTx + tx, bytesRx = it.bytesRx + rx)
                }
            },
            onBlockedDrop = { reason ->
                _tunnelState.update { it.copy(killSwitchDropsCount = it.killSwitchDropsCount + 1) }
                appendLog(PacketEventType.KILL_SWITCH_DROP, reason)
            },
        )
        val proxyPort = proxyServer.start()
        localProxyServer = proxyServer

        val builder = Builder()
            .setSession("CayShield")
            .setMtu(1500)
            .addAddress("10.18.0.2", 32)
            .addRoute("0.0.0.0", 0)
            .addDnsServer(config.settings.customDnsServer.ifBlank { "1.1.1.1" })

        if (config.settings.blockIpv6) {
            // Capture all IPv6 traffic into TUN so our packet loop drops it cleanly (prevents IPv6 leaks)
            builder.addAddress("fd00:18::2", 128)
            builder.addRoute("::", 0)
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && hasProxy && proxyPort > 0) {
            builder.setHttpProxy(ProxyInfo.buildDirectProxy("127.0.0.1", proxyPort))
        }

        val pfd = builder.establish()
        if (pfd == null) {
            proxyServer.stop()
            localProxyServer = null
            _tunnelState.update {
                it.copy(
                    status = TunnelStatus.ERROR,
                    lastError = "VPN interface could not be established. Grant VPN permission and try again.",
                )
            }
            appendLog(PacketEventType.ERROR, "VpnService.Builder.establish() returned null")
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return
        }

        tunInterface = pfd
        tunOut = FileOutputStream(pfd.fileDescriptor)
        workerPool = Executors.newCachedThreadPool()
        running.set(true)

        _tunnelState.update {
            it.copy(
                status = status,
                routeName = config.activeRoute.displayName,
                activeHops = config.activeHops.size,
                exitHostSummary = buildExitSummary(config),
                localHttpProxyPort = proxyPort,
                lastError = null,
            )
        }

        appendLog(
            PacketEventType.INFO,
            if (hasProxy) {
                "Tunnel UP (${config.activeHops.size}-hop chain -> ${config.activeHops.last().host}:${config.activeHops.last().port})"
            } else {
                "Tunnel UP in Zero-Leak Lockdown (IPv6 & UDP blocked; add proxy hop in Chain to route outbound traffic)"
            },
        )

        tunReaderThread = Thread({ runTunLoop(pfd) }, "CayShield-TunReader").apply {
            isDaemon = true
            start()
        }
    }

    private fun stopVpnInternal(resetState: Boolean = true) {
        running.set(false)
        tcpSessions.values.forEach { it.close() }
        tcpSessions.clear()
        runCatching { localProxyServer?.stop() }
        localProxyServer = null
        runCatching { tunOut?.close() }
        tunOut = null
        runCatching { tunInterface?.close() }
        tunInterface = null
        runCatching { workerPool?.shutdownNow() }
        workerPool = null
        tunReaderThread = null
        if (resetState) {
            stopForeground(STOP_FOREGROUND_REMOVE)
            _tunnelState.update {
                it.copy(
                    status = TunnelStatus.DISCONNECTED,
                    localHttpProxyPort = 0,
                )
            }
            appendLog(PacketEventType.INFO, "Shield disconnected")
        }
    }

    private fun runTunLoop(pfd: ParcelFileDescriptor) {
        val input = FileInputStream(pfd.fileDescriptor)
        val buffer = ByteArray(32767)
        while (running.get()) {
            val length = try {
                input.read(buffer)
            } catch (_: Exception) {
                if (!running.get()) break
                continue
            }
            if (length <= 0) continue

            val version = PacketCodec.ipVersion(buffer, length)
            if (version == 6) {
                if (currentConfig.settings.blockIpv6) {
                    _tunnelState.update { it.copy(ipv6BlockedCount = it.ipv6BlockedCount + 1) }
                    appendLogThrottled(PacketEventType.IPV6_BLOCKED, "Blocked IPv6 packet (leak shield)")
                }
                continue
            }
            if (version != 4) continue

            val packet = buffer.copyOf(length)
            val ipHeader = PacketCodec.parseIpv4Header(packet, length) ?: continue

            when (ipHeader.protocol) {
                PacketCodec.PROTO_UDP -> handleUdpPacket(packet, ipHeader)
                PacketCodec.PROTO_TCP -> handleTcpPacket(packet, ipHeader)
                else -> {
                    // Drop ICMP / non-TCP protocols cleanly
                }
            }
        }
    }

    private fun handleUdpPacket(packet: ByteArray, ipHeader: PacketCodec.IpHeader) {
        val udp = PacketCodec.parseUdpHeader(packet, ipHeader) ?: return
        if (udp.dstPort == 53 && currentConfig.settings.tunnelDnsOverProxy) {
            val dnsQuery = packet.copyOfRange(udp.payloadOffset, udp.payloadOffset + udp.payloadLength)
            val hops = currentConfig.activeHops
            if (hops.isEmpty()) {
                _tunnelState.update { it.copy(killSwitchDropsCount = it.killSwitchDropsCount + 1) }
                appendLogThrottled(PacketEventType.KILL_SWITCH_DROP, "Blocked raw DNS query (no exit proxy)")
                return
            }
            workerPool?.execute {
                forwardDnsOverProxyTcp(
                    hops = hops,
                    clientIp = ipHeader.srcIp,
                    dnsServerIp = ipHeader.dstIp,
                    clientPort = udp.srcPort,
                    dnsQuery = dnsQuery,
                )
            }
            return
        }

        if (currentConfig.settings.blockWebRtcUdp) {
            _tunnelState.update { it.copy(udpBlockedCount = it.udpBlockedCount + 1) }
            appendLogThrottled(
                PacketEventType.UDP_BLOCKED,
                "Blocked UDP ${ipHeader.dstIpString}:${udp.dstPort} (WebRTC/QUIC guard)",
            )
        }
    }

    private fun forwardDnsOverProxyTcp(
        hops: List<com.example.model.ProxyHop>,
        clientIp: ByteArray,
        dnsServerIp: ByteArray,
        clientPort: Int,
        dnsQuery: ByteArray,
    ) {
        val resolverIp = currentConfig.settings.customDnsServer.ifBlank { "1.1.1.1" }
        var socket: Socket? = null
        try {
            socket = ProxyChainConnector.connectThroughChain(
                hops = hops,
                targetHost = resolverIp,
                targetPort = 53,
                timeoutMs = 8_000,
                protectSocket = { s -> this.protect(s) },
            )
            socket.soTimeout = 6_000
            val out = DataOutputStream(socket.getOutputStream())
            val inp = DataInputStream(socket.getInputStream())
            out.writeShort(dnsQuery.size)
            out.write(dnsQuery)
            out.flush()

            val respLen = inp.readUnsignedShort()
            if (respLen in 1..4096) {
                val respBytes = ByteArray(respLen)
                inp.readFully(respBytes)
                val replyPacket = PacketCodec.buildIpv4UdpPacket(
                    srcIp = dnsServerIp,
                    dstIp = clientIp,
                    srcPort = 53,
                    dstPort = clientPort,
                    payload = respBytes,
                )
                writeToTun(replyPacket)
                _tunnelState.update {
                    it.copy(
                        dnsTunneledCount = it.dnsTunneledCount + 1,
                        bytesTx = it.bytesTx + dnsQuery.size,
                        bytesRx = it.bytesRx + respLen,
                    )
                }
                appendLogThrottled(PacketEventType.DNS_TUNNELED, "DNS over TCP proxied via $resolverIp")
            }
        } catch (e: Exception) {
            if (currentConfig.settings.killSwitchEnabled) {
                _tunnelState.update { it.copy(killSwitchDropsCount = it.killSwitchDropsCount + 1) }
                appendLogThrottled(PacketEventType.KILL_SWITCH_DROP, "DNS dropped by kill-switch: ${e.message}")
            }
        } finally {
            runCatching { socket?.close() }
        }
    }

    private fun handleTcpPacket(packet: ByteArray, ipHeader: PacketCodec.IpHeader) {
        val tcp = PacketCodec.parseTcpHeader(packet, ipHeader) ?: return
        val key = TcpFlowKey(
            srcIp = ipHeader.srcIpString,
            srcPort = tcp.srcPort,
            dstIp = ipHeader.dstIpString,
            dstPort = tcp.dstPort,
        )

        val hops = currentConfig.activeHops
        if (hops.isEmpty()) {
            // Lockdown: send RST immediately so no TCP traffic leaks outside VPN
            if (!tcp.hasFlag(PacketCodec.TCP_RST)) {
                val rstPacket = PacketCodec.buildIpv4TcpPacket(
                    srcIp = ipHeader.dstIp,
                    dstIp = ipHeader.srcIp,
                    srcPort = tcp.dstPort,
                    dstPort = tcp.srcPort,
                    seqNum = tcp.ackNum,
                    ackNum = (tcp.seqNum + tcp.payloadLength + if (tcp.hasFlag(PacketCodec.TCP_SYN)) 1 else 0) and 0xFFFFFFFFL,
                    flags = PacketCodec.TCP_RST or PacketCodec.TCP_ACK,
                )
                writeToTun(rstPacket)
                _tunnelState.update { it.copy(killSwitchDropsCount = it.killSwitchDropsCount + 1) }
                appendLogThrottled(
                    PacketEventType.KILL_SWITCH_DROP,
                    "Lockdown blocked TCP ${key.dstIp}:${key.dstPort}",
                )
            }
            return
        }

        if (tcp.hasFlag(PacketCodec.TCP_SYN) && !tcp.hasFlag(PacketCodec.TCP_ACK)) {
            tcpSessions.remove(key)?.close()
            val session = TcpTunnelSession(
                key = key,
                clientIp = ipHeader.srcIp,
                remoteIp = ipHeader.dstIp,
                clientPort = tcp.srcPort,
                remotePort = tcp.dstPort,
                initialClientSeq = tcp.seqNum,
                hops = hops,
            )
            tcpSessions[key] = session
            session.start()
            return
        }

        val session = tcpSessions[key]
        if (session == null) {
            if (!tcp.hasFlag(PacketCodec.TCP_RST)) {
                val rst = PacketCodec.buildIpv4TcpPacket(
                    srcIp = ipHeader.dstIp,
                    dstIp = ipHeader.srcIp,
                    srcPort = tcp.dstPort,
                    dstPort = tcp.srcPort,
                    seqNum = tcp.ackNum,
                    ackNum = (tcp.seqNum + tcp.payloadLength) and 0xFFFFFFFFL,
                    flags = PacketCodec.TCP_RST or PacketCodec.TCP_ACK,
                )
                writeToTun(rst)
            }
            return
        }

        if (tcp.hasFlag(PacketCodec.TCP_RST)) {
            tcpSessions.remove(key)?.close()
            return
        }

        if (tcp.payloadLength > 0) {
            val payload = packet.copyOfRange(tcp.payloadOffset, tcp.payloadOffset + tcp.payloadLength)
            session.onClientPayload(tcp.seqNum, payload)
        }

        if (tcp.hasFlag(PacketCodec.TCP_FIN)) {
            session.onClientFin(tcp.seqNum + tcp.payloadLength)
        }
    }

    private inner class TcpTunnelSession(
        private val key: TcpFlowKey,
        private val clientIp: ByteArray,
        private val remoteIp: ByteArray,
        private val clientPort: Int,
        private val remotePort: Int,
        initialClientSeq: Long,
        private val hops: List<com.example.model.ProxyHop>,
    ) {
        private var upstreamSocket: Socket? = null
        private val closed = AtomicBoolean(false)

        @Volatile
        private var clientNextSeq: Long = (initialClientSeq + 1L) and 0xFFFFFFFFL

        private var serverSeq: Long = (System.nanoTime() and 0x7FFFFFFFL)

        fun start() {
            workerPool?.execute {
                try {
                    val sock = ProxyChainConnector.connectThroughChain(
                        hops = hops,
                        targetHost = key.dstIp,
                        targetPort = key.dstPort,
                        timeoutMs = 10_000,
                        protectSocket = { s -> this@CayShieldVpnService.protect(s) },
                    )
                    if (closed.get() || !running.get()) {
                        runCatching { sock.close() }
                        return@execute
                    }
                    upstreamSocket = sock
                    _tunnelState.update { it.copy(tcpProxiedCount = it.tcpProxiedCount + 1) }
                    appendLogThrottled(PacketEventType.TCP_PROXIED, "Proxied TCP ${key.dstIp}:${key.dstPort}")

                    // Send SYN+ACK to TUN
                    val synAck = PacketCodec.buildIpv4TcpPacket(
                        srcIp = remoteIp,
                        dstIp = clientIp,
                        srcPort = remotePort,
                        dstPort = clientPort,
                        seqNum = serverSeq,
                        ackNum = clientNextSeq,
                        flags = PacketCodec.TCP_SYN or PacketCodec.TCP_ACK,
                    )
                    serverSeq = (serverSeq + 1L) and 0xFFFFFFFFL
                    writeToTun(synAck)

                    // Relay upstream -> TUN
                    val inp = sock.getInputStream()
                    val readBuf = ByteArray(1380)
                    while (!closed.get() && running.get()) {
                        val n = inp.read(readBuf)
                        if (n <= 0) break
                        val chunk = readBuf.copyOf(n)
                        val dataPkt = PacketCodec.buildIpv4TcpPacket(
                            srcIp = remoteIp,
                            dstIp = clientIp,
                            srcPort = remotePort,
                            dstPort = clientPort,
                            seqNum = serverSeq,
                            ackNum = clientNextSeq,
                            flags = PacketCodec.TCP_PSH or PacketCodec.TCP_ACK,
                            payload = chunk,
                        )
                        serverSeq = (serverSeq + n.toLong()) and 0xFFFFFFFFL
                        writeToTun(dataPkt)
                        _tunnelState.update { it.copy(bytesRx = it.bytesRx + n.toLong()) }
                    }

                    if (!closed.get() && running.get()) {
                        val finAck = PacketCodec.buildIpv4TcpPacket(
                            srcIp = remoteIp,
                            dstIp = clientIp,
                            srcPort = remotePort,
                            dstPort = clientPort,
                            seqNum = serverSeq,
                            ackNum = clientNextSeq,
                            flags = PacketCodec.TCP_FIN or PacketCodec.TCP_ACK,
                        )
                        serverSeq = (serverSeq + 1L) and 0xFFFFFFFFL
                        writeToTun(finAck)
                    }
                } catch (e: Exception) {
                    if (currentConfig.settings.killSwitchEnabled) {
                        _tunnelState.update { it.copy(killSwitchDropsCount = it.killSwitchDropsCount + 1) }
                        appendLogThrottled(
                            PacketEventType.KILL_SWITCH_DROP,
                            "Kill-Switch reset ${key.dstIp}:${key.dstPort}: ${e.message}",
                        )
                    }
                    val rst = PacketCodec.buildIpv4TcpPacket(
                        srcIp = remoteIp,
                        dstIp = clientIp,
                        srcPort = remotePort,
                        dstPort = clientPort,
                        seqNum = serverSeq,
                        ackNum = clientNextSeq,
                        flags = PacketCodec.TCP_RST or PacketCodec.TCP_ACK,
                    )
                    writeToTun(rst)
                } finally {
                    tcpSessions.remove(key)
                    close()
                }
            }
        }

        fun onClientPayload(seqNum: Long, payload: ByteArray) {
            if (closed.get()) return
            if (seqNum != clientNextSeq) {
                // Re-ack expected sequence if out-of-order/retransmitted
                val ack = PacketCodec.buildIpv4TcpPacket(
                    srcIp = remoteIp,
                    dstIp = clientIp,
                    srcPort = remotePort,
                    dstPort = clientPort,
                    seqNum = serverSeq,
                    ackNum = clientNextSeq,
                    flags = PacketCodec.TCP_ACK,
                )
                writeToTun(ack)
                return
            }
            val sock = upstreamSocket ?: return
            clientNextSeq = (clientNextSeq + payload.size.toLong()) and 0xFFFFFFFFL
            workerPool?.execute {
                try {
                    sock.getOutputStream().write(payload)
                    sock.getOutputStream().flush()
                    _tunnelState.update { it.copy(bytesTx = it.bytesTx + payload.size.toLong()) }
                    val ack = PacketCodec.buildIpv4TcpPacket(
                        srcIp = remoteIp,
                        dstIp = clientIp,
                        srcPort = remotePort,
                        dstPort = clientPort,
                        seqNum = serverSeq,
                        ackNum = clientNextSeq,
                        flags = PacketCodec.TCP_ACK,
                    )
                    writeToTun(ack)
                } catch (_: Exception) {
                    close()
                }
            }
        }

        fun onClientFin(finSeqEnd: Long) {
            if (closed.get()) return
            clientNextSeq = (finSeqEnd + 1L) and 0xFFFFFFFFL
            val ack = PacketCodec.buildIpv4TcpPacket(
                srcIp = remoteIp,
                dstIp = clientIp,
                srcPort = remotePort,
                dstPort = clientPort,
                seqNum = serverSeq,
                ackNum = clientNextSeq,
                flags = PacketCodec.TCP_ACK,
            )
            writeToTun(ack)
            runCatching { upstreamSocket?.shutdownOutput() }
        }

        fun close() {
            if (closed.getAndSet(true)) return
            runCatching { upstreamSocket?.close() }
            upstreamSocket = null
        }
    }

    private data class TcpFlowKey(
        val srcIp: String,
        val srcPort: Int,
        val dstIp: String,
        val dstPort: Int,
    )

    private fun writeToTun(packet: ByteArray) {
        synchronized(tunWriteLock) {
            runCatching {
                tunOut?.write(packet)
            }
        }
    }

    private fun buildExitSummary(config: ShieldConfiguration): String {
        val hops = config.activeHops
        return if (hops.isEmpty()) {
            "No Exit Proxy (Lockdown Mode)"
        } else {
            hops.joinToString(" → ") { "${it.host}:${it.port}" }
        }
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                getString(R.string.vpn_notification_channel_name),
                NotificationManager.IMPORTANCE_LOW,
            ).apply {
                description = getString(R.string.vpn_notification_channel_desc)
            }
            val nm = getSystemService(NotificationManager::class.java)
            nm?.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(title: String, text: String): Notification {
        val launchIntent = Intent(this, MainActivity::class.java)
        val openPending = PendingIntent.getActivity(
            this,
            1,
            launchIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val stopIntent = Intent(this, CayShieldVpnService::class.java).apply { action = ACTION_STOP }
        val stopPending = PendingIntent.getService(
            this,
            2,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle(title)
            .setContentText(text)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setOngoing(true)
            .setContentIntent(openPending)
            .addAction(0, getString(R.string.action_disconnect), stopPending)
            .build()
    }

    companion object {
        const val ACTION_START = "com.example.vpn.ACTION_START"
        const val ACTION_STOP = "com.example.vpn.ACTION_STOP"
        private const val CHANNEL_ID = "cayshield_vpn_channel"
        private const val NOTIFICATION_ID = 4101

        private val _tunnelState = MutableStateFlow(TunnelSnapshot())
        val tunnelState: StateFlow<TunnelSnapshot> = _tunnelState.asStateFlow()

        private val logIdGen = AtomicLong(1L)
        private val lastTypeLogMs = ConcurrentHashMap<PacketEventType, Long>()

        fun appendLog(type: PacketEventType, summary: String) {
            val entry = PacketLogEntry(
                id = logIdGen.getAndIncrement(),
                timestampMs = System.currentTimeMillis(),
                type = type,
                summary = summary,
            )
            _tunnelState.update { current ->
                current.copy(packetLogs = (listOf(entry) + current.packetLogs).take(60))
            }
        }

        fun appendLogThrottled(type: PacketEventType, summary: String) {
            val now = System.currentTimeMillis()
            val prev = lastTypeLogMs[type] ?: 0L
            if (now - prev >= 1_200L) {
                lastTypeLogMs[type] = now
                appendLog(type, summary)
            }
        }

        fun startService(context: Context) {
            val intent = Intent(context, CayShieldVpnService::class.java).apply {
                action = ACTION_START
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        fun stopService(context: Context) {
            val intent = Intent(context, CayShieldVpnService::class.java).apply {
                action = ACTION_STOP
            }
            context.startService(intent)
        }
    }
}
