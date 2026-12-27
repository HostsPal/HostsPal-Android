package net.hostspal.android.filter

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ListParserTest {

    @Test
    fun hostsFormat() {
        val r = ListParser.parse(
            """
            # AdAway default blocklist
            127.0.0.1  localhost
            ::1  localhost
            0.0.0.0 ads.example.com tracker.example.com   # two names on one line
            127.0.0.1	Banner.Example.NET
            0.0.0.0 0.0.0.0
            """.trimIndent()
        )
        assertEquals(setOf("ads.example.com", "tracker.example.com", "banner.example.net"), r.exact)
        assertTrue(r.wildcard.isEmpty())
    }

    @Test
    fun plainDomainsAndWildcards() {
        val r = ListParser.parse("ads.example.com\n*.doubleclick.net\n.metrics.example.org\nexample.com.\n")
        assertEquals(setOf("ads.example.com", "metrics.example.org", "example.com"), r.exact)
        assertEquals(setOf("doubleclick.net"), r.wildcard)
    }

    @Test
    fun adblockRules() {
        val r = ListParser.parse(
            """
            [Adblock Plus 2.0]
            ! Title: test
            ||ads.example.com^
            ||track.example.org^${'$'}third-party
            @@||allowed.example.com^
            ||popup.example.net^${'$'}popup,third-party
            ||plain.example.net
            """.trimIndent()
        )
        assertEquals(setOf("ads.example.com", "track.example.org", "popup.example.net", "plain.example.net"), r.wildcard)
        assertTrue(r.exact.isEmpty())
    }

    /** Rules of browser lists for a part of a site must not block the whole site. */
    @Test
    fun rulesForPartOfASiteAreSkipped() {
        val d = '$'
        val r = ListParser.parse(
            """
            ||news.example.com/ads/banner.js
            ||shop.example.com^${d}script
            ||shop.example.com^${d}third-party,domain=blog.example.org
            ||wiki.example.com^${d}removeparam=utm_source
            ||bank.example.com^${d}badfilter
            forum.example.com##.banner
            forum.example.com#@#.ad
            forum.example.com#?#div:has(.ad)
            forum.example.com#${d}#body { overflow: auto }
            """.trimIndent()
        )
        assertEquals(emptySet<String>(), r.wildcard + r.exact)
        assertEquals(setOf("a.example.com", "b.example.com"), ListParser.parse("0.0.0.0 a.example.com#note\nb.example.com ## note").exact)
    }

    @Test
    fun singleWordsAreNoListEntries() {
        assertEquals(0, ListParser.parse("Login\nplease\n0.0.0.0 router\n").size)
        assertEquals("a whole top-level domain can be meant", setOf("zip"), ListParser.parse("||zip^").wildcard)
    }

    @Test
    fun invalidNamesAreDropped() {
        val r = ListParser.parse("0.0.0.0 bad..name\n0.0.0.0 -start.com\n0.0.0.0 1.2.3.4\nnot a host line\n0.0.0.0 ok_name.example\n")
        assertEquals(setOf("ok_name.example"), r.exact)
    }

    @Test
    fun linesWithoutAddressAreIgnored() {
        val r = ListParser.parse("server ads.example.com\n")
        assertTrue(r.exact.isEmpty())
    }

    @Test
    fun normalize() {
        assertEquals("example.com", ListParser.normalize(" *.Example.COM. "))
        assertNull(ListParser.normalize("localhost"))
        assertNull(ListParser.normalize(""))
        assertFalse(ListParser.isValidHostname("a".repeat(64) + ".com"))
    }

    @Test
    fun ipParsing() {
        assertEquals(4, IpAddress.parseV4("192.168.178.20")?.size)
        assertNull(IpAddress.parseV4("256.1.1.1"))
        assertNull(IpAddress.parseV4("1.2.3"))
        val v6 = IpAddress.parseV6("fd00::2")!!
        assertEquals(0xfd.toByte(), v6[0])
        assertEquals(2.toByte(), v6[15])
        assertTrue(IpAddress.parseV6("::")!!.all { it == 0.toByte() })
        assertNull(IpAddress.parseV6("1::2::3"))
        assertNull(IpAddress.parseV6("fd00::-1"))
        assertNull(IpAddress.parseV6("fd00::+1"))
        assertNull(IpAddress.parseV6("example.com"))
    }
}
