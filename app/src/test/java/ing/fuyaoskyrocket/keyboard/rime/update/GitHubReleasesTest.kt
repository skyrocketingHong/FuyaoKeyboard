/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 FuyaoKeyboard Contributors
 */
package ing.fuyaoskyrocket.keyboard.rime.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class GitHubReleasesTest {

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
