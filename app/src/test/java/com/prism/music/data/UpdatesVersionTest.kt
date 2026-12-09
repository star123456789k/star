package com.prism.music.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdatesVersionTest {

    @Test
    fun buildNumberComparison_sameBaseVersion() {
        assertTrue(UpdateChecker.isNewer("1.8.8-b77", "1.8.8-b76"))
        assertFalse(UpdateChecker.isNewer("1.8.8-b76", "1.8.8-b77"))
        assertFalse(UpdateChecker.isNewer("1.8.8-b76", "1.8.8-b76"))
        assertTrue(UpdateChecker.isNewer("1.8.8-b100", "1.8.8-b99"))
        assertTrue(UpdateChecker.isNewer("1.8.8.5-b77", "1.8.8.5-b76"))
        assertFalse(UpdateChecker.isNewer("1.8.8.5-b76", "1.8.8.5-b77"))
    }

    @Test
    fun buildNumberComparison_baseWithoutSuffixUpgradesToBuild() {
        assertTrue(UpdateChecker.isNewer("1.8.8.5-b1", "1.8.8.5"))
        assertTrue(UpdateChecker.isNewer("1.8.8-b76", "1.8.8"))
        assertFalse(UpdateChecker.isNewer("1.8.8.5", "1.8.8.5-b1"))
        assertFalse(UpdateChecker.isNewer("1.8.8", "1.8.8-b76"))
    }

    @Test
    fun baseVersionTakesPrecedenceOverBuildNumber() {
        assertTrue(UpdateChecker.isNewer("1.8.9-b1", "1.8.8-b999"))
        assertFalse(UpdateChecker.isNewer("1.8.8-b999", "1.8.9-b1"))
        assertTrue(UpdateChecker.isNewer("1.10.0", "1.9.2"))
        assertTrue(UpdateChecker.isNewer("v1.8.8-b77", "1.8.8-b76"))
    }

    @Test
    fun repoAndRedirectParsingMatchStarReleaseFormat() {
        assertEquals("star123456789k/star", UpdateChecker.REPO)
        assertEquals("Prism-release.apk", UpdateChecker.RELEASE_APK_NAME)
        assertEquals(
            "1.8.8.5-b77",
            UpdateChecker.versionFromLatestRedirect(
                "https://github.com/star123456789k/star/releases/tag/v1.8.8.5-b77"
            ),
        )
        assertNull(UpdateChecker.versionFromLatestRedirect("https://github.com/star123456789k/star/releases"))
    }
}
