/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 FuyaoKeyboard Contributors
 */
package ing.fuyaoskyrocket.keyboard.rime.update

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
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
    proxyPrefix: String?,
    val keyboardEdition: Boolean = false,
) : RimeConfigSource {

    override val id = if (keyboardEdition) KEYBOARD_ID else ID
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
            val file = HttpDownloader.download(downloadUrl("v$to", diffAssetName(from, to, keyboardEdition)), workDir, progress)
            try {
                val readme = validate(file, to).incrementalReadme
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
        val file = HttpDownloader.download(downloadUrl("v$version", fullAssetName(version, keyboardEdition)), workDir, progress)
        try {
            val inspection = validate(file, version)
            check(!inspection.isDiff) { "Full package ${file.name} contains ${IncrementalReadme.FILE_NAME}" }
            return FetchedPackage.Full(file, version)
        } catch (e: Exception) {
            file.delete()
            throw e
        }
    }

    private suspend fun validate(file: File, target: RimeReleaseVersion) = withContext(Dispatchers.IO) {
        val inspection = inspectPackage(file)
        val manifest = KeyboardPackage.read(file, inspection)
        if ((manifest != null) != keyboardEdition || manifest != null && manifest.version != target.toString()) {
            throw InvalidPackageException("FuyaoRime package edition or version mismatch")
        }
        inspection
    }

    internal suspend fun fetchModelIfNeeded(
        fetched: FetchedPackage, rimeDir: File, workDir: File, progress: DownloadProgress?
    ): File? {
        if (!keyboardEdition) return null
        val reuse = withContext(Dispatchers.IO) {
            val manifest = checkNotNull(KeyboardPackage.read(fetched.file, inspectPackage(fetched.file)))
            manifest.matchesModel(rimeDir)
        }
        if (reuse) return null
        return downloadModel(fetched.target, workDir, progress)
    }

    internal suspend fun downloadModel(version: RimeReleaseVersion, workDir: File, progress: DownloadProgress?) =
        HttpDownloader.download(downloadUrl("v$version", "fuyaorime-model-$version.zip"), workDir, progress)

    internal fun standardEdition() = FuyaoRimeReleaseSource(owner, repo, proxyPrefix)

    private fun downloadUrl(tag: String, asset: String): String =
        applyProxyPrefix(proxyPrefix, GitHubReleases.downloadUrl(owner, repo, tag, asset))

    companion object {
        const val ID = "fuyaorime"

        const val KEYBOARD_ID = "fuyaorime-keyboard"

        fun fullAssetName(version: RimeReleaseVersion, keyboard: Boolean = false): String =
            "${if (keyboard) KEYBOARD_ID else ID}-$version.zip"

        fun diffAssetName(from: RimeReleaseVersion, to: RimeReleaseVersion, keyboard: Boolean = false): String =
            "${if (keyboard) KEYBOARD_ID else ID}-$to-diff-from-$from.zip"
    }
}
