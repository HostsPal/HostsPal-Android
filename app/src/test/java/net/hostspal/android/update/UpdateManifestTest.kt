package net.hostspal.android.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class UpdateManifestTest {
    private val sha = "a".repeat(64)

    @Test
    fun relativeUrlIsResolvedAgainstFeed() {
        val m = UpdateManifest.parse("""{"version":"1.0.2","versionCode":3,"url":"HostsPal.apk","sha256":"${sha.uppercase()}","notes":"x"}""")
        assertEquals("https://www.hostspal.net/download/android/HostsPal.apk", m.apkUrl)
        assertEquals(3, m.versionCode)
        assertEquals(sha, m.sha256)
        assertEquals("1.0.2", m.version)
    }

    @Test
    fun absoluteUrlOnHostspalIsAccepted() {
        val m = UpdateManifest.parse("""{"versionCode":4,"url":"https://hostspal.net/files/a.apk","sha256":"$sha"}""")
        assertEquals("https://hostspal.net/files/a.apk", m.apkUrl)
        assertEquals("4", m.version)
    }

    @Test
    fun foreignOrPlainHttpUrlsAreRejected() {
        for (url in listOf("https://evil.example/HostsPal.apk", "http://www.hostspal.net/download/android/HostsPal.apk", "//evil.example/a.apk")) {
            assertThrows(IllegalArgumentException::class.java) {
                UpdateManifest.parse("""{"versionCode":3,"url":"$url","sha256":"$sha"}""")
            }
        }
    }

    @Test
    fun missingFieldsAreRejected() {
        assertThrows(IllegalArgumentException::class.java) { UpdateManifest.parse("""{"url":"a.apk","sha256":"$sha"}""") }
        assertThrows(IllegalArgumentException::class.java) { UpdateManifest.parse("""{"versionCode":3,"url":"a.apk","sha256":"abc"}""") }
        assertThrows(IllegalArgumentException::class.java) { UpdateManifest.parse("""{"versionCode":3,"sha256":"$sha"}""") }
    }
}
