package net.hostspal.android.dns

/** An IP packet with a UDP datagram, as read from and written to the tun interface. */
class UdpPacket(
    val ipv6: Boolean,
    val srcAddr: ByteArray,
    val dstAddr: ByteArray,
    val srcPort: Int,
    val dstPort: Int,
    val payload: ByteArray,
) {
    /** The reply to this datagram, carrying [data]. */
    fun reply(data: ByteArray): ByteArray = build(ipv6, dstAddr, srcAddr, dstPort, srcPort, data)

    companion object {
        private const val PROTO_UDP = 17
        /** An IPv4 packet has at most 65535 bytes, headers included. */
        const val MAX_PAYLOAD = 65535 - 20 - 8

        /** Null for anything but a complete, unfragmented UDP datagram. */
        fun parse(buf: ByteArray, length: Int): UdpPacket? {
            if (length < 1) return null
            return when ((buf[0].toInt() and 0xF0) shr 4) {
                4 -> parseV4(buf, length)
                6 -> parseV6(buf, length)
                else -> null
            }
        }

        private fun parseV4(b: ByteArray, length: Int): UdpPacket? {
            if (length < 20) return null
            val ihl = (b[0].toInt() and 0x0F) * 4
            if (ihl < 20 || length < ihl + 8) return null
            if (b[9].toInt() and 0xFF != PROTO_UDP) return null
            val fragment = DnsMessage.u16(b, 6)
            if (fragment and 0x3FFF != 0) return null          // MF flag or fragment offset: not handled
            val total = minOf(DnsMessage.u16(b, 2), length)
            return udp(false, b.copyOfRange(12, 16), b.copyOfRange(16, 20), b, ihl, total)
        }

        private fun parseV6(b: ByteArray, length: Int): UdpPacket? {
            if (length < 48) return null
            if (b[6].toInt() and 0xFF != PROTO_UDP) return null  // extension headers are not handled
            val total = minOf(40 + DnsMessage.u16(b, 4), length)
            return udp(true, b.copyOfRange(8, 24), b.copyOfRange(24, 40), b, 40, total)
        }

        private fun udp(v6: Boolean, src: ByteArray, dst: ByteArray, b: ByteArray, off: Int, total: Int): UdpPacket? {
            if (total < off + 8) return null
            val udpLen = DnsMessage.u16(b, off + 4)
            if (udpLen < 8 || off + udpLen > total) return null
            return UdpPacket(
                v6, src, dst,
                DnsMessage.u16(b, off), DnsMessage.u16(b, off + 2),
                b.copyOfRange(off + 8, off + udpLen),
            )
        }

        fun build(v6: Boolean, src: ByteArray, dst: ByteArray, srcPort: Int, dstPort: Int, data: ByteArray): ByteArray {
            val udpLen = 8 + data.size
            val ipLen = if (v6) 40 else 20
            val out = ByteArray(ipLen + udpLen)
            if (v6) {
                out[0] = 0x60
                put16(out, 4, udpLen)
                out[6] = PROTO_UDP.toByte()
                out[7] = 64                                   // hop limit
                System.arraycopy(src, 0, out, 8, 16)
                System.arraycopy(dst, 0, out, 24, 16)
            } else {
                out[0] = 0x45
                put16(out, 2, ipLen + udpLen)
                put16(out, 6, 0x4000)                         // don't fragment
                out[8] = 64                                   // TTL
                out[9] = PROTO_UDP.toByte()
                System.arraycopy(src, 0, out, 12, 4)
                System.arraycopy(dst, 0, out, 16, 4)
                put16(out, 10, checksum(out, 0, 20, 0))
            }
            put16(out, ipLen, srcPort)
            put16(out, ipLen + 2, dstPort)
            put16(out, ipLen + 4, udpLen)
            System.arraycopy(data, 0, out, ipLen + 8, data.size)

            // Checksum over pseudo header and datagram
            var sum = sumWords(src, 0, src.size) + sumWords(dst, 0, dst.size) + PROTO_UDP + udpLen
            sum = sumWords(out, ipLen, udpLen, sum)
            var c = fold(sum).inv() and 0xFFFF
            if (c == 0) c = 0xFFFF
            put16(out, ipLen + 6, c)
            return out
        }

        /** Internet checksum (RFC 1071). */
        fun checksum(b: ByteArray, off: Int, len: Int, initial: Long): Int =
            fold(sumWords(b, off, len, initial)).inv() and 0xFFFF

        private fun sumWords(b: ByteArray, off: Int, len: Int, initial: Long = 0): Long {
            var sum = initial
            var i = off
            val end = off + len
            while (i + 1 < end) {
                sum += ((b[i].toInt() and 0xFF) shl 8 or (b[i + 1].toInt() and 0xFF)).toLong()
                i += 2
            }
            if (i < end) sum += ((b[i].toInt() and 0xFF) shl 8).toLong()
            return sum
        }

        private fun fold(s: Long): Int {
            var sum = s
            while (sum shr 16 != 0L) sum = (sum and 0xFFFF) + (sum shr 16)
            return sum.toInt()
        }

        private fun put16(b: ByteArray, i: Int, v: Int) {
            b[i] = (v shr 8).toByte(); b[i + 1] = v.toByte()
        }
    }
}
