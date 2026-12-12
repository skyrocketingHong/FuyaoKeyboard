/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 FuyaoKeyboard Contributors
 */
package ing.fuyaoskyrocket.keyboard.rime.update

import kotlinx.coroutines.CancellationException
import timber.log.Timber
import java.io.File
import java.io.IOException

/**
 * Releases of a FuyaoRime config repository on GitHub.
 *
 * Full packages are `fuyaorime-<version>.zip` and diff packages `fuyaorime-<latest>-diff-from-<local>.zip`,
 * both attached to the `v<version>` release. When the diff package cannot be downloaded or does not apply,
 * the full package is used instead.
 *
 * [proxyPrefix], when given, is used for package downloads only; the latest version is always looked up on
 * GitHub directly.
 */
class FuyaoRimeReleaseSource(
    private val owner: String,
    private val repo: String,
    proxyPrefix: String?
) : RimeConfigSource {

    override val id = ID
    override val displayName = "FuyaoRime"
    private val proxyPrefix = normalizeProxyPrefix(proxyPrefix)

    override suspend fun fetchLatestVersion(): RimeReleaseVersion {
        val tag = GitHubReleases.fetchLatestTag(owner, repo)
        return RimeReleaseVersion.parse(tag.removePrefix("v")).takeIf { tag.startsWith("v") }
            ?: throw IOException("Release tag of $owner/$repo is not a version: $tag")
    }

    override suspend fun fetchPackage(
        local: RimeReleaseVersion?,
        latest: RimeReleaseVersion,
        workDir: File,
        progress: DownloadProgress?
    ): FetchedPackage = when (val choice = choosePackage(local, latest)) {
        PackageChoice.UpToDate, is PackageChoice.LocalNewer ->
            throw IllegalArgumentException("No package brings $local to $latest: $choice")
        is PackageChoice.Full -> fetchFull(latest, workDir, progress)
        is PackageChoice.Diff -> fetchDiffOrFull(choice.from, choice.to, workDir, progress)
    }

    private suspend fun fetchDiffOrFull(
        from: RimeReleaseVersion,
        to: RimeReleaseVersion,
        workDir: File,
        progress: DownloadProgress?
    ): FetchedPackage {
        try {
            val file = HttpDownloader.download(downloadUrl("v$to", diffAssetName(from, to)), workDir, progress)
            try {
                val readme = inspectPackage(file).incrementalReadme
                check(readme != null && readme.from == from && readme.to == to) {
                    "Diff package does not apply to $from -> $to: it applies to " +
                        (readme?.let { "${it.from} -> ${it.to}" }
                            ?: "nothing, it has no ${IncrementalReadme.FILE_NAME}")
                }
                return FetchedPackage.Diff(file, to, from)
            } catch (e: Exception) {
                file.delete()
                throw e
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Timber.w(e, "Diff package $from -> $to is unusable, falling back to the full package")
            return fetchFull(to, workDir, progress)
        }
    }

    private suspend fun fetchFull(
        version: RimeReleaseVersion,
        workDir: File,
        progress: DownloadProgress?
    ): FetchedPackage.Full {
        val file = HttpDownloader.download(downloadUrl("v$version", fullAssetName(version)), workDir, progress)
        try {
            val inspection = inspectPackage(file)
            check(!inspection.isDiff) { "Full package ${file.name} contains ${IncrementalReadme.FILE_NAME}" }
            return FetchedPackage.Full(file, version)
        } catch (e: Exception) {
            file.delete()
            throw e
        }
    }

    private fun downloadUrl(tag: String, asset: String): String =
        applyProxyPrefix(proxyPrefix, GitHubReleases.downloadUrl(owner, repo, tag, asset))

    companion object {
        const val ID = "fuyaorime"

        fun fullAssetName(version: RimeReleaseVersion): String = "fuyaorime-$version.zip"

        fun diffAssetName(from: RimeReleaseVersion, to: RimeReleaseVersion): String =
            "fuyaorime-$to-diff-from-$from.zip"
    }
}
