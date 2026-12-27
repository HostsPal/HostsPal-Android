package net.hostspal.android.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SuggestedListsTest {
    private val light = SUGGESTED_LISTS.first { it.name == "HaGeZi Light" }

    @Test fun addressesAreUniqueAndEncrypted() {
        assertEquals(SUGGESTED_LISTS.size, SUGGESTED_LISTS.map { it.url }.toSet().size)
        assertTrue(SUGGESTED_LISTS.all { it.url.startsWith("https://") })
    }

    /** Otherwise a default list would be offered a second time. */
    @Test fun defaultListsAreRecognised() =
        assertTrue(Config().sources.all { s -> SUGGESTED_LISTS.any { it.url == s.url } })

    @Test fun existingListIsSwitchedOnInsteadOfAddedTwice() {
        val c = Config().withList(light)
        assertEquals(Config().sources.size, c.sources.size)
        assertTrue(c.sources.single { it.url == light.url }.enabled)
    }

    @Test fun missingListIsAdded() {
        val c = Config(sources = emptyList()).withList(light)
        assertEquals(listOf(light.url), c.sources.map { it.url })
        assertTrue(c.sources[0].enabled)
    }
}
