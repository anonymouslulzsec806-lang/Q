package com.example.vpn

import java.net.Inet4Address
import java.net.InetAddress

object PacketCodec {
    const val PROTO_ICMP = 1
    const val PROTO_TCP = 6
    const val PROTO_UDP = 17

    const val TCP_FIN = 0x01
    const val TCP_SYN = 0x02
    const val TCP_RST = 0x04
    const val TCP_PSH = 0x08
    const val TCP_ACK = 0x10

    data class IpHeader(
        val version: Int,
        val ihlBytes: Int,
        val totalLength: Int,
        val protocol: Int,
        val srcIp: ByteArray,
        val dstIp: ByteArray,
    ) {
        val srcIpString: String get() = ipBytesToString(srcIp)
        val dstIpString: String get() = ipBytesToString(dstIp)
    }

    data class UdpHeader(
        val srcPort: Int,
        val dstPort: Int,
        val length: Int,
        val payloadOffset: Int,
        val payloadLength: Int,
    )

    data class TcpHeader(
        val srcPort: Int,
        val dstPort: Int,
        val seqNum: Long,
        val ackNum: Long,
        val headerLengthBytes: Int,
        val flags: Int,
        val windowSize: Int,
        val payloadOffset: Int,
        val payloadLength: Int,
    ) {
        fun hasFlag(flag: Int): Boolean = (flags and flag) != 0
    }

    fun ipVersion(packet: ByteArray, length: Int): Int {
        if (length < 1) return -1
        return (packet[0].toInt() ushr 4) and 0x0F
    }

    fun parseIpv4Header(packet: ByteArray, length: Int): IpHeader? {
        if (length < 20) return null
        val version = (packet[0].toInt() ushr 4) and 0x0F
        if (version != 4) return null
        val ihlBytes = (packet[0].toInt() and 0x0F) * 4
        if (ihlBytes < 20 || length < ihlBytes) return null
        val totalLength = readUInt16(packet, 2).coerceAtMost(length)
        if (totalLength < ihlBytes) return null
        val protocol = packet[9].toInt() and 0xFF
        val srcIp = packet.copyOfRange(12, 16)
        val dstIp = packet.copyOfRange(16, 20)
        return IpHeader(
            version = version,
            ihlBytes = ihlBytes,
            totalLength = totalLength,
            protocol = protocol,
            srcIp = srcIp,
            dstIp = dstIp,
        )
    }

    fun parseUdpHeader(packet: ByteArray, ipHeader: IpHeader): UdpHeader? {
        val offset = ipHeader.ihlBytes
        if (ipHeader.totalLength < offset + 8) return null
        val srcPort = readUInt16(packet, offset)
        val dstPort = readUInt16(packet, offset + 2)
        val udpLen = readUInt16(packet, offset + 4)
        val payloadOffset = offset + 8
        val payloadLength = (ipHeader.totalLength - payloadOffset).coerceAtLeast(0)
        return UdpHeader(
            srcPort = srcPort,
            dstPort = dstPort,
            length = udpLen,
            payloadOffset = payloadOffset,
            payloadLength = payloadLength,
        )
    }

    fun parseTcpHeader(packet: ByteArray, ipHeader: IpHeader): TcpHeader? {
        val offset = ipHeader.ihlBytes
        if (ipHeader.totalLength < offset + 20) return null
        val srcPort = readUInt16(packet, offset)
        val dstPort = readUInt16(packet, offset + 2)
        val seqNum = readUInt32(packet, offset + 4)
        val ackNum = readUInt32(packet, offset + 8)
        val dataOffsetBytes = ((packet[offset + 12].toInt() ushr 4) and 0x0F) * 4
        if (dataOffsetBytes < 20 || ipHeader.totalLength < offset + dataOffsetBytes) return null
        val flags = packet[offset + 13].toInt() and 0x3F
        val windowSize = readUInt16(packet, offset + 14)
        val payloadOffset = offset + dataOffsetBytes
        val payloadLength = (ipHeader.totalLength - payloadOffset).coerceAtLeast(0)
        return TcpHeader(
            srcPort = srcPort,
            dstPort = dstPort,
            seqNum = seqNum,
            ackNum = ackNum,
            headerLengthBytes = dataOffsetBytes,
            flags = flags,
            windowSize = windowSize,
            payloadOffset = payloadOffset,
            payloadLength = payloadLength,
        )
    }

    fun buildIpv4UdpPacket(
        srcIp: ByteArray,
        dstIp: ByteArray,
        srcPort: Int,
        dstPort: Int,
        payload: ByteArray,
    ): ByteArray {
        val udpLength = 8 + payload.size
        val totalLength = 20 + udpLength
        val packet = ByteArray(totalLength)

        writeIpv4Header(
            buffer = packet,
            totalLength = totalLength,
            protocol = PROTO_UDP,
            srcIp = srcIp,
            dstIp = dstIp,
        )

        writeUInt16(packet, 20, srcPort)
        writeUInt16(packet, 22, dstPort)
        writeUInt16(packet, 24, udpLength)
        writeUInt16(packet, 26, 0)
        System.arraycopy(payload, 0, packet, 28, payload.size)

        val udpChecksum = computeTransportChecksum(
            srcIp = srcIp,
            dstIp = dstIp,
            protocol = PROTO_UDP,
            segment = packet,
            segmentOffset = 20,
            segmentLength = udpLength,
        )
        writeUInt16(packet, 26, if (udpChecksum == 0) 0xFFFF else udpChecksum)
        return packet
    }

    fun buildIpv4TcpPacket(
        srcIp: ByteArray,
        dstIp: ByteArray,
        srcPort: Int,
        dstPort: Int,
        seqNum: Long,
        ackNum: Long,
        flags: Int,
        windowSize: Int = 65535,
        payload: ByteArray = ByteArray(0),
    ): ByteArray {
        val tcpHeaderLen = 20
        val tcpSegmentLen = tcpHeaderLen + payload.size
        val totalLength = 20 + tcpSegmentLen
        val packet = ByteArray(totalLength)

        writeIpv4Header(
            buffer = packet,
            totalLength = totalLength,
            protocol = PROTO_TCP,
            srcIp = srcIp,
            dstIp = dstIp,
        )

        val tcpOffset = 20
        writeUInt16(packet, tcpOffset, srcPort)
        writeUInt16(packet, tcpOffset + 2, dstPort)
        writeUInt32(packet, tcpOffset + 4, seqNum)
        writeUInt32(packet, tcpOffset + 8, ackNum)
        packet[tcpOffset + 12] = ((tcpHeaderLen / 4) shl 4).toByte()
        packet[tcpOffset + 13] = (flags and 0x3F).toByte()
        writeUInt16(packet, tcpOffset + 14, windowSize.coerceIn(0, 65535))
        writeUInt16(packet, tcpOffset + 16, 0) // checksum placeholder
        writeUInt16(packet, tcpOffset + 18, 0) // urgent pointer
        if (payload.isNotEmpty()) {
            System.arraycopy(payload, 0, packet, tcpOffset + tcpHeaderLen, payload.size)
        }

        val tcpChecksum = computeTransportChecksum(
            srcIp = srcIp,
            dstIp = dstIp,
            protocol = PROTO_TCP,
            segment = packet,
            segmentOffset = tcpOffset,
            segmentLength = tcpSegmentLen,
        )
        writeUInt16(packet, tcpOffset + 16, tcpChecksum)
        return packet
    }

    private fun writeIpv4Header(
        buffer: ByteArray,
        totalLength: Int,
        protocol: Int,
        srcIp: ByteArray,
        dstIp: ByteArray,
    ) {
        buffer[0] = 0x45.toByte() // Version 4, IHL 5 (20 bytes)
        buffer[1] = 0x00
        writeUInt16(buffer, 2, totalLength)
        writeUInt16(buffer, 4, (System.nanoTime() and 0xFFFF).toInt())
        writeUInt16(buffer, 6, 0x4000) // Don't Fragment
        buffer[8] = 64.toByte() // TTL
        buffer[9] = protocol.toByte()
        writeUInt16(buffer, 10, 0) // Header checksum placeholder
        System.arraycopy(srcIp, 0, buffer, 12, 4)
        System.arraycopy(dstIp, 0, buffer, 16, 4)

        val ipChecksum = computeChecksum(buffer, 0, 20)
        writeUInt16(buffer, 10, ipChecksum)
    }

    fun computeChecksum(data: ByteArray, offset: Int, length: Int): Int {
        var sum = 0L
        var i = offset
        val end = offset + length
        while (i + 1 < end) {
            val word = ((data[i].toInt() and 0xFF) shl 8) or (data[i + 1].toInt() and 0xFF)
            sum += word
            i += 2
        }
        if (i < end) {
            sum += (data[i].toInt() and 0xFF) shl 8
        }
        while ((sum ushr 16) != 0L) {
            sum = (sum and 0xFFFF) + (sum ushr 16)
        }
        return (sum.inv() and 0xFFFF).toInt()
    }

    fun computeTransportChecksum(
        srcIp: ByteArray,
        dstIp: ByteArray,
        protocol: Int,
        segment: ByteArray,
        segmentOffset: Int,
        segmentLength: Int,
    ): Int {
        var sum = 0L
        // Pseudo-header: srcIp (4) + dstIp (4) + zero/proto (2) + length (2)
        for (i in 0 until 4 step 2) {
            sum += ((srcIp[i].toInt() and 0xFF) shl 8) or (srcIp[i + 1].toInt() and 0xFF)
            sum += ((dstIp[i].toInt() and 0xFF) shl 8) or (dstIp[i + 1].toInt() and 0xFF)
        }
        sum += protocol.toLong() and 0xFF
        sum += segmentLength.toLong() and 0xFFFF

        var i = segmentOffset
        val end = segmentOffset + segmentLength
        while (i + 1 < end) {
            val word = ((segment[i].toInt() and 0xFF) shl 8) or (segment[i + 1].toInt() and 0xFF)
            sum += word
            i += 2
        }
        if (i < end) {
            sum += (segment[i].toInt() and 0xFF) shl 8
        }
        while ((sum ushr 16) != 0L) {
            sum = (sum and 0xFFFF) + (sum ushr 16)
        }
        return (sum.inv() and 0xFFFF).toInt()
    }

    fun ipBytesToString(ip: ByteArray): String {
        if (ip.size != 4) return "0.0.0.0"
        return "${ip[0].toInt() and 0xFF}.${ip[1].toInt() and 0xFF}.${ip[2].toInt() and 0xFF}.${ip[3].toInt() and 0xFF}"
    }

    fun isIpv4Literal(host: String): Boolean {
        val parts = host.trim().split(".")
        if (parts.size != 4) return false
        return parts.all { part ->
            val n = part.toIntOrNull() ?: return false
            n in 0..255
        }
    }

    fun ipv4StringToBytes(ip: String): ByteArray {
        val addr = InetAddress.getByName(ip)
        if (addr is Inet4Address) return addr.address
        throw IllegalArgumentException("Not an IPv4 address: $ip")
    }

    private fun readUInt16(data: ByteArray, offset: Int): Int {
        return ((data[offset].toInt() and 0xFF) shl 8) or (data[offset + 1].toInt() and 0xFF)
    }

    private fun readUInt32(data: ByteArray, offset: Int): Long {
        return ((data[offset].toLong() and 0xFF) shl 24) or
            ((data[offset + 1].toLong() and 0xFF) shl 16) or
            ((data[offset + 2].toLong() and 0xFF) shl 8) or
            (data[offset + 3].toLong() and 0xFF)
    }

    private fun writeUInt16(data: ByteArray, offset: Int, value: Int) {
        data[offset] = ((value ushr 8) and 0xFF).toByte()
        data[offset + 1] = (value and 0xFF).toByte()
    }

    private fun writeUInt32(data: ByteArray, offset: Int, value: Long) {
        data[offset] = ((value ushr 24) and 0xFF).toByte()
        data[offset + 1] = ((value ushr 16) and 0xFF).toByte()
        data[offset + 2] = ((value ushr 8) and 0xFF).toByte()
        data[offset + 3] = (value and 0xFF).toByte()
    }
}
