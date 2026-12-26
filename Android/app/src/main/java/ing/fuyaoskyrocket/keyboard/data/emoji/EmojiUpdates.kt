// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.data.emoji

import androidx.annotation.StringRes
import ing.fuyaoskyrocket.keyboard.R
import ing.fuyaoskyrocket.keyboard.input.picker.PickerData
import ing.fuyaoskyrocket.keyboard.rime.update.GitHubReleases
import ing.fuyaoskyrocket.keyboard.rime.update.HttpDownloader
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.Base64

internal enum class EmojiResource(val id: String, @StringRes val label: Int) {
    Monochrome("monochrome", R.string.emoji_mono),
    Google3D("google_3d", R.string.emoji_google_3d),
    AppleColor("apple_color", R.string.emoji_apple_color),
    Unicode("unicode", R.string.emoji_catalog);

    fun supportsTone(text: String) = this != Monochrome || text.codePoints().noneMatch { it in 0x1F3FB..0x1F3FF }

    companion object {
        val fonts = entries - Unicode
        fun saved(id: String?, legacyMono: Boolean) =
            if (id == null && legacyMono) Monochrome else fonts.firstOrNull { it.id == id }
    }
}

@Serializable
internal data class EmojiRevision(val version: String, val bytes: Long, val digest: String) {
    init {
        require(version.matches(Regex("[A-Za-z0-9][A-Za-z0-9._+-]{0,127}")))
        require(bytes in 1..(384L shl 20))
        require(digest.matches(Regex("[a-f0-9]{40}|[a-f0-9]{64}")))
    }

    val displayVersion get() = if (version.length == 40) version.take(8) else version
    fun matches(other: EmojiRevision) = bytes == other.bytes && digest == other.digest
}

/** Resolve once per user request. Only the validated revision, never a server-provided URL, enters the download. */
internal data class EmojiUpdate(
    val source: EmojiResource, val revision: EmojiRevision, val catalogBytes: ByteArray? = null
) {
    val url: String get() = when (source) {
        EmojiResource.Google3D -> "https://media.githubusercontent.com/media/$GOOGLE/${revision.version}/$COLOR_PATH"
        EmojiResource.Monochrome -> "https://raw.githubusercontent.com/$FONTS/${revision.version}/$MONO_PATH"
        EmojiResource.AppleColor -> GitHubReleases.downloadUrl("samuelngs", "apple-emoji-ttf", revision.version, APPLE_FILE)
        EmojiResource.Unicode -> UNICODE_URL
    }
}

private const val API = "https://api.github.com/repos"
private const val GOOGLE = "googlefonts/noto-emoji"
private const val FONTS = "google/fonts"
private const val COLOR_PATH = "3D/fonts/Noto-3D-128.ttf"
private const val MONO_PATH = "ofl/notoemoji/NotoEmoji%5Bwght%5D.ttf"
private const val APPLE_FILE = "AppleColorEmoji-Linux.ttf"
private const val UNICODE_URL = "https://www.unicode.org/Public/emoji/latest/emoji-test.txt"

internal object EmojiUpdates {
    private val commit = Regex("[0-9a-f]{40}")
    private val sha256 = Regex("sha256:([0-9a-f]{64})")
    private val pointer = Regex("""version https://git-lfs.github.com/spec/v1\noid sha256:([0-9a-f]{64})\nsize ([0-9]+)""")
    val groups get() = PickerData.Emoji.map { it.second }

    suspend fun latest(
        source: EmojiResource, minimum: String,
        fetch: suspend (String) -> ByteArray = ::read
    ): EmojiUpdate {
        suspend fun json(url: String) = Json.parseToJsonElement(fetch(url).decodeToString(throwOnInvalidSequence = true))
        return when (source) {
            EmojiResource.Google3D, EmojiResource.Monochrome -> {
                val color = source == EmojiResource.Google3D
                val repo = if (color) GOOGLE else FONTS
                val path = if (color) COLOR_PATH else MONO_PATH
                // Query the default branch for the last change to this specific file.
                val head = json("$API/$repo/commits?path=$path&per_page=1").jsonArray.single().jsonObject
                val ref = head.getValue("sha").jsonPrimitive.content
                require(commit.matches(ref))
                val file = json("$API/$repo/contents/$path?ref=$ref").jsonObject
                require(file.getValue("type").jsonPrimitive.content == "file")
                val release = if (color) {
                    require(file.getValue("path").jsonPrimitive.content == COLOR_PATH)
                    require(file.getValue("encoding").jsonPrimitive.content == "base64")
                    val encoded = file.getValue("content").jsonPrimitive.content.filterNot(Char::isWhitespace)
                    val raw = Base64.getDecoder().decode(encoded).decodeToString().trimEnd()
                    val (_, digest, size) = requireNotNull(pointer.matchEntire(raw)).groupValues
                    EmojiRevision(ref, size.toLong(), digest)
                } else {
                    require(file.getValue("path").jsonPrimitive.content == "ofl/notoemoji/NotoEmoji[wght].ttf")
                    val blob = file.getValue("sha").jsonPrimitive.content
                    require(commit.matches(blob))
                    EmojiRevision(ref, file.getValue("size").jsonPrimitive.long, blob)
                }
                EmojiUpdate(source, release)
            }
            EmojiResource.AppleColor -> {
                val release = json("$API/samuelngs/apple-emoji-ttf/releases/latest").jsonObject
                require(!release.getValue("draft").jsonPrimitive.boolean && !release.getValue("prerelease").jsonPrimitive.boolean)
                val tag = release.getValue("tag_name").jsonPrimitive.content
                val file = release.getValue("assets").jsonArray.map { it.jsonObject }.single {
                    it["name"]?.jsonPrimitive?.content == APPLE_FILE
                }
                val digest = requireNotNull(sha256.matchEntire(file.getValue("digest").jsonPrimitive.content))
                EmojiUpdate(source, EmojiRevision(tag, file.getValue("size").jsonPrimitive.long, digest.groupValues[1]))
            }
            EmojiResource.Unicode -> {
                // Unicode publishes the list itself. Keep this bounded snapshot for confirmation
                // instead of fetching a different copy when the user taps Update.
                val bytes = fetch(UNICODE_URL)
                val catalog = EmojiCatalog.parse(bytes, groups, minimum)
                val digest = MessageDigest.getInstance("SHA-256").digest(bytes).toHexString()
                EmojiUpdate(source, EmojiRevision(catalog.version, bytes.size.toLong(), digest), bytes)
            }
        }
    }

    private suspend fun read(url: String): ByteArray {
        val context = currentCoroutineContext()
        context.ensureActive()
        val connection = URL(url).openConnection() as HttpURLConnection
        val limit = if (url == UNICODE_URL) EmojiCatalog.BYTE_LIMIT else 512 * 1024
        val start = System.nanoTime()
        try {
            connection.instanceFollowRedirects = false
            connection.useCaches = false
            connection.connectTimeout = 10_000
            connection.readTimeout = 10_000
            connection.setRequestProperty("User-Agent", HttpDownloader.USER_AGENT)
            connection.setRequestProperty("Accept-Encoding", "identity")
            check(connection.responseCode == HttpURLConnection.HTTP_OK)
            val expected = connection.contentLengthLong
            require(expected in -1L..limit.toLong())
            val result = connection.inputStream.use { stream ->
                EmojiCatalog.readBounded(stream, limit) {
                    context.ensureActive()
                    check(System.nanoTime() - start < 30_000_000_000L)
                }
            }
            require(expected == -1L || result.size.toLong() == expected)
            return result
        } finally {
            connection.disconnect()
        }
    }
}
