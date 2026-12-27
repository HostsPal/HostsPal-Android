package net.hostspal.android.dns

import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.SocketTimeoutException

/** Unencrypted DNS over UDP. */
object PlainDns {
    /** Android's own resolver does not accept larger answers either. */
    private const val MAX_ANSWER = 8192

    /** Asks [server]; null without an answer. Datagrams that do not match are skipped, they could be forged. */
    fun ask(
        query: ByteArray, server: InetAddress, timeoutMs: Int, port: Int = 53, protect: (DatagramSocket) -> Unit = {},
    ): ByteArray? = try {
        DatagramSocket().use { socket ->
            protect(socket)
            socket.connect(server, port)        // the system drops datagrams from any other sender
            socket.send(DatagramPacket(query, query.size))
            val buf = ByteArray(MAX_ANSWER)
            val end = System.nanoTime() + timeoutMs * 1_000_000L
            var answer: ByteArray? = null
            while (answer == null) {
                val left = ((end - System.nanoTime()) / 1_000_000).toInt()
                if (left <= 0) throw SocketTimeoutException()
                socket.soTimeout = left
                val dp = DatagramPacket(buf, buf.size)
                socket.receive(dp)
                if (DnsMessage.isAnswerTo(query, buf, dp.length)) answer = buf.copyOf(dp.length)
            }
            answer
        }
    } catch (_: Exception) {
        // Not only IOException: connect() reports a missing network with an unchecked one
        null
    }
}
