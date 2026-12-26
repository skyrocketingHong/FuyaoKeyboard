/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 FuyaoKeyboard Contributors
 */
package ing.fuyaoskyrocket.keyboard.rime.update

import java.io.File
import java.io.IOException

/**
 * Full packages of any GitHub repository that publishes Rime configs in date versions.
 *
 * Release tags are read from the `releases/latest` redirect and may be `v20261210` or `20261210`. The asset of a
 * release is [assetPattern] with every `{version}` replaced by the version text, for example
 * `rime-ice-{version}.zip`. [proxyPrefix] is used for the download only.
 */
class GenericReleaseSource(
    private val owner: String,
    private val repo: String,
    private val assetPattern: String,
    proxyPrefix: String?,
    override val displayName: String = "$owner/$repo"
) : RimeConfigSource {

    override val id = "github:$owner/$repo"
    private val proxyPrefix = normalizeProxyPrefix(proxyPrefix)

    override suspend fun fetchLatestVersion(): RimeReleaseVersion {
        val tag = GitHubReleases.fetchLatestTag(owner, repo)
        return versionOfTag(tag) ?: throw IOException("Release tag of $owner/$repo is not a version: $tag")
    }

    override suspend fun fetchPackage(
        local: RimeReleaseVersion?,
        latest: RimeReleaseVersion,
        workDir: File,
        progress: DownloadProgress?
    ): FetchedPackage {
        // the tag decides the download URL, so it is looked up again and must still name the wanted version
        val tag = GitHubReleases.fetchLatestTag(owner, repo)
        check(versionOfTag(tag) == latest) { "Latest release of $owner/$repo changed from $latest to $tag" }
        val asset = assetPattern.replace("{version}", latest.toString())
        val url = applyProxyPrefix(proxyPrefix, GitHubReleases.downloadUrl(owner, repo, tag, asset))
        val file = HttpDownloader.download(url, workDir, progress)
        try {
            check(!inspectPackage(file).isDiff) { "Package ${file.name} contains ${IncrementalReadme.FILE_NAME}" }
            return FetchedPackage.Full(file, latest)
        } catch (e: Exception) {
            file.delete()
            throw e
        }
    }

    private fun versionOfTag(tag: String): RimeReleaseVersion? = RimeReleaseVersion.parse(tag.removePrefix("v"))
}
