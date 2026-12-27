package net.hostspal.android.filter

/** Address helpers that never do a DNS lookup, unlike InetAddress.getByName. */
object IpAddress {

    /** "192.168.1.2" → 4 bytes, otherwise null. */
    fun parseV4(text: String): ByteArray? {
        val parts = text.trim().split('.')
        if (parts.size != 4) return null
        val out = ByteArray(4)
        for (i in 0..3) {
            val p = parts[i]
            if (p.isEmpty() || p.length > 3 || !p.all { it in '0'..'9' }) return null
            val v = p.toInt()
            if (v > 255) return null
            out[i] = v.toByte()
        }
        return out
    }

    /** IPv6 literal → 16 bytes, otherwise null. No zone IDs, no embedded IPv4. */
    fun parseV6(text: String): ByteArray? {
        val t = text.trim()
        if (!t.contains(':') || t.count { it == ':' } > 7 && !t.contains("::")) return null
        val doubleColon = t.indexOf("::")
        if (doubleColon >= 0 && t.indexOf("::", doubleColon + 1) >= 0) return null
        val head = if (doubleColon >= 0) t.substring(0, doubleColon) else t
        val tail = if (doubleColon >= 0) t.substring(doubleColon + 2) else ""
        val headGroups = if (head.isEmpty()) emptyList() else head.split(':')
        val tailGroups = if (tail.isEmpty()) emptyList() else tail.split(':')
        val total = headGroups.size + tailGroups.size
        if (doubleColon < 0 && total != 8) return null
        if (doubleColon >= 0 && total > 7) return null
        val words = IntArray(8)
        fun parseGroup(g: String): Int? {
            if (g.isEmpty() || g.length > 4 || !g.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }) return null
            return g.toIntOrNull(16)
        }
        headGroups.forEachIndexed { i, g -> words[i] = parseGroup(g) ?: return null }
        tailGroups.forEachIndexed { i, g -> words[8 - tailGroups.size + i] = parseGroup(g) ?: return null }
        val out = ByteArray(16)
        for (i in 0..7) {
            out[i * 2] = (words[i] shr 8).toByte()
            out[i * 2 + 1] = words[i].toByte()
        }
        return out
    }

    fun isValid(text: String): Boolean = parseV4(text) != null || parseV6(text) != null
}
