package dev.patrickgold.florisboard.lib.update

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AppUpdatesTest {
    private fun release(vararg assets: String) =
        """{"tag_name":"v1.2.0","name":"Dictator 1.2.0","assets":[${assets.joinToString(",")}],"body":null}"""

    private fun asset(name: String, digest: String = "\"sha256:ab12\"") =
        """{"name":"$name","size":38000000,"digest":$digest,"browser_download_url":"https://example.org/$name"}"""

    @Test
    fun `the version code comes from the name of the file`() {
        val found = AppUpdates.parse(release(asset("mapping-7.txt"), asset("Dictator-1.2.0-1007.apk")))
        assertEquals(
            AppUpdates.Release(1007, "1.2.0", "https://example.org/Dictator-1.2.0-1007.apk", 38_000_000, "ab12"),
            found,
        )
    }

    @Test
    fun `a release without our package offers nothing`() {
        assertNull(AppUpdates.parse(release()))
        assertNull(AppUpdates.parse(release(asset("Dictator.apk"), asset("Other-1.2.0-1007.apk"))))
    }

    /** Without a checksum there is nothing to check the download against, so it is not offered either. */
    @Test
    fun `a package without a checksum is not offered`() {
        assertNull(AppUpdates.parse(release(asset("Dictator-1.2.0-1007.apk", digest = "null"))))
    }

    @Test
    fun `the look is due once a day and after the clock was set back`() {
        val day = 86_400_000L
        assertTrue(AppUpdates.isDue(now = 100 * day, last = 0))
        assertTrue(AppUpdates.isDue(now = 100 * day, last = 99 * day))
        assertFalse(AppUpdates.isDue(now = 100 * day, last = 99 * day + 1))
        assertTrue(AppUpdates.isDue(now = 100 * day, last = 101 * day))
    }
}
