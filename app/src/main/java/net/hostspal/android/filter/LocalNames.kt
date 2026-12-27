package net.hostspal.android.filter

/** Names only the home network can answer (fritz.box, .local, private addresses); its DNS server is asked first. */
object LocalNames {
    private val suffixes = listOf(
        "fritz.box", "home.arpa", "local", "lan", "home", "internal", "localdomain", "intranet",
        // reverse lookups of private IPv4 ranges
        "10.in-addr.arpa", "168.192.in-addr.arpa", "254.169.in-addr.arpa",
        // reverse lookups of fc00::/7 and fe80::/10
        "c.f.ip6.arpa", "d.f.ip6.arpa", "8.e.f.ip6.arpa", "9.e.f.ip6.arpa", "a.e.f.ip6.arpa", "b.e.f.ip6.arpa",
    ) + (16..31).map { "$it.172.in-addr.arpa" }

    fun isLocal(rawName: String): Boolean {
        val name = rawName.trimEnd('.').lowercase()
        if (name.isEmpty()) return false
        if ('.' !in name) return true
        return suffixes.any { name == it || name.endsWith(".$it") }
    }
}
