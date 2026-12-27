package net.hostspal.android.update

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import java.io.ByteArrayOutputStream

class SelfInstallerTest {
    @Test
    fun hashesWhatItCopies() {
        val data = "abc".toByteArray()
        val out = ByteArrayOutputStream()
        val sha = SelfInstaller.copyAndHash(data.inputStream(), out, 100)
        assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", sha)
        assertArrayEquals(data, out.toByteArray())
    }

    @Test
    fun stopsAtTheLimit() {
        val data = ByteArray(200_000)
        SelfInstaller.copyAndHash(data.inputStream(), ByteArrayOutputStream(), 200_000)
        assertThrows(IllegalStateException::class.java) {
            SelfInstaller.copyAndHash(data.inputStream(), ByteArrayOutputStream(), 199_999)
        }
    }
}
