// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.rime.update

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.security.MessageDigest
import java.util.zip.ZipFile

/** The digest identifies the uncompressed grammar, independently of the release date or ZIP. */
@Serializable
internal data class KeyboardPackage(
    val format: Int,
    val variant: String,
    val version: String,
    val modelSha256: String,
    val modelVersion: String,
    val modelOptional: Boolean = false,
    val modelBytes: Long? = null,
) {
    fun checked(): KeyboardPackage {
        if (format != 1 || variant != "keyboard" || RimeReleaseVersion.parse(version) == null ||
            !modelSha256.matches(Regex("[0-9a-f]{64}")) || !modelVersion.matches(Regex("[0-9]{8}")) ||
            modelBytes != null && modelBytes !in 1..MAX_PACKAGE_CONTENT_BYTES ||
            modelOptional && modelBytes == null) {
            throw InvalidPackageException("Unsupported keyboard manifest")
        }
        return this
    }

    fun matchesModel(directory: File): Boolean {
        val model = directory.resolve(MODEL)
        if (!Files.isRegularFile(model.toPath(), NOFOLLOW_LINKS) || model.length() !in 1..MAX_PACKAGE_CONTENT_BYTES ||
            modelBytes != null && modelBytes != model.length()) {
            return false
        }
        val hash = MessageDigest.getInstance("SHA-256")
        model.inputStream().use { stream ->
            val buffer = ByteArray(128 * 1024)
            while (true) {
                val count = stream.read(buffer)
                if (count < 0) break
                hash.update(buffer, 0, count)
            }
        }
        return hash.digest().toHexString() == modelSha256
    }

    /** Add just the verified model pair to the existing installation transaction. */
    fun prepareModel(
        directory: File, staging: File, zip: File?, extracted: ExtractedPackage, enabled: Boolean
    ): ExtractedPackage {
        if (extracted.incrementalReadme?.deletions?.any { it in MODEL_FILES || it == MANIFEST } == true) {
            throw InvalidPackageException("A keyboard diff cannot remove the model or its manifest")
        }
        if (!enabled && zip == null && extracted.topLevelEntries.none { it in MODEL_FILES }) {
            // The model may stay cached, even across a release with a different digest. It must
            // pass the new manifest before it can ever be activated. Never relabel a stale cache.
            return extracted
        }
        if (zip != null) {
            if (extracted.topLevelEntries.any { it in MODEL_FILES } ||
                inspectPackage(zip).let { it.isDiff || it.files.keys != MODEL_FILES ||
                    it.central.entries.any { entry -> entry.isDirectory || entry.path !in MODEL_FILES } }) {
                throw InvalidPackageException("Invalid Wanxiang model package")
            }
            extractPackage(zip, staging)
        }
        val bundled = staging.resolve(MODEL).exists()
        if (!matchesModel(if (bundled) staging else directory)) {
            throw InvalidPackageException("Choose the matching Wanxiang model ZIP or turn off Wanxiang.")
        }
        val versionFile = staging.resolve(MODEL_VERSION)
        if (versionFile.exists()) {
            if (!versionFile.isFile || versionFile.length() > 128 || versionFile.readText().trim() != modelVersion) {
                throw InvalidPackageException("Wanxiang version does not match the keyboard package")
            }
        } else {
            versionFile.writeText("$modelVersion\n")
        }
        val files = if (bundled) MODEL_FILES else setOf(MODEL_VERSION)
        return extracted.withFiles(files)
    }

    companion object {
        const val MANIFEST = "fuyaorime-keyboard.json"
        const val MODEL = "wanxiang-lts-zh-hans.gram"
        const val MODEL_VERSION = "$MODEL.version"
        private val MODEL_FILES = setOf(MODEL, MODEL_VERSION)
        private const val MAX_BYTES = 4096L
        private val json = Json { ignoreUnknownKeys = true }

        fun read(zip: File, inspection: PackageInspection): KeyboardPackage? {
            val entry = inspection.files[MANIFEST] ?: return null
            if (entry.size !in 1..MAX_BYTES) throw InvalidPackageException("Invalid keyboard manifest size")
            val bytes = ByteArrayOutputStream()
            ZipFile(zip).use { it.copyEntry(entry, bytes) }
            return parse(bytes.toString("UTF-8"))
        }

        fun read(directory: File): KeyboardPackage? {
            val file = directory.resolve(MANIFEST)
            if (!Files.exists(file.toPath(), NOFOLLOW_LINKS)) return null
            if (!Files.isRegularFile(file.toPath(), NOFOLLOW_LINKS) || file.length() !in 1..MAX_BYTES) {
                throw InvalidPackageException("Invalid keyboard manifest")
            }
            return parse(file.readText())
        }

        private fun parse(text: String): KeyboardPackage {
            val value = try {
                json.decodeFromString<KeyboardPackage>(text)
            } catch (e: IllegalArgumentException) {
                throw InvalidPackageException("Invalid keyboard manifest", e)
            }
            return value.checked()
        }
    }
}

internal fun ExtractedPackage.withFiles(files: Collection<String>) = copy(
    fileEntries = (fileEntries + files).distinct(),
    topLevelEntries = (topLevelEntries + files).distinct(),
)
