package net.hostspal.android.dns

/** Reads the question of a DNS query (RFC 1035) and builds answers for blocked or redirected names. */
object DnsMessage {

    const val TYPE_A = 1
    const val TYPE_AAAA = 28
    const val CLASS_IN = 1

    private const val RCODE_NOERROR = 0
    private const val RCODE_NXDOMAIN = 3
    private const val ANSWER_TTL = 60

    /** The question of a query. [questionEnd]: offset right after it. */
    class Query(val id: Int, val name: String, val type: Int, val qclass: Int, val questionEnd: Int)

    /** Null for responses and malformed packets. */
    fun parseQuery(msg: ByteArray, offset: Int = 0, length: Int = msg.size - offset): Query? {
        if (length < 12) return null
        val end = offset + length
        val flags = u16(msg, offset + 2)
        if (flags and 0x8000 != 0) return null          // QR set: a response, not a query
        if ((flags shr 11) and 0xF != 0) return null    // only standard queries (OPCODE 0)
        val qdCount = u16(msg, offset + 4)
        if (qdCount < 1) return null

        val sb = StringBuilder()
        var p = offset + 12
        while (true) {
            if (p >= end) return null
            val len = msg[p].toInt() and 0xFF
            if (len == 0) { p++; break }
            if (len and 0xC0 != 0) return null           // compression pointers do not occur in questions
            if (p + 1 + len > end) return null
            if (sb.isNotEmpty()) sb.append('.')
            for (i in 1..len) sb.append((msg[p + i].toInt() and 0xFF).toChar())
            p += 1 + len
            if (sb.length > 253) return null
        }
        if (p + 4 > end) return null
        val type = u16(msg, p)
        val qclass = u16(msg, p + 2)
        return Query(u16(msg, offset), sb.toString().lowercase(), type, qclass, p + 4 - offset)
    }

    /** True if [response] answers [query]: same ID, same question. */
    fun isAnswerTo(query: ByteArray, response: ByteArray, length: Int): Boolean {
        if (query.size < 12 || length < 12) return false
        if (u16(query, 0) != u16(response, 0)) return false
        val flags = u16(response, 2)
        if (flags and 0x8000 == 0) return false
        if (u16(response, 4) == 0) return flags and 0xF != 0    // servers may leave the question out of an error
        val end = parseQuery(query)?.questionEnd ?: return true
        if (length < end) return false
        return (12 until end).all { lower(query[it]) == lower(response[it]) }
    }

    private fun lower(b: Byte): Int = b.toInt().let { if (it in 'A'.code..'Z'.code) it + 32 else it }

    /** Blocked name: A → 0.0.0.0, AAAA → ::, other types → NXDOMAIN. */
    fun blockedResponse(query: ByteArray, q: Query): ByteArray = when (q.type) {
        TYPE_A -> response(query, q, RCODE_NOERROR, ByteArray(4), TYPE_A)
        TYPE_AAAA -> response(query, q, RCODE_NOERROR, ByteArray(16), TYPE_AAAA)
        else -> response(query, q, RCODE_NXDOMAIN, null, 0)
    }

    /** Own entry with an address. The other address family gets an empty answer. */
    fun redirectResponse(query: ByteArray, q: Query, address: ByteArray, ipv6: Boolean): ByteArray {
        val wanted = if (ipv6) TYPE_AAAA else TYPE_A
        return if (q.type == wanted) response(query, q, RCODE_NOERROR, address, wanted)
        else response(query, q, RCODE_NOERROR, null, 0)
    }

    /** SERVFAIL for queries the upstream server did not answer. */
    fun servFail(query: ByteArray, q: Query): ByteArray = response(query, q, 2, null, 0)

    private fun response(query: ByteArray, q: Query, rcode: Int, rdata: ByteArray?, type: Int): ByteArray {
        val answerLen = if (rdata != null) 12 + rdata.size else 0
        val out = ByteArray(q.questionEnd + answerLen)
        System.arraycopy(query, 0, out, 0, q.questionEnd)   // header + question
        val qFlags = u16(query, 2)
        val rd = qFlags and 0x0100
        val flags = 0x8000 or rd or 0x0080 or rcode          // QR, RD copied, RA, RCODE
        put16(out, 2, flags)
        put16(out, 4, 1)                                      // QDCOUNT
        put16(out, 6, if (rdata != null) 1 else 0)            // ANCOUNT
        put16(out, 8, 0)                                      // NSCOUNT
        put16(out, 10, 0)                                     // ARCOUNT (EDNS of the query is dropped)
        if (rdata != null) {
            var p = q.questionEnd
            put16(out, p, 0xC00C); p += 2                     // name: pointer to the question
            put16(out, p, type); p += 2
            put16(out, p, CLASS_IN); p += 2
            put32(out, p, ANSWER_TTL); p += 4
            put16(out, p, rdata.size); p += 2
            System.arraycopy(rdata, 0, out, p, rdata.size)
        }
        return out
    }

    /** Builds a query (used by tests). */
    fun buildQuery(id: Int, name: String, type: Int): ByteArray {
        val labels = name.split('.')
        val nameLen = labels.sumOf { it.length + 1 } + 1
        val out = ByteArray(12 + nameLen + 4)
        put16(out, 0, id)
        put16(out, 2, 0x0100)   // RD
        put16(out, 4, 1)
        var p = 12
        for (l in labels) {
            out[p++] = l.length.toByte()
            for (c in l) out[p++] = c.code.toByte()
        }
        out[p++] = 0
        put16(out, p, type)
        put16(out, p + 2, CLASS_IN)
        return out
    }

    fun u16(b: ByteArray, i: Int) = ((b[i].toInt() and 0xFF) shl 8) or (b[i + 1].toInt() and 0xFF)

    private fun put16(b: ByteArray, i: Int, v: Int) {
        b[i] = (v shr 8).toByte(); b[i + 1] = v.toByte()
    }

    private fun put32(b: ByteArray, i: Int, v: Int) {
        put16(b, i, v ushr 16); put16(b, i + 2, v and 0xFFFF)
    }
}
