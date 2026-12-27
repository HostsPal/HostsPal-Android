package net.hostspal.android.dns

import java.io.IOException
import java.io.InputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketTimeoutException
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutionException
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicInteger
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory
import kotlin.concurrent.thread

/**
 * DNS over TLS (RFC 7858): one connection for many queries, closed when idle.
 *
 * If a network blocks it, the caller asks unencrypted and calls [plainWorked]. From then on
 * [query] returns [Result.Unavailable], and TLS is tried again every few minutes.
 */
class DotClient(
    private val clock: () -> Long = { System.nanoTime() / 1_000_000 },
    private val connect: (InetAddress, String) -> Socket,
) {
    sealed interface Result {
        class Answer(val data: ByteArray) : Result
        /** The server is reachable, but did not answer this query in time. */
        data object NoAnswer : Result
        /** No verified encrypted connection on this network. */
        class Unavailable internal constructor(internal val generation: Int) : Result
    }

    private val lock = Any()
    @Volatile private var current: Connection? = null
    private val generation = AtomicInteger()
    /** No new attempt before this time. */
    @Volatile private var retryAt = Long.MIN_VALUE
    /** Unencrypted works on this network while DNS over TLS does not. */
    @Volatile private var blocked = false
    @Volatile private var probing = false

    /** Server asked last. */
    @Volatile private var lastHost: String? = null

    fun query(host: String, addresses: List<InetAddress>, query: ByteArray): Result {
        if (host != lastHost) {
            lastHost = host
            reset()
        }
        val gen = generation.get()
        if (blocked) {
            probe(host, addresses)
            return Result.Unavailable(gen)
        }
        repeat(ATTEMPTS) { attempt ->
            val reused = current?.takeIf { it.host == host && it.open }
            val c = reused ?: connection(host, addresses) ?: return Result.Unavailable(gen)
            val receivedBefore = c.received
            try {
                return Result.Answer(c.ask(query))
            } catch (_: TimeoutException) {
                // A silent older connection is dead: retry once on a new one
                val dead = reused != null && attempt == 0 && c.received == receivedBefore
                if (!dead) return Result.NoAnswer
                c.close()
            } catch (_: InterruptedException) {
                return Result.NoAnswer      // protection stops
            } catch (_: IOException) {
                c.close()       // closed by the server meanwhile: try a new one
            }
        }
        return Result.Unavailable(gen)
    }

    /** An unencrypted query was answered after [query] returned [result]. */
    fun plainWorked(result: Result.Unavailable) {
        if (blocked || result.generation != generation.get()) return
        retryAt = clock() + RETRY_BLOCKED_MS
        blocked = true
    }

    /** The network changed or protection stops: forget everything. */
    fun reset() {
        generation.incrementAndGet()
        blocked = false
        retryAt = Long.MIN_VALUE
        current?.close()
        current = null
    }

    private fun probe(host: String, addresses: List<InetAddress>) {
        synchronized(this) {
            if (probing || clock() < retryAt) return
            probing = true
        }
        thread(name = "dot-probe", isDaemon = true) {
            try {
                val gen = generation.get()
                retryAt = Long.MIN_VALUE
                val ok = connection(host, addresses) != null
                if (gen == generation.get()) {
                    if (ok) blocked = false else retryAt = clock() + RETRY_BLOCKED_MS
                }
            } finally {
                probing = false
            }
        }
    }

    private fun connection(host: String, addresses: List<InetAddress>): Connection? = synchronized(lock) {
        current?.let { if (it.host == host && it.open) return it else it.close() }
        current = null
        if (clock() < retryAt) return null
        val gen = generation.get()
        for (address in addresses.take(2)) {
            try {
                val c = Connection(host, connect(address, host))
                current = c
                return c
            } catch (_: IOException) {
                // not reachable, blocked or certificate not valid: try the second address
            }
        }
        // Queries waiting for the lock must not all try again one after the other
        if (gen == generation.get()) retryAt = clock() + RETRY_FAILED_MS
        null
    }

    private inner class Connection(val host: String, private val socket: Socket) {
        private val out = socket.getOutputStream()
        private val pending = ConcurrentHashMap<Int, CompletableFuture<ByteArray>>()
        private var nextId = 0
        @Volatile var open = true
            private set
        /** Number of answers so far (only the reader thread writes it). */
        @Volatile var received = 0
            private set

        init {
            socket.soTimeout = IDLE_MS
            thread(name = "dot-reader", isDaemon = true) { readLoop() }
        }

        fun ask(query: ByteArray): ByteArray {
            val answer = CompletableFuture<ByteArray>()
            // Apps can use the same ID, so use our own
            val id = synchronized(pending) {
                do { nextId = (nextId + 1) and 0xFFFF } while (pending.putIfAbsent(nextId, answer) != null)
                nextId
            }
            try {
                val msg = ByteArray(query.size + 2)
                putU16(msg, 0, query.size)
                query.copyInto(msg, 2)
                putU16(msg, 2, id)
                if (!open) throw IOException("closed")
                synchronized(out) {
                    out.write(msg)
                    out.flush()
                }
                val data = try {
                    answer.get(ANSWER_MS, TimeUnit.MILLISECONDS)
                } catch (e: ExecutionException) {
                    throw IOException(e.cause)
                }
                putU16(data, 0, DnsMessage.u16(query, 0))
                return data
            } finally {
                pending.remove(id)
            }
        }

        private fun readLoop() {
            try {
                val input = socket.getInputStream()
                while (open) {
                    val first = try { input.read() } catch (e: SocketTimeoutException) {
                        if (pending.isEmpty()) break else continue
                    }
                    if (first < 0) break
                    val length = (first shl 8) or readFully(input, 1)[0].toInt().and(0xFF)
                    val data = readFully(input, length)
                    received++
                    if (length >= 12) pending.remove(DnsMessage.u16(data, 0))?.complete(data)
                }
            } catch (_: Exception) {
                // connection lost
            } finally {
                close()
            }
        }

        private fun readFully(input: InputStream, n: Int): ByteArray {
            val b = ByteArray(n)
            var p = 0
            while (p < n) {
                val r = input.read(b, p, n - p)
                if (r < 0) throw IOException("closed")
                p += r
            }
            return b
        }

        fun close() {
            synchronized(pending) {
                if (!open) return
                open = false
            }
            // Closing TLS uses the network, which Android forbids on the main thread
            thread(name = "dot-close", isDaemon = true) { try { socket.close() } catch (_: Exception) { } }
            pending.values.forEach { it.completeExceptionally(IOException("closed")) }
        }
    }

    companion object {
        const val PORT = 853
        private const val ATTEMPTS = 3
        private const val CONNECT_MS = 1500
        private const val HANDSHAKE_MS = 2000
        private const val ANSWER_MS = 2500L
        private const val IDLE_MS = 10_000
        private const val RETRY_FAILED_MS = 5_000L
        private const val RETRY_BLOCKED_MS = 5 * 60_000L

        /** Opens a TLS connection and checks the certificate against [host]. */
        fun tlsConnect(address: InetAddress, host: String, protect: (Socket) -> Unit = {}): Socket {
            val raw = Socket()
            try {
                protect(raw)
                raw.tcpNoDelay = true
                raw.connect(InetSocketAddress(address, PORT), CONNECT_MS)
                raw.soTimeout = HANDSHAKE_MS
                val tls = (SSLSocketFactory.getDefault() as SSLSocketFactory).createSocket(raw, host, PORT, true) as SSLSocket
                // Without this, Java accepts a valid certificate of any other host
                tls.sslParameters = tls.sslParameters.apply { endpointIdentificationAlgorithm = "HTTPS" }
                tls.startHandshake()
                return tls
            } catch (e: Exception) {
                try { raw.close() } catch (_: IOException) { }
                throw e as? IOException ?: IOException(e)
            }
        }

        private fun putU16(b: ByteArray, p: Int, v: Int) {
            b[p] = (v shr 8).toByte()
            b[p + 1] = v.toByte()
        }
    }
}
