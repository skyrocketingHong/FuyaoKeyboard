/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 FuyaoKeyboard Contributors
 */
package ing.fuyaoskyrocket.keyboard.rime.update

import java.io.IOException

/** URLs of GitHub releases and the `releases/latest` redirect, which both release sources share. */
internal object GitHubReleases {

    private const val HOST = "https://github.com"

    /**
     * Tag of the newest release of `owner/repo`, read from where `releases/latest` redirects to.
     * The request goes to GitHub directly, never through a proxy prefix.
     */
    suspend fun fetchLatestTag(owner: String, repo: String): String {
        val finalUrl = HttpDownloader.resolveRedirects("${releasesUrl(owner, repo)}/latest")
        return tagFromReleasePageUrl(finalUrl, owner, repo)
            ?: throw IOException("No release of $owner/$repo found: releases/latest points to $finalUrl")
    }

    fun downloadUrl(owner: String, repo: String, tag: String, asset: String): String =
        "${releasesUrl(owner, repo)}/download/$tag/$asset"

    /**
     * The tag named by a release page of `owner/repo`, or null when [url] is not exactly such a page.
     * Owner and repo are compared case-insensitively, as GitHub does.
     */
    fun tagFromReleasePageUrl(url: String, owner: String, repo: String): String? {
        val prefix = "${releasesUrl(owner, repo)}/tag/"
        if (!url.startsWith(prefix, ignoreCase = true)) return null
        val tag = url.substring(prefix.length)
        return if (tag.isEmpty() || tag.any { it == '/' || it == '?' || it == '#' }) null else tag
    }

    private fun releasesUrl(owner: String, repo: String) = "$HOST/$owner/$repo/releases"
}
