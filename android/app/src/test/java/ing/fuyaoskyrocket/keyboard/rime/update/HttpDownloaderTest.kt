/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 FuyaoKeyboard Contributors
 */
package ing.fuyaoskyrocket.keyboard.rime.update

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

class HttpDownloaderTest {

    @get:Rule
    val temp = TemporaryFolder()

    private lateinit var server: TestServer

    /** Lets handlers that hold a response open finish, so the server can stop. */
    private lateinit var releaseHandlers: CountDownLatch

    @Before
    fun setUp() {
        server = TestServer()
        releaseHandlers = CountDownLatch(1)
        server.start()
    }

    @After
    fun tearDown() {
        releaseHandlers.countDown()
        server.close()
    }

    @Test
    fun sizeChecksNeverDownloadTheArchiveOrInventUnknownLengths(): Unit = runBlocking {
        server.handle("/model.zip") {
            it.responseHeaders.add("Content-Length", "12345")
            it.sendResponseHeaders(200, -1)
            it.close()
        }
        server.respond("/unsupported", 405)
        server.respond("/unsized", 200)
        assertEquals(12345L, HttpDownloader.contentLength("${server.base}/model.zip"))
        assertEquals(null, HttpDownloader.contentLength("${server.base}/unsupported"))
        assertEquals(null, HttpDownloader.contentLength("${server.base}/unsized"))
        assertEquals(listOf("HEAD /model.zip", "HEAD /unsupported", "HEAD /unsized"), server.requests)
    }

    @Test
    fun followsTheRedirectChainHopByHop(): Unit = runBlocking {
        server.redirect("/start", "/hop/1", 301)
        server.redirect("/hop/1", "${server.base}/final", 302)
        server.respond("/final", 200, "ok".toByteArray())
        val finalUrl = HttpDownloader.resolveRedirects("${server.base}/start")
        assertEquals("${server.base}/final", finalUrl)
        assertEquals(listOf("GET /start", "GET /hop/1", "GET /final"), server.requests)
    }

    @Test
    fun returnsAUrlThatAnswersWithoutRedirect(): Unit = runBlocking {
        server.respond("/page", 200)
        assertEquals("${server.base}/page", HttpDownloader.resolveRedirects("${server.base}/page"))
    }

    @Test
    fun allowsUpToTenRedirects(): Unit = runBlocking {
        repeat(10) { server.redirect("/c$it", "/c${it + 1}") }
        server.respond("/c10", 200)
        assertEquals("${server.base}/c10", HttpDownloader.resolveRedirects("${server.base}/c0"))
        assertEquals(11, server.requests.size)

        server.redirect("/c10", "/c11") // an eleventh redirect is one too many
        server.respond("/c11", 200)
        val error = runCatching { HttpDownloader.resolveRedirects("${server.base}/c0") }.exceptionOrNull()
        assertTrue("expected IOException, got $error", error is IOException && error !is HttpException)
    }

    @Test
    fun failsWhenTheChainNeverEnds(): Unit = runBlocking {
        server.redirect("/loop", "/loop")
        val error = runCatching { HttpDownloader.resolveRedirects("${server.base}/loop") }.exceptionOrNull()
        assertTrue("expected IOException, got $error", error is IOException && error !is HttpException)
        assertEquals(11, server.requests.size) // the first request and one per allowed hop
    }

    @Test
    fun errorStatusRaisesHttpExceptionWithTheCode(): Unit = runBlocking {
        server.respond("/missing.zip", 404)
        server.respond("/broken.zip", 503)
        val workDir = temp.newFolder()
        suspend fun download(name: String): HttpException = runCatching {
            HttpDownloader.download("${server.base}/$name", workDir, null)
        }.exceptionOrNull() as HttpException
        assertEquals(404, download("missing.zip").statusCode)
        assertEquals(503, download("broken.zip").statusCode)
        assertEquals("HTTP 404: ${server.base}/missing.zip", download("missing.zip").message)
        assertTrue("a failed download leaves nothing behind", workDir.list().isNullOrEmpty())
        // version discovery reports the same way
        val lookup = runCatching { HttpDownloader.resolveRedirects("${server.base}/missing.zip") }.exceptionOrNull()
        assertEquals(404, (lookup as HttpException).statusCode)
    }

    @Test
    fun conditionalDownloadUsesValidatorsAndLeavesNoFileForUnchangedOrRejectedResponses(): Unit = runBlocking {
        val directory = temp.newFolder()
        val validator = HttpDownloader.Validator()
        val payload = "test".toByteArray()
        server.handle("/dict.yaml") { exchange ->
            if (exchange.requestHeaders.getFirst("If-None-Match") == "v1") {
                exchange.sendResponseHeaders(304, -1)
                exchange.close()
            } else {
                exchange.responseHeaders.add("ETag", "v1")
                exchange.sendResponseHeaders(200, payload.size.toLong())
                exchange.responseBody.use { it.write(payload) }
            }
        }
        suspend fun fetch(path: String, limit: Long = 4) =
            HttpDownloader.download(server.base + path, directory, limit, null, validator)
        assertTrue(runCatching { fetch("/dict.yaml", 3) }.exceptionOrNull() is InvalidPackageException)
        validator.etag = null
        val file = checkNotNull(fetch("/dict.yaml"))
        assertArrayEquals(payload, file.readBytes())
        assertTrue(file.delete())
        assertEquals("v1", validator.etag)
        assertEquals(null, fetch("/dict.yaml"))
        server.redirect("/insecure", server.base + "/untrusted")
        assertTrue(runCatching { fetch("/insecure") }.exceptionOrNull() is IllegalArgumentException)
        assertEquals("GET /insecure", server.requests.last())
        assertTrue(directory.list().isNullOrEmpty())
    }

    @Test
    fun downloadStreamsToAFileAndReportsProgress(): Unit = runBlocking {
        val body = ByteArray(300_123) { (it % 251).toByte() }
        val path = "/releases/download/v20261210/fuyaorime-20261210.zip"
        val workDir = temp.newFolder()
        val agent = AtomicReference<String>()
        server.handle(path) { exchange ->
            agent.set(exchange.getRequestHeaders().getFirst("User-Agent"))
            exchange.sendResponseHeaders(200, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }
        val updates = ArrayList<Pair<Long, Long>>()
        val file = HttpDownloader.download(server.base + path, workDir, DownloadProgress { bytes, total ->
            updates += bytes to total
        })
        assertEquals("fuyaorime-20261210.zip", file.name)
        assertArrayEquals(body, file.readBytes())
        assertTrue("only the finished download is left", workDir.list()?.contentEquals(arrayOf(file.name)) == true)
        assertEquals(0L to body.size.toLong(), updates.first())
        assertEquals(body.size.toLong() to body.size.toLong(), updates.last())
        assertTrue("byte counts only grow", updates.zipWithNext().all { (before, after) -> before.first < after.first })
        assertEquals(HttpDownloader.USER_AGENT, agent.get())
    }

    @Test
    fun downloadFollowsRedirectsAndKeepsTheRequestedFileName(): Unit = runBlocking {
        server.redirect("/dl/fuyaorime-20261210.zip", "/real/asset.bin")
        server.respond("/real/asset.bin", 200, "zip".toByteArray())
        val file = HttpDownloader.download("${server.base}/dl/fuyaorime-20261210.zip", temp.newFolder(), null)
        assertEquals("fuyaorime-20261210.zip", file.name)
        assertEquals("zip", file.readText())
        assertEquals(listOf("GET /dl/fuyaorime-20261210.zip", "GET /real/asset.bin"), server.requests)
    }

    @Test
    fun unknownContentLengthIsReportedAsMinusOne(): Unit = runBlocking {
        server.handle("/chunked") { exchange ->
            exchange.sendResponseHeaders(200, 0) // chunked, so there is no content length
            exchange.responseBody.use { it.write("hello".toByteArray()) }
        }
        val updates = ArrayList<Pair<Long, Long>>()
        val progress = DownloadProgress { bytes, total -> updates += bytes to total }
        val file = HttpDownloader.download("${server.base}/chunked?x=1", temp.newFolder(), progress)
        assertEquals("chunked", file.name)
        assertEquals("hello", file.readText())
        assertTrue(updates.isNotEmpty())
        assertTrue(updates.all { it.second == -1L })
        assertEquals(5L to -1L, updates.last())
    }

    @Test
    fun incompleteBodyFailsAndLeavesNothingBehind(): Unit = runBlocking {
        server.handle("/short/fuyaorime-20261210.zip") { exchange ->
            exchange.sendResponseHeaders(200, 100)
            exchange.responseBody.use { it.write("only ten!!".toByteArray()) }
        }
        val workDir = temp.newFolder()
        val error = runCatching {
            HttpDownloader.download("${server.base}/short/fuyaorime-20261210.zip", workDir, null)
        }.exceptionOrNull()
        assertTrue("expected IOException, got $error", error is IOException && error !is HttpException)
        assertTrue(workDir.list().isNullOrEmpty())
    }

    @Test
    fun cancelStopsAStalledDownloadWithoutWaitingForTheServer(): Unit = runBlocking {
        val announced = 1_000_000
        val path = "/stall/fuyaorime-20261210.zip"
        server.handle(path) { exchange ->
            exchange.sendResponseHeaders(200, announced.toLong())
            exchange.responseBody.write(ByteArray(1000))
            exchange.responseBody.flush()
            releaseHandlers.await(30, TimeUnit.SECONDS) // the rest never comes
            exchange.close()
        }
        val workDir = temp.newFolder()
        val firstChunk = CompletableDeferred<Unit>()
        val job = launch(Dispatchers.IO) {
            HttpDownloader.download(server.base + path, workDir, DownloadProgress { bytes, _ ->
                if (bytes > 0) firstChunk.complete(Unit)
            })
        }
        firstChunk.await()
        val started = System.nanoTime()
        job.cancelAndJoin()
        val elapsedMillis = (System.nanoTime() - started) / 1_000_000
        assertTrue(
            "cancelling should stop the read within the poll interval, it took $elapsedMillis ms",
            elapsedMillis < 10_000
        )
        assertTrue(job.isCancelled)
        assertTrue("no partial download is left behind", workDir.list().isNullOrEmpty())
    }
}
