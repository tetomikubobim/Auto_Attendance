package app.autoattend.core

import app.autoattend.core.update.ReleaseVersion
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReleaseVersionTest {

    @Test fun newerTag() {
        assertTrue(ReleaseVersion.isNewer("v0.1.1", "0.1.0"))
        assertTrue(ReleaseVersion.isNewer("v0.10.0", "0.9.9"))   // 글자가 아니라 숫자로 비교
        assertTrue(ReleaseVersion.isNewer("1.0", "0.9.9"))
    }

    @Test fun sameOrOlderTag() {
        assertFalse(ReleaseVersion.isNewer("v0.1.0", "0.1.0"))
        assertFalse(ReleaseVersion.isNewer("v0.1", "0.1.0"))
        assertFalse(ReleaseVersion.isNewer("v0.0.9", "0.1.0"))
    }

    @Test fun unreadableTagIsNotNewer() {
        assertFalse(ReleaseVersion.isNewer("latest", "0.1.0"))
        assertFalse(ReleaseVersion.isNewer("v0.2.0", "?"))
    }

    private val prefix = "https://github.com/o/r/releases/download/"
    private fun release(name: String, url: String, digest: String = "\"sha256:AB12\"") =
        """{"tag_name":"v0.2.0","assets":[{"name":"notes.txt","browser_download_url":"${prefix}n"},
            {"name":"$name","browser_download_url":"$url","digest":$digest}]}"""

    @Test fun apkFromJson() {
        val a = ReleaseVersion.apkOf(release("a.apk", prefix + "v0.2.0/a.apk"), prefix)!!
        assertEquals("v0.2.0", a.tag)
        assertEquals(prefix + "v0.2.0/a.apk", a.url)
        assertEquals("ab12", a.sha256)
        assertNull(ReleaseVersion.apkOf(release("a.apk", prefix + "a.apk", "null"), prefix)!!.sha256)
    }

    @Test fun apkMissingOrElsewhere() {
        assertNull(ReleaseVersion.apkOf(release("a.zip", prefix + "a.zip"), prefix))
        assertNull(ReleaseVersion.apkOf(release("a.apk", "https://example.com/a.apk"), prefix))
        assertNull(ReleaseVersion.apkOf("""{"tag_name":"v0.2.0","assets":[]}""", prefix))
        assertNull(ReleaseVersion.apkOf("<html>", prefix))
    }

    @Test fun tagFromJson() {
        assertEquals("v0.2.0", ReleaseVersion.tagOf("""{"tag_name":"v0.2.0","name":"x"}"""))
        assertNull(ReleaseVersion.tagOf("""{"message":"Not Found"}"""))
        assertNull(ReleaseVersion.tagOf("<html>"))
        assertNull(ReleaseVersion.tagOf("""{"tag_name":"nightly"}"""))
    }
}
