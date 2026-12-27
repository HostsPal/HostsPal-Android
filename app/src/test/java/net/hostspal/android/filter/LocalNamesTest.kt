package net.hostspal.android.filter

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalNamesTest {
    @Test
    fun homeNetworkNamesAreLocal() {
        for (n in listOf("fritz.box", "nas.fritz.box", "NAS", "drucker.", "pi.local", "tv.lan", "router.home.arpa",
            "20.178.168.192.in-addr.arpa", "1.0.0.10.in-addr.arpa", "5.0.20.172.in-addr.arpa",
            "1.0.0.0.0.0.0.0.0.0.0.0.0.0.0.0.0.0.0.0.0.0.0.0.0.0.0.0.0.0.d.f.ip6.arpa")) {
            assertTrue(n, LocalNames.isLocal(n))
        }
    }

    @Test
    fun internetNamesAreNot() {
        for (n in listOf("example.com", "box.com", "myfritz.net", "local.example.com", "8.8.8.8.in-addr.arpa",
            "1.0.32.172.in-addr.arpa", "notfritz.box", "")) {
            assertFalse(n, LocalNames.isLocal(n))
        }
    }
}
