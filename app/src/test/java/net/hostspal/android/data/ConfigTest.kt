package net.hostspal.android.data

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ConfigTest {

    @Test
    fun jsonRoundTrip() {
        val c = Config(
            entries = listOf(
                Entry(host = "reddit.com", group = "Focus", comment = "work hours"),
                Entry(host = "nas.home", address = "192.168.178.20", enabled = false),
            ),
            groups = listOf("Focus"),
            whitelist = listOf("cdn.example.com"),
            allowedApps = listOf("com.netflix.mediaclient"),
            settings = Settings(upstreamDns = "9.9.9.9", startOnBoot = false, updateOnWifiOnly = false, logBlocked = true, encryptDns = false),
        )
        val back = Config.fromJson(JSONObject(c.toJson().toString()))
        assertEquals(c, back)
        assertTrue(back.entries[0].isBlock)
    }

    @Test
    fun missingFieldsFallBackToDefaults() {
        val c = Config.fromJson(JSONObject("""{"entries":[{"host":"ads.example.com"},{"host":""}]}"""))
        assertEquals(Config.DEFAULT_SOURCES, c.sources)
        assertEquals(1, c.entries.size)
        assertEquals(Settings(), c.settings)
    }

    /** A source ID becomes a file name and must be unique. */
    @Test
    fun importedIdsAreSafeAndUnique() {
        val c = Config.fromJson(JSONObject("""{
            "sources":[{"id":"../../shared_prefs/app","url":"https://a.example/l.txt"},{"id":"x","url":"https://b.example/l.txt"},{"id":"x","url":"https://c.example/l.txt"}],
            "entries":[{"id":"1","host":"a.example"},{"id":"1","host":"b.example"}],
            "whitelist":["a.example","a.example"]}"""))
        assertTrue(c.sources.all { Regex("[A-Za-z0-9_-]+").matches(it.id) })
        assertEquals(3, c.sources.map { it.id }.toSet().size)
        assertEquals("x", c.sources[1].id)
        assertEquals(2, c.entries.map { it.id }.toSet().size)
        assertEquals(listOf("a.example"), c.whitelist)
    }

    @Test
    fun googleServicesAddedOnceToOldConfig() {
        val old = Config.fromJson(JSONObject("""{"version":1,"allowedApps":["com.netflix.mediaclient","com.google.android.gms"]}"""))
        assertEquals((listOf("com.netflix.mediaclient") + Config.DEFAULT_ALLOWED_APPS).toSet(), old.allowedApps.toSet())
        assertEquals(old.allowedApps.distinct(), old.allowedApps)
        // switched off after the migration: stays off
        val edited = old.copy(allowedApps = old.allowedApps - "com.google.android.gms")
        val back = Config.fromJson(JSONObject(edited.toJson().toString()))
        assertEquals(edited.allowedApps, back.allowedApps)
        assertEquals(Config.DEFAULT_ALLOWED_APPS, Config().allowedApps)
    }
}
