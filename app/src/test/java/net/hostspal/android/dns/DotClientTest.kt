package net.hostspal.android.dns

import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.concurrent.thread

class DotClientTest {
    private val loopback = InetAddress.getLoopbackAddress()
    private val server = ServerSocket(0, 50, loopback)
    private val connects = AtomicInteger()
    private val time = AtomicLong(1_000_000)
    @Volatile private var reachable = true

    /** Without TLS: the TLS part is covered by [live]. */
    private val client = DotClient({ time.get() }) { _, _ ->
        connects.incrementAndGet()
        if (!reachable) throw IOException("blocked")
        Socket(loopback, server.localPort)
    }

    @After fun close() { client.reset(); server.close() }

    private fun query(name: String, id: Int): ByteArray {
        val labels = name.split('.').flatMap { l -> listOf(l.length.toByte()) + l.map { it.code.toByte() } }
        return byteArrayOf((id shr 8).toByte(), id.toByte(), 1, 0, 0, 1, 0, 0, 0, 0, 0, 0) +
            labels.toByteArray() + byteArrayOf(0, 0, 1, 0, 1)
    }

    private fun serve(handler: (connection: Int, input: DataInputStream, output: DataOutputStream) -> Unit) {
        thread(isDaemon = true) {
            var n = 0
            try {
                while (true) {
                    val s = server.accept()
                    val c = ++n
                    thread(isDaemon = true) {
                        try { s.use { handler(c, DataInputStream(it.getInputStream()), DataOutputStream(it.getOutputStream())) } } catch (_: IOException) { }
                    }
                }
            } catch (_: IOException) { }
        }
    }

    private fun DataInputStream.message() = ByteArray(readUnsignedShort()).also { readFully(it) }
    private fun DataOutputStream.message(b: ByteArray) { writeShort(b.size); write(b); flush() }
    private fun ask(q: ByteArray) = client.query("test", listOf(loopback), q)

    @Test fun manyQueriesShareOneConnection() {
        // Answers in reverse order: each must still reach the right question
        serve { _, i, o -> while (true) List(8) { i.message() }.reversed().forEach { o.message(it) } }
        val pool = Executors.newFixedThreadPool(8)
        val results = (0 until 64).map { n ->
            val q = query("host$n.example", 7)       // the same ID everywhere, like different apps
            q to pool.submit<DotClient.Result> { ask(q) }
        }
        results.forEach { (q, f) -> assertArrayEquals(q, (f.get(20, TimeUnit.SECONDS) as DotClient.Result.Answer).data) }
        assertEquals(1, connects.get())
        pool.shutdown()
    }

    @Test fun newConnectionAfterServerClosed() {
        serve { _, i, o -> o.message(i.message()) }     // one answer, then closed
        repeat(3) { assertTrue(ask(query("a$it.example", it)) is DotClient.Result.Answer) }
        assertEquals(3, connects.get())
    }

    @Test fun deadConnectionIsReplaced() {
        serve { c, i, o ->
            if (c == 1) { o.message(i.message()); while (true) i.message() }     // falls silent
            else while (true) o.message(i.message())
        }
        assertTrue(ask(query("a.example", 1)) is DotClient.Result.Answer)
        assertTrue(ask(query("b.example", 2)) is DotClient.Result.Answer)
        assertEquals(2, connects.get())
    }

    @Test fun slowNameIsNoReasonToAskUnencrypted() {
        serve { _, i, _ -> while (true) i.message() }
        assertEquals(DotClient.Result.NoAnswer, ask(query("a.example", 1)))
    }

    @Test fun blockedNetworkIsRetriedLater() {
        serve { _, i, o -> while (true) o.message(i.message()) }
        reachable = false
        client.plainWorked(ask(query("a.example", 1)) as DotClient.Result.Unavailable)
        val tried = connects.get()
        assertTrue(ask(query("b.example", 2)) is DotClient.Result.Unavailable)
        assertEquals("no attempt while blocked", tried, connects.get())

        reachable = true
        time.addAndGet(6 * 60_000L)
        val end = System.nanoTime() + 5_000_000_000
        while (ask(query("c.example", 3)) !is DotClient.Result.Answer && System.nanoTime() < end) Thread.sleep(20)
        assertTrue(ask(query("d.example", 4)) is DotClient.Result.Answer)
    }

    @Test fun networkChangeStartsOver() {
        serve { _, i, o -> while (true) o.message(i.message()) }
        reachable = false
        val old = ask(query("a.example", 1)) as DotClient.Result.Unavailable
        client.plainWorked(old)
        reachable = true
        client.reset()
        client.plainWorked(old)     // a late answer from the old network changes nothing
        assertTrue(ask(query("b.example", 2)) is DotClient.Result.Answer)
    }

    @Test fun knownServers() {
        assertEquals("security.cloudflare-dns.com", DotServers.target("1.1.1.2,1.0.0.2")?.host)
        assertEquals(2, DotServers.target("1.1.1.2, 1.0.0.2")?.addresses?.size)
        assertEquals("dns.quad9.net", DotServers.target("9.9.9.9")?.host)
        assertNull("a Pi-hole first stays first", DotServers.target("192.168.1.5,1.1.1.1"))
        assertNull(DotServers.target("network"))
        assertEquals("only addresses of the first provider", 1, DotServers.target("9.9.9.9,1.1.1.1")?.addresses?.size)
    }

    /** Asks the real servers; only runs with HOSTSPAL_LIVE=1. */
    @Test fun live() {
        assumeTrue(System.getenv("HOSTSPAL_LIVE") == "1")
        val dot = DotClient { a, h -> DotClient.tlsConnect(a, h) }
        for (ip in listOf("1.1.1.1", "1.0.0.1", "1.1.1.2", "1.0.0.2", "1.1.1.3", "9.9.9.9", "149.112.112.112", "8.8.8.8", "8.8.4.4", "94.140.14.14", "94.140.15.15")) {
            val t = DotServers.target(ip)!!
            for (n in 1..2) {
                val start = System.nanoTime()
                val r = dot.query(t.host, t.addresses, query("example.com", 0x1234))
                println("LIVE $ip ${t.host} #$n ${(System.nanoTime() - start) / 1_000_000} ms ${r::class.simpleName}")
                val data = (r as DotClient.Result.Answer).data
                assertEquals(0x1234, DnsMessage.u16(data, 0))
                assertTrue("has answers", DnsMessage.u16(data, 6) > 0)
            }
        }
        // A valid certificate of another host must be refused
        val wrong = runCatching { DotClient.tlsConnect(InetAddress.getByAddress(byteArrayOf(9, 9, 9, 9)), "one.one.one.one") }
        println("LIVE wrong name: ${wrong.exceptionOrNull()}")
        assertTrue(wrong.exceptionOrNull() is IOException)
        dot.reset()
    }
}
