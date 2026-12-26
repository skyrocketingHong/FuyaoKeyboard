// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.data.emoji

import androidx.annotation.StringRes
import ing.fuyaoskyrocket.keyboard.R
import ing.fuyaoskyrocket.keyboard.input.picker.PickerData
import ing.fuyaoskyrocket.keyboard.rime.update.GitHubReleases
import ing.fuyaoskyrocket.keyboard.rime.update.HttpDownloader
import ing.fuyaoskyrocket.keyboard.rime.update.HttpException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*
import java.io.IOException
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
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

private val revisionName = Regex("[A-Za-z0-9][A-Za-z0-9._+-]{0,127}")

@Serializable
internal data class EmojiRevision(val version: String, val bytes: Long, val digest: String) {
    init {
        require(revisionName.matches(version))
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
    val url: String get() = resourceUrl(source, revision.version)
}

private fun resourceUrl(source: EmojiResource, version: String) = when (source) {
    EmojiResource.Google3D -> "https://media.githubusercontent.com/media/$GOOGLE/$version/$COLOR_PATH"
    EmojiResource.Monochrome -> "https://raw.githubusercontent.com/$FONTS/$version/$MONO_PATH"
    EmojiResource.AppleColor -> GitHubReleases.downloadUrl("samuelngs", "apple-emoji-ttf", version, APPLE_FILE)
    EmojiResource.Unicode -> UNICODE_URL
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
    ): EmojiUpdate = try {
        resolve(source, minimum, fetch)
    } catch (error: IOException) {
        currentCoroutineContext().ensureActive()
        if (source == EmojiResource.Unicode) throw error
        if (error is HttpException && error.statusCode !in setOf(403, 408, 429) && error.statusCode !in 500..599) throw error
        // All three fonts otherwise share a single unauthenticated API quota.
        // Resolve a fresh revision from the publisher's site, never a pinned mirror.
        webFont(source, fetch)
    }

    private suspend fun resolve(
        source: EmojiResource, minimum: String, fetch: suspend (String) -> ByteArray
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
                    lfsRevision(ref, Base64.getDecoder().decode(encoded).decodeToString())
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

    private fun lfsRevision(ref: String, raw: String): EmojiRevision {
        val (_, digest, size) = requireNotNull(pointer.matchEntire(raw.trimEnd())).groupValues
        return EmojiRevision(ref, size.toLong(), digest)
    }

    // The file feed follows the default branch. Its first entry is the last
    // change to this path, whereas the feed-level ID is the repository head.
    private suspend fun webFont(source: EmojiResource, fetch: suspend (String) -> ByteArray): EmojiUpdate {
        suspend fun text(url: String) = fetch(url).decodeToString(throwOnInvalidSequence = true)
        if (source == EmojiResource.AppleColor) {
            val tag = GitHubReleases.fetchLatestTag("samuelngs", "apple-emoji-ttf")
            require(revisionName.matches(tag))
            val assets = text("https://github.com/samuelngs/apple-emoji-ttf/releases/expanded_assets/$tag")
            val digest = appleAssetDigest(tag, assets)
            return EmojiUpdate(source, EmojiRevision(tag, remoteSize(resourceUrl(source, tag)), digest))
        }

        val color = source == EmojiResource.Google3D
        val repo = if (color) GOOGLE else FONTS
        val path = if (color) COLOR_PATH else MONO_PATH
        val feed = text("https://github.com/$repo/commits/HEAD/$path.atom")
        val entry = feed.substringAfter("<entry>", "").trimStart().substringBefore("</id>")
        val ref = entry.removePrefix("<id>tag:github.com,2008:Grit::Commit/")
        require(entry != ref && commit.matches(ref))
        val revision = if (color) {
            lfsRevision(ref, text("https://raw.githubusercontent.com/$repo/$ref/$path"))
        } else {
            val diff = text("https://github.com/$repo/commit/$ref.diff?full_index=1")
            val blob = monoBlob(diff)
            EmojiRevision(ref, remoteSize(resourceUrl(source, ref)), blob)
        }
        return EmojiUpdate(source, revision)
    }

    // Only accept the digest inside the exact Linux asset row, never a nearby
    // Windows font or a URL supplied by the page.
    internal fun appleAssetDigest(tag: String, assets: String): String {
        val path = "/samuelngs/apple-emoji-ttf/releases/download/$tag/$APPLE_FILE"
        val row = assets.substringAfter("href=\"$path\"", "").substringBefore("</li>", "")
        return sha256.findAll(row).map { it.groupValues[1] }.distinct().single()
    }

    internal fun monoBlob(diff: String): String {
        val path = "ofl/notoemoji/NotoEmoji[wght].ttf"
        val file = diff.substringAfter("diff --git a/$path b/$path\n", "").substringBefore("\ndiff --git ")
        val index = file.lineSequence().single { it.startsWith("index ") }
        return index.substringAfter("..", "").substringBefore(' ').also { require(commit.matches(it)) }
    }

    // Release pages round sizes. Probe a single byte before asking the user
    // to confirm a replacement, then verify the full file against its digest.
    private suspend fun remoteSize(url: String): Long {
        currentCoroutineContext().ensureActive()
        val connection = open(url)
        try {
            connection.setRequestProperty("Range", "bytes=0-0")
            val size = when (val status = connection.responseCode) {
                HttpURLConnection.HTTP_PARTIAL -> {
                    val range = connection.getHeaderField("Content-Range").orEmpty()
                    require(range.startsWith("bytes 0-0/"))
                    range.substringAfter('/').toLong()
                }
                HttpURLConnection.HTTP_OK -> connection.contentLengthLong
                else -> throw HttpException(status, url)
            }
            currentCoroutineContext().ensureActive()
            return size
        } finally {
            connection.disconnect()
        }
    }

    private fun open(url: String) = (URL(url).openConnection() as HttpURLConnection).apply {
        useCaches = false
        connectTimeout = HttpDownloader.CONNECT_TIMEOUT_MILLIS
        readTimeout = 15_000
        setRequestProperty("User-Agent", HttpDownloader.USER_AGENT)
        setRequestProperty("Accept-Encoding", "identity")
    }

    private suspend fun read(url: String): ByteArray {
        val context = currentCoroutineContext()
        context.ensureActive()
        val connection = open(url)
        val limit = if (url == UNICODE_URL) EmojiCatalog.BYTE_LIMIT else 512 * 1024
        val start = System.nanoTime()
        try {
            connection.instanceFollowRedirects = false
            val status = connection.responseCode
            if (status != HttpURLConnection.HTTP_OK) throw HttpException(status, url)
            val expected = connection.contentLengthLong
            require(expected in -1L..limit.toLong())
            val result = connection.inputStream.use { stream ->
                EmojiCatalog.readBounded(stream, limit) {
                    context.ensureActive()
                    if (System.nanoTime() - start >= 30_000_000_000L) throw SocketTimeoutException()
                }
            }
            if (expected != -1L && result.size.toLong() != expected) throw IOException("Incomplete emoji metadata")
            return result
        } finally {
            connection.disconnect()
        }
    }
}
