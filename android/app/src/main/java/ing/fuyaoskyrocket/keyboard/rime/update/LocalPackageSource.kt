/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 FuyaoKeyboard Contributors
 */
package ing.fuyaoskyrocket.keyboard.rime.update

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * A zip file the user picked, installed as a full package.
 *
 * [target] is the version encoded in the file name when it is `fuyaorime-<version>.zip`, otherwise [version].
 * The file is only read, never moved or deleted.
 */
class LocalPackageSource(
    val file: File,
    version: RimeReleaseVersion = RimeReleaseVersion.today(),
    val modelZip: File? = null,
) : RimeConfigSource {

    override val id = ID
    override val displayName = file.name
    private val fuyaoVersion = versionFromFileName(file.name)
    val isFuyaoPackage: Boolean get() = fuyaoVersion != null
    val target: RimeReleaseVersion = fuyaoVersion ?: version

    override suspend fun fetchLatestVersion(): RimeReleaseVersion = target

    override suspend fun fetchPackage(
        local: RimeReleaseVersion?,
        latest: RimeReleaseVersion,
        workDir: File,
        progress: DownloadProgress?
    ): FetchedPackage = withContext(Dispatchers.IO) {
        val manifest = KeyboardPackage.read(file, inspectPackage(file))
        val namedKeyboard = file.name.startsWith("fuyaorime-keyboard-")
        if (namedKeyboard && manifest == null || fuyaoVersion != null && manifest != null &&
            (!namedKeyboard || manifest.version != fuyaoVersion.toString())) {
            throw InvalidPackageException("The ZIP name and keyboard manifest disagree")
        }
        val version = manifest?.version?.let(RimeReleaseVersion::parse) ?: target
        FetchedPackage.Full(file, version)
    }

    companion object {
        const val ID = "local"

        private val FILE_NAME_PATTERN = Regex("fuyaorime-(?:keyboard-)?([0-9]{8}(?:-v[0-9]+)?)(?:-diff-from-[0-9]{8}(?:-v[0-9]+)?)?\\.zip")

        /** The system picker does not promise selection order. Confirm the pair from its contents. */
        internal fun pair(first: File, second: File): LocalPackageSource {
            val config = listOf(first, second).singleOrNull { file ->
                KeyboardPackage.read(file, inspectPackage(file)) != null
            } ?: throw InvalidPackageException("Choose one keyboard package and its Wanxiang model ZIP")
            return LocalPackageSource(config, modelZip = if (config == first) second else first)
        }

        fun versionFromFileName(fileName: String): RimeReleaseVersion? =
            FILE_NAME_PATTERN.matchEntire(fileName)?.let { RimeReleaseVersion.parse(it.groupValues[1]) }
    }
}
