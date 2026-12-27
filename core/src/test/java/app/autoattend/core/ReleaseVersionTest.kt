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

    @Test fun tagFromJson() {
        assertEquals("v0.2.0", ReleaseVersion.tagOf("""{"tag_name":"v0.2.0","name":"x"}"""))
        assertNull(ReleaseVersion.tagOf("""{"message":"Not Found"}"""))
        assertNull(ReleaseVersion.tagOf("<html>"))
        assertNull(ReleaseVersion.tagOf("""{"tag_name":"nightly"}"""))
    }
}
