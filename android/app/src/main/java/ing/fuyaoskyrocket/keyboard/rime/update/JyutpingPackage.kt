// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.rime.update

import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.security.MessageDigest

/** An add-on must never replace the full installation, its receipts, or a user's own files.
 * Pin the two uncompressed files produced by FuyaoRime's scripts/build_jyutping.py, version 1. */
internal object JyutpingPackage {
    private val expected = mapOf(
        "fuyao_jyutping.schema.yaml" to "957b17fd04174c72147e44c2bf006e2607508bf5b830da59cf5629a95c17cb01",
        "fuyao_jyutping.dict.yaml" to "d09fe7b887e64eedee35ffdc7ed30984ccf8d9a9a5664bf2eda24efe87fa1e54"
    )

    private fun matches(file: File, digest: String): Boolean {
        if (!Files.isRegularFile(file.toPath(), NOFOLLOW_LINKS) || file.length() !in 1..8_388_608L) return false
        val sha = MessageDigest.getInstance("SHA-256")
        file.inputStream().buffered().use { input ->
            val buffer = ByteArray(65536)
            while (true) {
                val size = input.read(buffer)
                if (size < 0) break
                sha.update(buffer, 0, size)
            }
        }
        return sha.digest().toHexString() == digest
    }

    fun stage(zip: File, contents: ExtractedPackage, root: File, staging: File): ExtractedPackage? {
        if (!zip.name.startsWith("FuyaoJyutping-", ignoreCase = true) &&
            contents.fileEntries.none { it in expected }) return null
        if (contents.incrementalReadme != null || contents.fileEntries.toSet() != expected.keys ||
            inspectPackage(zip).central.entries.any { it.isDirectory || it.path !in expected }) {
            throw InvalidPackageException("A Jyutping add-on must contain only its scheme and dictionary")
        }
        for ((path, digest) in expected) {
            if (!matches(staging.resolve(path), digest)) throw InvalidPackageException("Unsupported Jyutping data")
            val current = root.resolve(path)
            if (!Files.notExists(current.toPath(), NOFOLLOW_LINKS) && !matches(current, digest)) {
                throw InvalidPackageException("A different Jyutping file already exists")
            }
        }

        // A new profile has no enabled schemas. Add the initial selection only on an empty installation.
        val defaults = "default.custom.yaml"
        val existing = if (root.exists()) root.list() ?: throw InvalidPackageException("Cannot inspect Rime files")
            else emptyArray()
        if (existing.any { it == defaults || it == "default.yaml" || it.endsWith(".schema.yaml") }) return contents
        staging.resolve(defaults).writeText("patch:\n  schema_list:\n    - schema: fuyao_jyutping\n")
        return contents.withFiles(listOf(defaults))
    }
}
