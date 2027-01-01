// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.data

import ing.fuyaoskyrocket.keyboard.rime.update.HttpDownloader
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.SocketTimeoutException
import java.net.URI
import java.net.URISyntaxException
import java.net.URL
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import java.util.Base64
import javax.net.ssl.HttpsURLConnection
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

internal class SyncConflict : IOException("WebDAV precondition failed")

/** One existing collection, no listing, directory creation, redirects or unconditional writes. */
internal class SyncDav(
    url: String, username: String, password: String,
    private val open: (URL) -> HttpsURLConnection = { it.openConnection() as HttpsURLConnection }
) {
    companion object {
        private val blob = Regex("fuyao-[0-9a-f]{64}\\.bin")
        private val strong = Regex("\"[!#-~]*\"")

        fun validate(url: String, username: String) {
            require(username.isNotBlank() && username.none { it == ':' || it.isISOControl() })
            val directory = try {
                URI(url)
            } catch (_: URISyntaxException) {
                // URI exceptions may quote an address containing credentials.
                throw IllegalArgumentException("Invalid WebDAV directory")
            }
            require(directory.scheme.equals("https", ignoreCase = true) && !directory.host.isNullOrBlank() &&
                directory.rawUserInfo == null && directory.rawQuery == null && directory.rawFragment == null &&
                !directory.rawAuthority.endsWith(':') && (directory.port == -1 || directory.port in 1..65535))
            val path = directory.path
            require(path.none { it.isISOControl() || it == '\\' || it == '%' } &&
                path.count { it == '/' } == directory.rawPath.count { it == '/' } &&
                path.split('/').none { it == "." || it == ".." })
        }
    }

    private val directory: String
    private val authorization: String

    init {
        validate(url, username)
        require(password.isNotEmpty() && password.none(Char::isISOControl))
        directory = URI(url).toASCIIString().trimEnd('/') + "/"
        val bytes = "$username:$password".encodeToByteArray()
        try {
            authorization = "Basic " + Base64.getEncoder().encodeToString(bytes)
        } finally {
            bytes.fill(0)
        }
    }

    /** Probe an immutable object without downloading it again. HEAD may omit Content-Length. */
    suspend fun exists(name: String): Boolean = request(name) { connection, _ ->
        connection.requestMethod = "HEAD"
        when (val status = connection.responseCode) {
            404 -> false
            in 200..299 -> {
                val size = connection.contentLengthLong
                size == -1L || size > 0
            }
            else -> throw IOException("WebDAV HEAD failed ($status)")
        }
    }

    /** A missing object leaves no file. Partial bytes never replace the caller's staging file. */
    suspend fun read(name: String, destination: File, limit: Long): String? = withContext(Dispatchers.IO) {
        require(limit > 0)
        val target = destination.absoluteFile.toPath()
        val temp = Files.createTempFile(target.parent, ".dav-", ".part")
        try {
            val tag = request(name) { connection, context ->
                val status = connection.responseCode
                if (status == 404) return@request null
                if (status !in 200..299) throw IOException("WebDAV GET failed ($status)")
                val size = connection.contentLengthLong
                if (size > limit) throw IOException("WebDAV download exceeds limit")
                connection.inputStream.use { input ->
                    Files.newOutputStream(temp).buffered().use { output ->
                        transfer(input, output, context, limit, size)
                    }
                }
                val etag = connection.headerFields.entries
                    .filter { it.key.equals("ETag", ignoreCase = true) }.flatMap { it.value }.singleOrNull()
                etag?.takeIf(strong::matches).orEmpty()
            }
            coroutineContext.ensureActive()
            if (tag == null) {
                // A pre-created empty temporary file is also a valid destination.
                if (Files.isRegularFile(target, NOFOLLOW_LINKS) && Files.size(target) == 0L) Files.delete(target)
            } else {
                Files.move(temp, target, REPLACE_EXISTING)
            }
            tag
        } finally {
            Files.deleteIfExists(temp)
        }
    }

    suspend fun write(name: String, source: File, match: String? = null) = request(name) { connection, context ->
        require(match == null || strong.matches(match))
        require(Files.isRegularFile(source.toPath(), NOFOLLOW_LINKS))
        val size = Files.size(source.toPath())
        connection.requestMethod = "PUT"
        connection.doOutput = true
        connection.setFixedLengthStreamingMode(size)
        connection.setRequestProperty("Content-Type", "application/octet-stream")
        if (match == null) connection.setRequestProperty("If-None-Match", "*")
        else connection.setRequestProperty("If-Match", match)
        connection.outputStream.use { output ->
            source.inputStream().use { input -> transfer(input, output, context, size, size) }
        }
        context.ensureActive()
        when (val status = connection.responseCode) {
            in 200..299 -> Unit
            409, 412, 428 -> throw SyncConflict()
            else -> throw IOException("WebDAV PUT failed ($status)")
        }
    }

    private fun transfer(input: InputStream, output: OutputStream, context: CoroutineContext, limit: Long, expected: Long) {
        val buffer = ByteArray(64 * 1024)
        var total = 0L
        while (true) {
            context.ensureActive()
            val n = input.read(buffer)
            if (n < 0) break
            if (n > limit - total) throw IOException("WebDAV transfer exceeds limit")
            output.write(buffer, 0, n)
            total += n
        }
        if (expected >= 0 && total != expected) throw IOException("Incomplete WebDAV transfer")
    }

    private suspend fun <T> request(
        name: String, body: (HttpsURLConnection, CoroutineContext) -> T
    ): T = withContext(Dispatchers.IO) {
        require(name == "fuyao-v1.index" || blob.matches(name))
        // HttpURLConnection has no write timeout. Bound the entire exchange and disconnect on cancellation.
        val result = withTimeoutOrNull(120_000L) {
            suspendCancellableCoroutine<Result<T>> { continuation ->
                val connection = open(URI(directory + name).toURL())
                continuation.invokeOnCancellation { connection.disconnect() }
                val response = runCatching {
                    try {
                        continuation.context.ensureActive()
                        connection.instanceFollowRedirects = false
                        connection.useCaches = false
                        connection.connectTimeout = HttpDownloader.CONNECT_TIMEOUT_MILLIS
                        connection.readTimeout = HttpDownloader.READ_TIMEOUT_MILLIS
                        connection.setRequestProperty("User-Agent", HttpDownloader.USER_AGENT)
                        connection.setRequestProperty("Accept-Encoding", "identity")
                        connection.setRequestProperty("Authorization", authorization)
                        body(connection, continuation.context)
                    } finally {
                        connection.disconnect()
                    }
                }
                continuation.resumeWith(Result.success(response))
            }
        } ?: throw SocketTimeoutException("WebDAV transfer timed out")
        result.getOrThrow()
    }
}
