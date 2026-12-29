// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.rime.update

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.attribute.BasicFileAttributes
import java.nio.file.attribute.FileTime

/** The shipped model is usable only by Fuyao full Pinyin. Keep package settings separate from
 * compatibility with the currently selected input scheme. A cached file alone never enables it. */
data class WanxiangStatus(
    val keyboardEdition: Boolean = false,
    val canToggle: Boolean = false,
    val installed: Boolean = false,
    val enabled: Boolean = false,
    val configured: Boolean = enabled,
    val compatible: Boolean = false,
    val canDownload: Boolean = false,
    val bytes: Long = 0,
    val version: String? = null,
    val installedVersion: String? = null,
    val local: Boolean = false,
    val releaseVersion: String? = null,
)

/** Local imports with no release filename need the model contract but cannot seed network deltas. */
@Serializable
internal data class WanxiangReceipt(val version: String, val keyboard: KeyboardPackage?) {
    val release get() = requireNotNull(RimeReleaseVersion.parse(version))

    fun status(root: File, currentSchema: String?, local: Boolean): WanxiangStatus {
        val source = grammarSetting(root)
        val compatible = currentSchema == SCHEMA
        val model = root.resolve(KeyboardPackage.MODEL)
        val present = Files.isRegularFile(model.toPath(), NOFOLLOW_LINKS) && model.length() in 1..MAX_PACKAGE_CONTENT_BYTES
        val verified = present && (keyboard == null || keyboard.verifiedForDisplay(model))
        val installedVersion = if (present) {
            root.resolve(KeyboardPackage.MODEL_VERSION).smallText(256)?.trim()?.takeIf { it.matches(Regex("[0-9]{8}")) }
        } else null
        return WanxiangStatus(
            keyboardEdition = keyboard != null,
            canToggle = source != null,
            installed = verified,
            enabled = verified && deployed(root) == true,
            configured = source == true,
            compatible = compatible,
            canDownload = keyboard != null,
            bytes = keyboard?.modelBytes ?: if (present) model.length() else 0,
            version = keyboard?.modelVersion ?: installedVersion,
            installedVersion = installedVersion,
            local = local,
            releaseVersion = keyboard?.version ?: RimeConfigInstaller.readLocalVersion(root)?.toString(),
        )
    }

    companion object {
        const val LOCAL = ".fuyaokeyboard-wanxiang.json"
        const val SCHEMA = "fuyao_rime"
        const val PATCH = "$SCHEMA.custom.yaml"
        private const val LANGUAGE = "wanxiang-lts-zh-hans"
        private const val SETTING = "\"grammar/language\": \"$LANGUAGE\""
        private val grammarLine = Regex("""(?m)^  (# )?${Regex.escape(SETTING)}(?=[ \t]*(?:#.*)?\r?$)""")

        // Avoid hashing a large grammar again when reopening the same settings panel. This cache
        // never authorizes activation, package installation, or reuse during an update.
        private data class CheckedModel(
            val file: File, val key: Any?, val size: Long, val modified: FileTime, val digest: String
        )
        @Volatile private var lastVerified: CheckedModel? = null

        private fun KeyboardPackage.verifiedForDisplay(model: File): Boolean {
            val attributes = Files.readAttributes(model.toPath(), BasicFileAttributes::class.java, NOFOLLOW_LINKS)
            if (!attributes.isRegularFile || modelBytes != null && attributes.size() != modelBytes) return false
            val current = CheckedModel(model, attributes.fileKey(), attributes.size(), attributes.lastModifiedTime(), modelSha256)
            if (lastVerified == current) return true
            if (!matchesModel(model.parentFile!!)) return false
            lastVerified = current
            return true
        }

        private fun File.smallText(limit: Long = 1L shl 20): String? {
            if (!Files.isRegularFile(toPath(), NOFOLLOW_LINKS) || length() !in 1..limit) return null
            return readText()
        }

        fun read(root: File): WanxiangReceipt? {
            RimeConfigInstaller.readLocalVersion(root)?.let { return WanxiangReceipt(it.toString(), null) }
            KeyboardPackage.read(root)?.let { return WanxiangReceipt(it.version, it) }
            val data = root.resolve(LOCAL).smallText(8192) ?: return null
            val receipt = Json.decodeFromString<WanxiangReceipt>(data)
            if (RimeReleaseVersion.parse(receipt.version) == null ||
                receipt.keyboard != null && receipt.keyboard.checked().version != receipt.version) {
                throw InvalidPackageException("Invalid local Wanxiang metadata")
            }
            return receipt
        }

        fun grammarSetting(root: File): Boolean? = root.resolve(PATCH).smallText()?.let { text ->
            grammarLine.findAll(text).singleOrNull()?.let { it.groups[1] == null }
        }

        /** Replace only FuyaoRime's known key, preserving custom fields, comments and line endings. */
        fun stagePatch(source: File, staging: File, enabled: Boolean): Boolean {
            val text = source.resolve(PATCH).smallText() ?: return false
            val line = grammarLine.findAll(text).singleOrNull() ?: return false
            val replacement = if (enabled) "  $SETTING" else "  # $SETTING"
            staging.resolve(PATCH).writeText(text.replaceRange(line.range, replacement))
            return true
        }

        /** Inspect the compiled schema, not just the draft patch. Only read the ordinary generated file. */
        fun deployed(root: File): Boolean? {
            val build = root.resolve("build")
            if (!Files.isDirectory(build.toPath(), NOFOLLOW_LINKS)) return null
            val yaml = build.resolve("$SCHEMA.schema.yaml").smallText(4L shl 20) ?: return null
            var grammar = false
            for (line in yaml.lineSequence()) {
                if (line.isBlank() || line.trimStart().startsWith("#")) continue
                if (!line.startsWith(" ")) grammar = line.trim() == "grammar:"
                if (grammar && line.startsWith("  language:")) {
                    return line.substringAfter(':').substringBefore('#').trim().trim('"', '\'') == LANGUAGE
                }
            }
            return false
        }
    }
}
