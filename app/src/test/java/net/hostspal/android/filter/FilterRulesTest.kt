package net.hostspal.android.filter

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FilterRulesTest {

    private val lists = listOf(ListParser.parse("0.0.0.0 ads.example.com\n||tracker.net^\n0.0.0.0 cdn.shop.com\n"))

    @Test
    fun exactNamesBlockOnlyThemselves() {
        val rules = FilterRules.build(lists, emptyList(), emptyList())
        assertEquals(Decision.Block, rules.decide("ads.example.com"))
        assertEquals(Decision.Block, rules.decide("ADS.example.com."))
        assertEquals(Decision.Allow, rules.decide("example.com"))
        assertEquals(Decision.Allow, rules.decide("sub.ads.example.com"))
    }

    @Test
    fun wildcardsBlockSubdomains() {
        val rules = FilterRules.build(lists, emptyList(), emptyList())
        assertEquals(Decision.Block, rules.decide("tracker.net"))
        assertEquals(Decision.Block, rules.decide("a.b.tracker.net"))
        assertEquals(Decision.Allow, rules.decide("nottracker.net"))
    }

    @Test
    fun whitelistWinsOverListsAndCoversSubdomains() {
        val rules = FilterRules.build(lists, emptyList(), listOf("tracker.net", "shop.com"))
        assertEquals(Decision.Allow, rules.decide("tracker.net"))
        assertEquals(Decision.Allow, rules.decide("x.tracker.net"))
        assertEquals(Decision.Allow, rules.decide("cdn.shop.com"))
        assertEquals(Decision.Block, rules.decide("ads.example.com"))
    }

    @Test
    fun ownEntriesWinOverWhitelist() {
        val own = listOf(
            FilterRules.Companion.OwnEntry("reddit.com", ""),
            FilterRules.Companion.OwnEntry("blocked.example", "0.0.0.0"),
            FilterRules.Companion.OwnEntry("nas.home", "192.168.178.20"),
            FilterRules.Companion.OwnEntry("v6.home", "fd00::5"),
            FilterRules.Companion.OwnEntry("bad entry", "1.2.3.4"),
        )
        val rules = FilterRules.build(lists, own, listOf("reddit.com"))
        assertEquals(Decision.Block, rules.decide("reddit.com"))
        assertEquals(Decision.Block, rules.decide("blocked.example"))
        val nas = rules.decide("nas.home") as Decision.Redirect
        assertArrayEquals(byteArrayOf(192.toByte(), 168.toByte(), 178.toByte(), 20), nas.address)
        assertTrue((rules.decide("v6.home") as Decision.Redirect).ipv6)
        assertEquals(5, rules.blockedCount)
    }
}
