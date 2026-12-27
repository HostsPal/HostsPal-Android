package net.hostspal.android.dns

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class DnsPacketTest {

    private val appAddr = byteArrayOf(10, 111, 222.toByte(), 1)
    private val dnsAddr = byteArrayOf(10, 111, 222.toByte(), 2)

    @Test
    fun parsesQuery() {
        val q = DnsMessage.parseQuery(DnsMessage.buildQuery(0x1234, "Ads.Example.com", DnsMessage.TYPE_A))!!
        assertEquals(0x1234, q.id)
        assertEquals("ads.example.com", q.name)
        assertEquals(DnsMessage.TYPE_A, q.type)
        assertEquals(DnsMessage.CLASS_IN, q.qclass)
        assertEquals(12 + 17 + 4, q.questionEnd)
    }

    @Test
    fun rejectsResponsesAndGarbage() {
        val query = DnsMessage.buildQuery(1, "example.com", DnsMessage.TYPE_A)
        val q = DnsMessage.parseQuery(query)!!
        assertNull(DnsMessage.parseQuery(DnsMessage.blockedResponse(query, q)))  // QR bit set
        assertNull(DnsMessage.parseQuery(ByteArray(5)))
        assertNull(DnsMessage.parseQuery(query.copyOf(20)))                      // name cut off
    }

    @Test
    fun blockedAAnswersWithZeroAddress() {
        val query = DnsMessage.buildQuery(7, "ads.example.com", DnsMessage.TYPE_A)
        val q = DnsMessage.parseQuery(query)!!
        val r = DnsMessage.blockedResponse(query, q)
        assertEquals(7, DnsMessage.u16(r, 0))
        val flags = DnsMessage.u16(r, 2)
        assertEquals(0x8000, flags and 0x8000)      // response
        assertEquals(0x0100, flags and 0x0100)      // RD copied
        assertEquals(0, flags and 0xF)              // NOERROR
        assertEquals(1, DnsMessage.u16(r, 6))       // one answer
        val a = q.questionEnd
        assertEquals(0xC00C, DnsMessage.u16(r, a))
        assertEquals(DnsMessage.TYPE_A, DnsMessage.u16(r, a + 2))
        assertEquals(4, DnsMessage.u16(r, a + 10))
        assertArrayEquals(ByteArray(4), r.copyOfRange(a + 12, a + 16))
        assertEquals(a + 16, r.size)
    }

    @Test
    fun blockedOtherTypesGetNxdomain() {
        val query = DnsMessage.buildQuery(9, "ads.example.com", 65)   // HTTPS record
        val q = DnsMessage.parseQuery(query)!!
        val r = DnsMessage.blockedResponse(query, q)
        assertEquals(3, DnsMessage.u16(r, 2) and 0xF)
        assertEquals(0, DnsMessage.u16(r, 6))
    }

    @Test
    fun redirectAnswersMatchingFamilyOnly() {
        val addr = byteArrayOf(192.toByte(), 168.toByte(), 178.toByte(), 20)
        val qa = DnsMessage.buildQuery(1, "nas.home", DnsMessage.TYPE_A)
        val ra = DnsMessage.redirectResponse(qa, DnsMessage.parseQuery(qa)!!, addr, ipv6 = false)
        assertArrayEquals(addr, ra.copyOfRange(ra.size - 4, ra.size))
        val q6 = DnsMessage.buildQuery(2, "nas.home", DnsMessage.TYPE_AAAA)
        val r6 = DnsMessage.redirectResponse(q6, DnsMessage.parseQuery(q6)!!, addr, ipv6 = false)
        assertEquals(0, DnsMessage.u16(r6, 6))
        assertEquals(0, DnsMessage.u16(r6, 2) and 0xF)
    }

    @Test
    fun udpRoundTripV4WithValidChecksums() {
        val dns = DnsMessage.buildQuery(42, "example.com", DnsMessage.TYPE_A)
        val ip = UdpPacket.build(false, appAddr, dnsAddr, 40000, 53, dns)
        assertEquals(0, UdpPacket.checksum(ip, 0, 20, 0))           // header checksum verifies to 0
        val p = UdpPacket.parse(ip, ip.size)!!
        assertEquals(40000, p.srcPort)
        assertEquals(53, p.dstPort)
        assertArrayEquals(dns, p.payload)

        val reply = p.reply(byteArrayOf(1, 2, 3))
        val back = UdpPacket.parse(reply, reply.size)!!
        assertArrayEquals(dnsAddr, back.srcAddr)
        assertArrayEquals(appAddr, back.dstAddr)
        assertEquals(53, back.srcPort)
        assertEquals(40000, back.dstPort)
        assertArrayEquals(byteArrayOf(1, 2, 3), back.payload)
        assertUdpChecksumValid(reply, 20, appAddr.size)
    }

    @Test
    fun udpRoundTripV6() {
        val src = ByteArray(16).also { it[0] = 0xfd.toByte(); it[15] = 1 }
        val dst = ByteArray(16).also { it[0] = 0xfd.toByte(); it[15] = 2 }
        val ip = UdpPacket.build(true, src, dst, 1234, 53, byteArrayOf(9, 9))
        val p = UdpPacket.parse(ip, ip.size)!!
        assertEquals(53, p.dstPort)
        assertArrayEquals(byteArrayOf(9, 9), p.payload)
        assertUdpChecksumValid(ip, 40, 16)
    }

    @Test
    fun ignoresTcpAndTruncatedPackets() {
        val ip = UdpPacket.build(false, appAddr, dnsAddr, 1, 53, ByteArray(10))
        val tcp = ip.copyOf().also { it[9] = 6 }
        assertNull(UdpPacket.parse(tcp, tcp.size))
        assertNull(UdpPacket.parse(ip, 25))
        assertNotNull(UdpPacket.parse(ip, ip.size))
    }

    /** A correct packet sums to 0. */
    private fun assertUdpChecksumValid(packet: ByteArray, ipLen: Int, addrLen: Int) {
        val srcOff = if (ipLen == 20) 12 else 8
        val pseudo = ByteArray(addrLen * 2 + 4)
        System.arraycopy(packet, srcOff, pseudo, 0, addrLen * 2)
        val udpLen = packet.size - ipLen
        pseudo[addrLen * 2 + 1] = 17
        pseudo[addrLen * 2 + 2] = (udpLen shr 8).toByte()
        pseudo[addrLen * 2 + 3] = udpLen.toByte()
        val all = pseudo + packet.copyOfRange(ipLen, packet.size)
        assertEquals(0, UdpPacket.checksum(all, 0, all.size, 0))
    }
}
