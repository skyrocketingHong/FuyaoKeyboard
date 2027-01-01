/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 FuyaoKeyboard Contributors
 */
package ing.fuyaoskyrocket.keyboard.rime.update

import java.io.File

/** Receives download progress. [total] is -1 when the content length is unknown. */
fun interface DownloadProgress {
    fun onProgress(bytes: Long, total: Long)
}

sealed interface FetchedPackage {
    /** The zip file, downloaded or picked by the user. */
    val file: File

    /** Version the package installs. */
    val target: RimeReleaseVersion

    data class Full(override val file: File, override val target: RimeReleaseVersion) : FetchedPackage

    /** Changes a config of version [from] into version [target]. */
    data class Diff(
        override val file: File,
        override val target: RimeReleaseVersion,
        val from: RimeReleaseVersion
    ) : FetchedPackage
}

interface RimeConfigSource {
    /** Stable key the installed version is stored under. */
    val id: String

    val displayName: String

    /** The newest released version. */
    suspend fun fetchLatestVersion(): RimeReleaseVersion

    /**
     * Downloads, or otherwise picks, a package that brings [local] to [latest] into [workDir] and returns it.
     * A null [local] always yields the full package; implementations may fall back to the full package when a
     * diff is not available.
     */
    suspend fun fetchPackage(
        local: RimeReleaseVersion?,
        latest: RimeReleaseVersion,
        workDir: File,
        progress: DownloadProgress?
    ): FetchedPackage
}

/** The package that brings an installed config to a newer release. See [choosePackage]. */
sealed interface PackageChoice {
    data object UpToDate : PackageChoice
    data class LocalNewer(val local: RimeReleaseVersion) : PackageChoice
    data class Full(val target: RimeReleaseVersion) : PackageChoice
    data class Diff(val from: RimeReleaseVersion, val to: RimeReleaseVersion) : PackageChoice
}

/**
 * Decides how to get from [local] to [latest]:
 * nothing to do when they are equal, never a downgrade when [local] is newer, the full [PackageChoice.Full]
 * package when nothing valid is installed, otherwise the [PackageChoice.Diff] package from [local] to [latest].
 */
fun choosePackage(local: RimeReleaseVersion?, latest: RimeReleaseVersion): PackageChoice = when {
    local == latest -> PackageChoice.UpToDate
    local != null && local > latest -> PackageChoice.LocalNewer(local)
    local == null -> PackageChoice.Full(latest)
    else -> PackageChoice.Diff(local, latest)
}
