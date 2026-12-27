package net.hostspal.android.filter

import java.io.BufferedReader
import java.io.Reader

/**
 * Reads blocklists: hosts format, domain lists, `*.example.com` and `||example.com^`.
 * The last two include all subdomains. Adblock rules for a part of a site are skipped,
 * because DNS only knows whole names.
 */
object ListParser {

    class Result(val exact: MutableSet<String> = HashSet(), val wildcard: MutableSet<String> = HashSet()) {
        val size get() = exact.size + wildcard.size
    }

    private val ignoredHosts = setOf(
        "localhost", "localhost.localdomain", "local", "broadcasthost", "localhost4", "localhost6",
        "ip6-localhost", "ip6-loopback", "ip6-localnet", "ip6-mcastprefix",
        "ip6-allnodes", "ip6-allrouters", "ip6-allhosts", "0.0.0.0"
    )

    /** Element rules: "example.com##.banner", "example.com#@#.ad" … */
    private val elementRule = Regex("""#[@?${'$'}%]{0,3}#""")

    /** Options with which a "||domain^" rule still means the whole domain. */
    private val wholeDomainOptions = setOf("important", "all", "third-party", "3p", "document", "doc", "popup")

    fun parse(reader: Reader, into: Result = Result()): Result {
        BufferedReader(reader).useLines { lines -> lines.forEach { parseLine(it, into) } }
        return into
    }

    fun parse(text: String, into: Result = Result()): Result = parse(text.reader(), into)

    internal fun parseLine(raw: String, into: Result) {
        var line = raw.trim()
        if (line.isEmpty()) return
        val first = line[0]
        if (first == '#' || first == '!' || first == '[' || first == ';') return   // comments, adblock header
        if (line.startsWith("@@")) return                                       // adblock exceptions

        val hash = line.indexOf('#')
        if (hash > 0 && !line[hash - 1].isWhitespace() && elementRule.matchesAt(line, hash)) return
        if (hash >= 0) line = line.substring(0, hash).trimEnd()
        if (line.isEmpty()) return

        if (line.startsWith("||")) {
            line = line.substring(2)
            val end = line.indexOfFirst { it == '^' || it == '$' || it == '/' }
            if (end >= 0) {
                if (!meansWholeDomain(line.substring(end))) return
                line = line.substring(0, end)
            }
            normalize(line)?.let { into.wildcard.add(it) }
            return
        }

        val ws = line.indexOfFirst { it == ' ' || it == '\t' }
        if (ws < 0) {
            if (line.startsWith("*.")) normalize(line.substring(2))?.let { into.wildcard.add(it) }
            else addExact(line, into)
            return
        }

        // hosts format: first token is an address, every further token a name
        if (!looksLikeIp(line.substring(0, ws))) return
        line.substring(ws).split(' ', '\t').forEach { token ->
            if (token.isNotEmpty()) addExact(token, into)
        }
    }

    /** Single words are stray lines, e.g. of a login page. */
    private fun addExact(token: String, into: Result) {
        normalize(token)?.let { if ('.' in it) into.exact.add(it) }
    }

    /** [rest]: what follows the domain, e.g. "^", "^$third-party", "/banner.js". */
    private fun meansWholeDomain(rest: String): Boolean {
        val r = rest.removePrefix("^").removePrefix("|")
        if (r.isEmpty()) return true
        return r[0] == '$' && r.substring(1).split(',').all { it.trim().lowercase() in wholeDomainOptions }
    }

    /** Normalizes a name; null if it is not valid. */
    fun normalize(token: String): String? {
        var t = token.trim()
        if (t.startsWith("*.")) t = t.substring(2) else if (t.startsWith(".")) t = t.substring(1)
        if (t.endsWith(".")) t = t.dropLast(1)
        if (t.isEmpty()) return null
        val host = t.lowercase()
        if (host in ignoredHosts) return null
        return if (isValidHostname(host)) host else null
    }

    fun isValidHostname(host: String): Boolean {
        if (host.isEmpty() || host.length > 253) return false
        if (host[0] == '.' || host.last() == '.' || host[0] == '-') return false
        var labelLength = 0
        var onlyDigitsAndDots = true
        for (c in host) {
            if (c == '.') {
                if (labelLength == 0) return false
                labelLength = 0
                continue
            }
            val ok = c in 'a'..'z' || c in 'A'..'Z' || c in '0'..'9' || c == '-' || c == '_'
            if (!ok) return false
            if (c !in '0'..'9') onlyDigitsAndDots = false
            if (++labelLength > 63) return false
        }
        return !onlyDigitsAndDots
    }

    private fun looksLikeIp(token: String): Boolean =
        token.contains(':') || IpAddress.parseV4(token) != null
}
