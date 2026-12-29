/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 FuyaoKeyboard Contributors
 */
package ing.fuyaoskyrocket.keyboard.rime.update

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URI
import java.net.URISyntaxException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/** A response outside the 2xx range. [statusCode] and [url] tell which request failed. */
class HttpException(val statusCode: Int, val url: String) : IOException("HTTP $statusCode: $url")

/**
 * HTTP access on top of [HttpURLConnection]. Blocking calls run on [Dispatchers.IO].
 *
 * Closing a connection from another thread does not reliably interrupt a blocking read, so reads use a short
 * socket timeout instead: a read that gets nothing for two seconds returns to the coroutine, which then either
 * gives up because it was cancelled, or keeps reading. Cancellation is therefore noticed within two seconds,
 * and a request still fails once nothing has arrived for [READ_TIMEOUT_MILLIS].
 */
object HttpDownloader {

    const val USER_AGENT = "FuyaoKeyboard"
    const val MAX_REDIRECT_HOPS = 10

    /** Longest wait for a connection to the host. */
    const val CONNECT_TIMEOUT_MILLIS = 15_000

    /** Longest wait for data of a response, headers or body, on one request. */
    const val READ_TIMEOUT_MILLIS = 60_000
    private const val POLL_MILLIS = 2_000
    private const val HTTP_BUFFER_SIZE = 64 * 1024
    private val REDIRECT_STATUSES = setOf(301, 302, 303, 307, 308)
    private val SAFE_FILE_NAME = Regex("[A-Za-z0-9._-]+")

    /**
     * Follows the redirect chain that starts at [url], one `Location` header at a time, and returns the URL of the
     * final response. At most [maxHops] redirects are followed.
     *
     * @throws HttpException when a request answers with an error status
     * @throws IOException when the chain is longer than [maxHops], or a `Location` header cannot be resolved
     */
    suspend fun resolveRedirects(url: String, maxHops: Int = MAX_REDIRECT_HOPS): String =
        withContext(Dispatchers.IO) {
            var current = url
            for (hop in 0..maxHops) {
                val target = request(current, followRedirects = false) { connection, _ ->
                    val status = connection.responseCode
                    if (status >= 400) throw HttpException(status, current)
                    val location = connection.getHeaderField("Location")
                    if (status in REDIRECT_STATUSES && location != null) resolveLocation(current, location) else null
                }
                if (target == null) return@withContext current
                if (hop == maxHops) break
                current = target
            }
            throw IOException("Too many redirects (more than $maxHops) starting from $url")
        }

    /** Size previews never consume an archive. Unsupported HEAD is not a zero-byte package. */
    internal suspend fun contentLength(url: String): Long? =
        request(url, followRedirects = true, head = true) { connection, _ ->
            connection.contentLengthLong.takeIf { connection.responseCode == 200 && it in 1..MAX_PACKAGE_FILE_BYTES }
        }

    /**
     * Downloads [url] into [workDir], streaming to a temporary file that is renamed to the last path segment of
     * [url] once complete. Redirects are followed by [HttpURLConnection].
     *
     * @throws HttpException when the final response is outside the 2xx range
     * @throws IOException when the connection fails or ends before all announced bytes arrived
     */
    suspend fun download(url: String, workDir: File, progress: DownloadProgress?): File =
        withContext(Dispatchers.IO) {
            Files.createDirectories(workDir.toPath())
            val temp = Files.createTempFile(workDir.toPath(), "download-", ".part").toFile()
            try {
                request(url, followRedirects = true) { connection, isCancelled ->
                    val status = connection.responseCode
                    if (status !in 200..299) throw HttpException(status, url)
                    val total = connection.contentLengthLong
                    if (total > MAX_PACKAGE_FILE_BYTES) throw InvalidPackageException("ZIP exceeds the size limit")
                    var bytes = 0L
                    var lastDataNanos = System.nanoTime()
                    progress?.onProgress(0, total)
                    connection.inputStream.use { input ->
                        temp.outputStream().buffered().use { output ->
                            val buffer = ByteArray(HTTP_BUFFER_SIZE)
                            while (true) {
                                if (isCancelled()) throw CancellationException("Download cancelled")
                                val read = read(input, buffer, lastDataNanos, isCancelled)
                                if (read < 0) break
                                bytes += read
                                if (bytes > MAX_PACKAGE_FILE_BYTES) throw InvalidPackageException("ZIP exceeds the size limit")
                                output.write(buffer, 0, read)
                                lastDataNanos = System.nanoTime()
                                progress?.onProgress(bytes, total)
                            }
                        }
                    }
                    if (total >= 0 && bytes != total) {
                        throw IOException("Incomplete download from $url: expected $total bytes, got $bytes")
                    }
                }
                val target = File(workDir, fileNameFromUrl(url))
                Files.move(temp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
                target
            } catch (e: Throwable) {
                temp.delete()
                throw e
            }
        }

    /**
     * Opens [url] on the IO dispatcher, waits for the status line and hands the connection to [block], which
     * does not close it. [isCancelled] turns true once the coroutine is cancelled. The connection is closed
     * however [block] ends.
     */
    private suspend fun <T> request(
        url: String,
        followRedirects: Boolean,
        head: Boolean = false,
        block: (connection: HttpURLConnection, isCancelled: () -> Boolean) -> T
    ): T = withContext(Dispatchers.IO) {
        val job = currentCoroutineContext()[Job] ?: error("The coroutine has no job")
        val isCancelled = { !job.isActive }
        val connection = awaitHeaders(url, followRedirects, head, isCancelled)
        try {
            block(connection, isCancelled)
        } finally {
            connection.disconnect()
        }
    }

    /** Opens the URL and waits for the status line, starting over whenever nothing arrives for [POLL_MILLIS]. */
    private fun awaitHeaders(
        url: String,
        followRedirects: Boolean,
        head: Boolean,
        isCancelled: () -> Boolean
    ): HttpURLConnection {
        val deadlineNanos = System.nanoTime() + READ_TIMEOUT_MILLIS * 1_000_000L
        while (true) {
            val connection = open(url, followRedirects)
            try {
                if (head) connection.requestMethod = "HEAD"
                connection.responseCode
                return connection
            } catch (e: SocketTimeoutException) {
                connection.disconnect()
                if (isCancelled()) throw CancellationException("HTTP request cancelled")
                if (System.nanoTime() - deadlineNanos >= 0) throw e
            } catch (e: Exception) {
                connection.disconnect()
                throw e
            }
        }
    }

    /** One read. A stall ends it only when the coroutine is cancelled or it outlasts [READ_TIMEOUT_MILLIS]. */
    private fun read(input: InputStream, buffer: ByteArray, lastDataNanos: Long, isCancelled: () -> Boolean): Int {
        while (true) {
            try {
                return input.read(buffer)
            } catch (e: SocketTimeoutException) {
                if (isCancelled()) throw CancellationException("HTTP request cancelled")
                if (System.nanoTime() - lastDataNanos >= READ_TIMEOUT_MILLIS * 1_000_000L) throw e
            }
        }
    }

    private fun open(url: String, followRedirects: Boolean): HttpURLConnection {
        val stream = try {
            URI(url).toURL().openConnection()
        } catch (e: URISyntaxException) {
            throw IOException("Invalid URL: $url", e)
        }
        val connection = stream as? HttpURLConnection ?: throw IOException("Not an HTTP URL: $url")
        connection.connectTimeout = CONNECT_TIMEOUT_MILLIS
        connection.readTimeout = POLL_MILLIS
        connection.instanceFollowRedirects = followRedirects
        connection.setRequestProperty("User-Agent", USER_AGENT)
        return connection
    }

    private fun resolveLocation(current: String, location: String): String {
        val target = try {
            URI(current).resolve(URI(location.trim())).toString()
        } catch (e: URISyntaxException) {
            throw IOException("Invalid redirect from $current to '$location'", e)
        }
        if (!target.startsWith("https://") && !target.startsWith("http://")) {
            throw IOException("Unsupported redirect target: $target")
        }
        return target
    }

    private fun fileNameFromUrl(url: String): String {
        val name = url.substringBefore('#').substringBefore('?').substringAfterLast('/')
        return if (SAFE_FILE_NAME.matches(name) && name != "." && name != "..") name else "download.zip"
    }
}
