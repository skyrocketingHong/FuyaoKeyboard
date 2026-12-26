/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 FuyaoKeyboard Contributors
 */
package ing.fuyaoskyrocket.keyboard.rime.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.assertNull
import org.junit.Test

class GitHubReleasesTest {

    @Test
    fun manualFuyaoSourceUsesFullAndIncrementalPackagesWithoutAPattern() {
        val expected = "skyrocketingHong/FuyaoRime"
        for (input in listOf("fuyaorime", " FuyaoRime ", expected, "https://github.com/$expected.git/")) {
            assertEquals(expected, ReleaseSourceConfig.repositoryOf(input))
        }
        val config = ReleaseSourceConfig(owner = "skyrocketingHong", repo = "FuyaoRime", assetPattern = "")
        assertTrue(config.source(null) is FuyaoRimeReleaseSource)
        assertEquals(FuyaoRimeReleaseSource.ID, config.id)
        assertTrue(config.copy(owner = "other", assetPattern = "rime-{version}.zip").source(null) is GenericReleaseSource)
        for (input in listOf("", "https://example.com/$expected", "owner/..", "owner/repo?x", "owner/repo/tree")) {
            assertNull(ReleaseSourceConfig.repositoryOf(input))
        }
        assertTrue(ReleaseSourceConfig.acceptsPattern("rime-{version}.zip"))
        assertFalse(ReleaseSourceConfig.acceptsPattern("other/{version}.zip"))
    }

    @Test
    fun tagIsReadFromTheReleasePageOfTheSameRepository() {
        fun tag(url: String) = GitHubReleases.tagFromReleasePageUrl(url, "o", "r")
        assertEquals("v20261210", tag("https://github.com/o/r/releases/tag/v20261210"))
        assertEquals("20261210", tag("https://github.com/o/r/releases/tag/20261210"))
        // GitHub treats owner and repo names case-insensitively
        assertEquals("v20261210", tag("https://github.com/O/R/releases/tag/v20261210"))
    }

    @Test
    fun otherPagesAreNotReleaseTags() {
        listOf(
            "https://github.com/o/r/releases", "https://github.com/o/r/releases/latest",
            "https://github.com/o/other/releases/tag/v20261210", "https://example.com/o/r/releases/tag/v20261210",
            "https://github.com/o/r/releases/tag/", "https://github.com/o/r/releases/tag/v1/extra",
            "https://github.com/o/r/releases/tag/v1?x=1", "https://github.com/o/r/releases/tagged/v1"
        ).forEach { assertNull(it, GitHubReleases.tagFromReleasePageUrl(it, "o", "r")) }
    }

    @Test
    fun assetDownloadUrl() {
        assertEquals(
            "https://github.com/o/r/releases/download/v20261210/fuyaorime-20261210.zip",
            GitHubReleases.downloadUrl("o", "r", "v20261210", "fuyaorime-20261210.zip")
        )
    }
}
