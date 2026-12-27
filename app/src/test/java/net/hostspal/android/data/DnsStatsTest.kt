package net.hostspal.android.data

import org.junit.Assert.assertEquals
import org.junit.Test

class DnsStatsTest {
    @Test
    fun countsPerDayAndSums() {
        val s = DnsStats()
        repeat(7) { s.record("2026-12-19", blocked = it < 2) }
        s.record("2026-12-18", blocked = true)
        val today = s.day("2026-12-19")
        assertEquals(7, today.queries)
        assertEquals(2, today.blocked)
        assertEquals(29, today.percent)
        val both = s.sum(listOf("2026-12-18", "2026-12-19", "2026-12-17"))
        assertEquals(8, both.queries)
        assertEquals(3, both.blocked)
        assertEquals(0, DnsStats.Counts.ZERO.percent)
    }

    @Test
    fun jsonRoundTripAndPrune() {
        val s = DnsStats()
        s.record("2026-11-01", blocked = false)
        s.record("2026-12-19", blocked = true)
        val back = DnsStats.fromJson(s.toJson())
        assertEquals(1, back.day("2026-12-19").blocked)
        back.prune("2026-11-20")
        assertEquals(0, back.day("2026-11-01").queries)
        assertEquals(1, back.day("2026-12-19").queries)
        assertEquals(0, DnsStats.fromJson("not json").day("2026-12-19").queries)
        // the total survives pruning and the round trip
        assertEquals(2, back.total().queries)
        assertEquals("2026-11-01", back.since)
    }

    @Test
    fun totalFromOldFormat() {
        // older data has only days
        val s = DnsStats.fromJson("""{"2026-12-18":{"q":10,"b":3},"2026-12-19":{"q":5,"b":1}}""")
        assertEquals(15, s.total().queries)
        assertEquals(4, s.total().blocked)
        assertEquals("2026-12-18", s.since)
        s.record("2026-12-20", blocked = true)
        assertEquals(5, s.total().blocked)
    }
}
