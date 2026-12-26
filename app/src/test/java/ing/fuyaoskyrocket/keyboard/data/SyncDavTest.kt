// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.data

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.URL
import java.security.cert.Certificate
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import javax.net.ssl.HttpsURLConnection
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SyncDavTest {
    @get:Rule val temp = TemporaryFolder()
    private val root = "https://example.invalid/dav/键盘"
    private val index = "fuyao-v1.index"
    private val blob = "fuyao-${"a".repeat(64)}.bin"

    private class Stub(
        url: URL, val status: Int, val input: InputStream = "data".byteInputStream(),
        val length: Long = -1, val tags: List<String> = emptyList()
    ) : HttpsURLConnection(url) {
        var closed = false
        val uploaded = ByteArrayOutputStream()
        override fun getCipherSuite() = ""
        override fun getLocalCertificates(): Array<Certificate>? = null
        override fun getServerCertificates(): Array<Certificate> = emptyArray()
        override fun getResponseCode() = status
        override fun getInputStream() = input
        override fun getOutputStream() = uploaded
        override fun getContentLengthLong() = length
        override fun getHeaderFields() = mapOf("etag" to tags)
        override fun usingProxy() = false
        override fun connect() = Unit
        override fun disconnect() {
            closed = true
            input.close()
        }
    }

    private fun client(open: (URL) -> Stub) = SyncDav(root, "test", "fixture", open)

    @Test fun validatesPrivateCollectionAndCredentials() {
        SyncDav.validate(root, "test")
        SyncDav.validate("https://example.invalid:8443/dav/space%20here/", "test")
        for (url in listOf("http://example.invalid/", "https://x:y@example.invalid/",
                "https://example.invalid:0/", "https://example.invalid:65536/", "https:///bad",
                "$root?a=b", "$root#fragment", "$root/../path", "$root/%2e%2e/path",
                "$root/%2foutside", "$root/%5coutside", "$root/%0a", "$root/%252e")) {
            assertThrows(IllegalArgumentException::class.java) { SyncDav.validate(url, "test") }
        }
        for (username in listOf("", " ", "a:b", "a\nb")) {
            assertThrows(IllegalArgumentException::class.java) { SyncDav.validate(root, username) }
        }
        assertThrows(IllegalArgumentException::class.java) { SyncDav(root, "test", "") }
        val invalid = assertThrows(IllegalArgumentException::class.java) {
            SyncDav.validate("https://test:hidden@example.invalid/bad path", "test")
        }
        assertFalse(invalid.message.orEmpty().contains("hidden"))
    }

    @Test fun acceptsOnlyNamedArtifactsAndStrongSingleEtags() = runBlocking {
        val file = temp.newFile()
        val dav = client { error("Unexpected request") }
        for (name in listOf("../$index", "https://example.invalid/$index", "fuyao-v1.index?pass",
                "fuyao-v2.index", "fuyao-bad.bin", "fuyao-${"a".repeat(65)}.bin")) {
            assertTrue(runCatching { dav.exists(name) }.exceptionOrNull() is IllegalArgumentException)
            assertTrue(runCatching { dav.read(name, file, 12) }.exceptionOrNull() is IllegalArgumentException)
            assertTrue(runCatching { dav.write(name, file) }.exceptionOrNull() is IllegalArgumentException)
        }
        for (tag in listOf("W/\"weak\"", "\"one\",\"two\"", "*", "", "\"bad\nheader\"")) {
            val write = client { Stub(it, 204) }
            assertTrue(runCatching { write.write(index, file, tag) }.exceptionOrNull() is IllegalArgumentException)
        }
    }

    @Test fun probeUsesHeadAndDoesNotTreatAuthOrNetworkErrorsAsMissing() = runBlocking {
        val body = object : InputStream() {
            override fun read(): Int = error("HEAD must not read the body")
        }
        lateinit var http: Stub
        val dav = client { Stub(it, 200, body, 128).also { connection -> http = connection } }
        assertTrue(dav.exists(blob))
        assertEquals("HEAD", http.requestMethod)
        assertEquals("example.invalid", http.url.host)
        assertTrue(http.url.path.endsWith("/$blob"))
        assertFalse(http.instanceFollowRedirects)
        assertFalse(http.useCaches)
        assertTrue(http.closed)
        assertTrue(client { Stub(it, 200, body) }.exists(blob))
        assertFalse(client { Stub(it, 200, body, 0) }.exists(blob))
        assertFalse(client { Stub(it, 404, body) }.exists(blob))
        for (status in listOf(302, 401, 403, 405, 500)) {
            assertTrue(runCatching { client { Stub(it, status, body) }.exists(blob) }.exceptionOrNull() is IOException)
        }
    }

    @Test fun readUsesExactPathAndNoRedirectsOrCache() = runBlocking {
        val destination = temp.newFile()
        lateinit var http: Stub
        val dav = client { Stub(it, 200, tags = listOf("\"abc\"")).also { c -> http = c } }
        assertEquals("\"abc\"", dav.read(index, destination, 4))
        assertEquals("/dav/%E9%94%AE%E7%9B%98/$index", http.url.path)
        assertEquals("data", destination.readText())
        assertEquals("GET", http.requestMethod)
        assertTrue(http.closed)
        assertFalse(http.instanceFollowRedirects)
        assertFalse(http.useCaches)
        assertTrue(http.connectTimeout > 0 && http.readTimeout > 0)
        assertTrue(http.getRequestProperty("Authorization").startsWith("Basic "))
        for (tags in listOf(emptyList(), listOf("W/\"abc\""), listOf("\"a\"", "\"b\""))) {
            assertEquals("", client { Stub(it, 200, tags = tags) }.read(blob, destination, 4))
        }
    }

    @Test fun missingResponseAndBadTransfersLeaveNoPartialFiles() = runBlocking {
        val destination = temp.newFile()
        assertNull(client { Stub(it, 404) }.read(blob, destination, 3))
        assertFalse(destination.exists())
        val responses = listOf<(URL) -> Stub>(
            { Stub(it, 200, length = 20) }, { Stub(it, 200, length = -1) },
            { Stub(it, 200, input = "x".byteInputStream(), length = 3) },
            { Stub(it, 302) }, { Stub(it, 401) }, { Stub(it, 500) }
        )
        for (open in responses) {
            assertTrue(runCatching { client(open).read(index, destination, 3) }.exceptionOrNull() is IOException)
            assertTrue(temp.root.listFiles()!!.isEmpty())
        }
    }

    @Test fun writesAlwaysUseAConditionalPutAndSurfaceConflicts() = runBlocking {
        val source = temp.newFile().apply { writeText("test data") }
        lateinit var http: Stub
        val dav = client { Stub(it, 201).also { c -> http = c } }
        dav.write(blob, source)
        assertEquals("PUT", http.requestMethod)
        assertTrue(http.closed)
        assertEquals("*", http.getRequestProperty("If-None-Match"))
        assertNull(http.getRequestProperty("If-Match"))
        assertArrayEquals(source.readBytes(), http.uploaded.toByteArray())
        dav.write(index, source, "\"tag\"")
        assertEquals("\"tag\"", http.getRequestProperty("If-Match"))
        assertNull(http.getRequestProperty("If-None-Match"))
        for (status in listOf(409, 412, 428)) {
            val error = runCatching { client { Stub(it, status) }.write(index, source) }.exceptionOrNull()
            assertTrue(error is SyncConflict)
        }
        for (status in listOf(302, 401, 403, 404, 500)) {
            val error = runCatching { client { Stub(it, status) }.write(blob, source) }.exceptionOrNull()
            assertTrue(error is IOException && error !is SyncConflict)
        }
    }

    @Test fun cancellationDisconnectsAndRemovesTemporaryBytes() = runBlocking {
        val reading = CountDownLatch(1)
        val disconnected = CountDownLatch(1)
        val body = object : InputStream() {
            override fun read(): Int {
                reading.countDown()
                check(disconnected.await(5, TimeUnit.SECONDS))
                return -1
            }
            override fun close() = disconnected.countDown()
        }
        val file = temp.root.resolve("target")
        val task = launch(Dispatchers.IO) { client { Stub(it, 200, body) }.read(index, file, 32) }
        assertTrue(reading.await(2500, TimeUnit.MILLISECONDS))
        task.cancelAndJoin()
        assertEquals(0L, disconnected.count)
        assertTrue(temp.root.listFiles()!!.isEmpty())
    }
}
