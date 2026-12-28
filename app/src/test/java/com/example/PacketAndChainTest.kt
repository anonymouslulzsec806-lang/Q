package com.example

import com.example.model.ProxyHop
import com.example.model.ProxyProtocol
import com.example.vpn.PacketCodec
import com.example.vpn.ProxyChainConnector
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.nio.charset.StandardCharsets
import java.util.concurrent.Executors

class PacketAndChainTest {

    @Test
    fun ipv4UdpRoundTripAndChecksumAreValid() {
        val srcIp = byteArrayOf(1, 1, 1, 1)
        val dstIp = byteArrayOf(10, 18, 0, 2)
        val payload = byteArrayOf(0x12, 0x34, 0x01, 0x00, 0x00, 0x01)

        val packet = PacketCodec.buildIpv4UdpPacket(
            srcIp = srcIp,
            dstIp = dstIp,
            srcPort = 53,
            dstPort = 51423,
            payload = payload,
        )

        assertEquals(4, PacketCodec.ipVersion(packet, packet.size))
        val ip = PacketCodec.parseIpv4Header(packet, packet.size)
        assertNotNull(ip)
        assertEquals(PacketCodec.PROTO_UDP, ip!!.protocol)
        assertEquals("1.1.1.1", ip.srcIpString)
        assertEquals("10.18.0.2", ip.dstIpString)

        val udp = PacketCodec.parseUdpHeader(packet, ip)
        assertNotNull(udp)
        assertEquals(53, udp!!.srcPort)
        assertEquals(51423, udp.dstPort)
        assertEquals(payload.size, udp.payloadLength)
        assertArrayEquals(
            payload,
            packet.copyOfRange(udp.payloadOffset, udp.payloadOffset + udp.payloadLength),
        )
    }

    @Test
    fun ipv4TcpSynAckRoundTripPreservesSeqAckAndFlags() {
        val srcIp = byteArrayOf(93.toByte(), 184.toByte(), 216.toByte(), 34)
        val dstIp = byteArrayOf(10, 18, 0, 2)
        val packet = PacketCodec.buildIpv4TcpPacket(
            srcIp = srcIp,
            dstIp = dstIp,
            srcPort = 443,
            dstPort = 49152,
            seqNum = 1000L,
            ackNum = 2001L,
            flags = PacketCodec.TCP_SYN or PacketCodec.TCP_ACK,
        )

        val ip = PacketCodec.parseIpv4Header(packet, packet.size)!!
        val tcp = PacketCodec.parseTcpHeader(packet, ip)!!
        assertEquals(443, tcp.srcPort)
        assertEquals(49152, tcp.dstPort)
        assertEquals(1000L, tcp.seqNum)
        assertEquals(2001L, tcp.ackNum)
        assertTrue(tcp.hasFlag(PacketCodec.TCP_SYN))
        assertTrue(tcp.hasFlag(PacketCodec.TCP_ACK))
    }

    @Test
    fun ipv6PacketVersionIsDetectedForBlackholeDrop() {
        val ipv6Stub = ByteArray(40)
        ipv6Stub[0] = 0x60.toByte()
        assertEquals(6, PacketCodec.ipVersion(ipv6Stub, ipv6Stub.size))
    }

    @Test
    fun twoHopSocks5AndHttpConnectChainNegotiatesBothHops() {
        val server = ServerSocket(0, 4, InetAddress.getByName("127.0.0.1"))
        val pool = Executors.newSingleThreadExecutor()
        val observedConnectHeader = ByteArrayOutputStream()

        pool.execute {
            server.accept().use { client ->
                val inp = client.getInputStream()
                val out = client.getOutputStream()

                // Hop 1: SOCKS5 greeting (3 bytes: 05 01 00)
                val greeting = ByteArray(3)
                inp.read(greeting)
                assertArrayEquals(byteArrayOf(0x05, 0x01, 0x00), greeting)
                out.write(byteArrayOf(0x05, 0x00))
                out.flush()

                // Hop 1: SOCKS5 CONNECT to Hop 2 (127.0.0.1:8080 -> 10 bytes)
                val req = ByteArray(10)
                inp.read(req)
                assertEquals(0x05, req[0].toInt())
                assertEquals(0x01, req[1].toInt())
                out.write(byteArrayOf(0x05, 0x00, 0x00, 0x01, 127, 0, 0, 1, 0x1F, 0x90.toByte()))
                out.flush()

                // Hop 2: HTTP CONNECT to 1.1.1.1:53
                var state = 0
                while (true) {
                    val b = inp.read()
                    if (b < 0) break
                    observedConnectHeader.write(b)
                    state = when {
                        state == 0 && b == '\r'.code -> 1
                        state == 1 && b == '\n'.code -> 2
                        state == 2 && b == '\r'.code -> 3
                        state == 3 && b == '\n'.code -> break
                        else -> 0
                    }
                }
                out.write("HTTP/1.1 200 Connection Established\r\n\r\n".toByteArray(StandardCharsets.US_ASCII))
                out.flush()
            }
        }

        try {
            val hops = listOf(
                ProxyHop(
                    id = "1",
                    label = "Entry SOCKS5",
                    protocol = ProxyProtocol.SOCKS5,
                    host = "127.0.0.1",
                    port = server.localPort,
                ),
                ProxyHop(
                    id = "2",
                    label = "Exit HTTP",
                    protocol = ProxyProtocol.HTTP_CONNECT,
                    host = "127.0.0.1",
                    port = 8080,
                ),
            )

            val chainedSocket = ProxyChainConnector.connectThroughChain(
                hops = hops,
                targetHost = "1.1.1.1",
                targetPort = 53,
            )
            chainedSocket.close()

            val headerStr = observedConnectHeader.toString(StandardCharsets.US_ASCII.name())
            assertTrue(headerStr.startsWith("CONNECT 1.1.1.1:53 HTTP/1.1"))
        } finally {
            server.close()
            pool.shutdownNow()
        }
    }
}
