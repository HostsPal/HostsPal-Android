package net.hostspal.android.data

import org.json.JSONObject

/** Queries and blocked queries per day, kept for [KEEP_DAYS] days. No host names. */
class DnsStats {
    class Counts(val queries: Long, val blocked: Long) {
        val percent: Int get() = if (queries == 0L) 0 else ((blocked * 100 + queries / 2) / queries).toInt()
        operator fun plus(o: Counts) = Counts(queries + o.queries, blocked + o.blocked)

        companion object {
            val ZERO = Counts(0, 0)
        }
    }

    private val days = HashMap<String, LongArray>()
    /** Everything since the statistics started; not pruned. */
    private val total = LongArray(2)
    /** First day counted, "2026-12-19"; empty before the first query. */
    @get:Synchronized var since: String = ""
        private set

    @Synchronized
    fun record(day: String, blocked: Boolean) {
        if (since.isEmpty() || day < since) since = day
        val a = days.getOrPut(day) { LongArray(2) }
        a[0]++
        total[0]++
        if (blocked) { a[1]++; total[1]++ }
    }

    @Synchronized
    fun total(): Counts = Counts(total[0], total[1])

    @Synchronized
    fun day(day: String): Counts = days[day]?.let { Counts(it[0], it[1]) } ?: Counts.ZERO

    @Synchronized
    fun sum(daysList: Collection<String>): Counts = daysList.fold(Counts.ZERO) { acc, d -> acc + day(d) }

    /** Drops days before [firstDayToKeep] (ISO dates compare as strings). */
    @Synchronized
    fun prune(firstDayToKeep: String) {
        days.keys.removeAll { it < firstDayToKeep }
    }

    @Synchronized
    fun toJson(): String = JSONObject().apply {
        days.toSortedMap().forEach { (d, a) -> put(d, JSONObject().put("q", a[0]).put("b", a[1])) }
        put(TOTAL, JSONObject().put("q", total[0]).put("b", total[1]).put("since", since))
    }.toString()

    companion object {
        const val KEEP_DAYS = 30
        private const val TOTAL = "total"

        fun fromJson(text: String?): DnsStats {
            val s = DnsStats()
            if (text.isNullOrBlank()) return s
            runCatching {
                val o = JSONObject(text)
                o.keys().forEach { d ->
                    if (d == TOTAL) return@forEach
                    val c = o.getJSONObject(d)
                    s.days[d] = longArrayOf(c.optLong("q"), c.optLong("b"))
                }
                // Older data has no total: start it from the days that are kept
                val t = o.optJSONObject(TOTAL)
                if (t != null) {
                    s.total[0] = t.optLong("q"); s.total[1] = t.optLong("b")
                    s.since = t.optString("since")
                } else s.days.values.forEach { s.total[0] += it[0]; s.total[1] += it[1] }
                if (s.since.isEmpty()) s.since = s.days.keys.minOrNull() ?: ""
            }
            return s
        }
    }
}
