package net.hostspal.android.dns

import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import kotlin.concurrent.thread

class PlainDnsTest {
    private val loopback = InetAddress.getLoopbackAddress()
    private val server = DatagramSocket(0, loopback)
    private val stranger = DatagramSocket(0, loopback)
    private val query = DnsMessage.buildQuery(0x1234, "bank.example", DnsMessage.TYPE_A)

    @After fun close() { server.close(); stranger.close() }

    private fun answer(q: ByteArray, lastByte: Int): ByteArray =
        DnsMessage.redirectResponse(q, DnsMessage.parseQuery(q)!!, byteArrayOf(10, 0, 0, lastByte.toByte()), false)

    private fun serve(reply: (DatagramPacket, ByteArray) -> Unit) {
        thread(isDaemon = true) {
            val dp = DatagramPacket(ByteArray(1500), 1500)
            runCatching { server.receive(dp); reply(dp, dp.data.copyOf(dp.length)) }
        }
    }

    private fun DatagramSocket.reply(to: DatagramPacket, data: ByteArray) =
        send(DatagramPacket(data, data.size, to.address, to.port))

    private fun ask(timeout: Int = 3000) = PlainDns.ask(query, loopback, timeout, server.localPort)

    @Test fun forgedAnswersAreSkipped() {
        val real = answer(query, 1)
        serve { from, q ->
            stranger.reply(from, answer(q, 66))                                                       // other sender
            server.reply(from, answer(q, 66).also { it[0] = 0x55 })                                   // other ID
            server.reply(from, answer(DnsMessage.buildQuery(0x1234, "evil.example", 1), 66))          // other question
            server.reply(from, byteArrayOf(0x12, 0x34))                                               // no DNS at all
            server.reply(from, real)
        }
        assertArrayEquals(real, ask())
    }

    @Test fun onlyForgedAnswersMeansNoAnswer() {
        serve { from, q -> stranger.reply(from, answer(q, 66)) }
        assertNull(ask(400))
    }

    @Test fun nameMayComeBackInOtherCase() {
        val real = answer(DnsMessage.buildQuery(0x1234, "BANK.Example", 1), 1)
        serve { from, _ -> server.reply(from, real) }
        assertArrayEquals(real, ask())
    }

    @Test fun errorWithoutQuestionCounts() {
        val error = byteArrayOf(0x12, 0x34, 0x81.toByte(), 0x82.toByte(), 0, 0, 0, 0, 0, 0, 0, 0)
        assertEquals(true, DnsMessage.isAnswerTo(query, error, 12))
        assertEquals("NOERROR needs the question", false, DnsMessage.isAnswerTo(query, error.copyOf().also { it[3] = 0x80.toByte() }, 12))
    }
}
