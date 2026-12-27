package net.hostspal.android.update

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ListUpdaterTest {
    private val now = 1_800_000_000_000L
    private val hour = 60L * 60 * 1000

    @Test fun freshListsAreNotOverdue() {
        assertFalse(ListUpdater.isOverdue(now, now))
        assertFalse(ListUpdater.isOverdue(now - 23 * hour, now))
    }

    @Test fun oldOrMissingListsAreOverdue() {
        assertTrue(ListUpdater.isOverdue(now - 24 * hour, now))
        assertTrue(ListUpdater.isOverdue(0, now))
    }

    @Test fun dateInTheFutureIsOverdue() = assertTrue(ListUpdater.isOverdue(now + hour, now))
}
