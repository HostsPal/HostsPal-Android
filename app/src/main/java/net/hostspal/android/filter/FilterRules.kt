package net.hostspal.android.filter

/** What to do with a DNS name. */
sealed interface Decision {
    data object Allow : Decision
    data object Block : Decision
    /** Answer with this address. */
    data class Redirect(val address: ByteArray, val ipv6: Boolean) : Decision
}

/**
 * The compiled filter. Precedence: own entries → whitelist → blocklists.
 * Whitelist entries include subdomains.
 */
class FilterRules(
    private val blockedExact: Set<String>,
    private val blockedWildcard: Set<String>,
    private val whitelist: Set<String>,
    private val ownBlocked: Set<String>,
    private val redirects: Map<String, Decision.Redirect>,
) {
    val blockedCount: Int get() = blockedExact.size + blockedWildcard.size + ownBlocked.size

    fun decide(rawName: String): Decision {
        val name = rawName.trimEnd('.').lowercase()
        if (name.isEmpty()) return Decision.Allow
        redirects[name]?.let { return it }
        if (name in ownBlocked) return Decision.Block
        if (matchesSelfOrParent(name, whitelist)) return Decision.Allow
        if (name in blockedExact) return Decision.Block
        if (blockedWildcard.isNotEmpty() && matchesSelfOrParent(name, blockedWildcard)) return Decision.Block
        return Decision.Allow
    }

    private fun matchesSelfOrParent(name: String, set: Set<String>): Boolean {
        if (set.isEmpty()) return false
        var n = name
        while (true) {
            if (n in set) return true
            val dot = n.indexOf('.')
            if (dot < 0) return false
            n = n.substring(dot + 1)
        }
    }

    companion object {
        val EMPTY = FilterRules(emptySet(), emptySet(), emptySet(), emptySet(), emptyMap())

        /** Own entry; an empty or zero address blocks. */
        data class OwnEntry(val host: String, val address: String)

        fun build(lists: List<ListParser.Result>, own: List<OwnEntry>, whitelist: Collection<String>): FilterRules {
            val exact = HashSet<String>()
            val wildcard = HashSet<String>()
            for (l in lists) {
                exact.addAll(l.exact)
                wildcard.addAll(l.wildcard)
            }
            val ownBlocked = HashSet<String>()
            val redirects = HashMap<String, Decision.Redirect>()
            for (e in own) {
                val host = ListParser.normalize(e.host) ?: continue
                val addr = e.address.trim()
                val v4 = IpAddress.parseV4(addr)
                val v6 = if (v4 == null) IpAddress.parseV6(addr) else null
                when {
                    addr.isEmpty() -> ownBlocked.add(host)
                    v4 != null && v4.all { it == 0.toByte() } -> ownBlocked.add(host)
                    v6 != null && v6.all { it == 0.toByte() } -> ownBlocked.add(host)
                    v4 != null -> redirects[host] = Decision.Redirect(v4, ipv6 = false)
                    v6 != null -> redirects[host] = Decision.Redirect(v6, ipv6 = true)
                }
            }
            val white = whitelist.mapNotNull { ListParser.normalize(it) }.toHashSet()
            return FilterRules(exact, wildcard, white, ownBlocked, redirects)
        }
    }
}
