/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 FuyaoKeyboard Contributors
 */
package ing.fuyaoskyrocket.keyboard.rime.update

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.File
import java.net.InetAddress
import java.net.InetSocketAddress
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.StandardCharsets
import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.attribute.BasicFileAttributes
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

internal val V1 = RimeReleaseVersion(20261201)
internal val V2 = RimeReleaseVersion(20261210)
internal val V3 = RimeReleaseVersion(20261211)
internal val V2_REVISED = RimeReleaseVersion(20261210, 2)

/** Creates the file [relative] below this directory with [content]. */
internal fun File.write(relative: String, content: String): File =
    resolve(relative).also {
        it.parentFile?.mkdirs()
        it.writeText(content)
    }

/** A zip of text entries, deflate-compressed like a zip tool would write it. A null content makes a directory entry. */
internal fun zipOfText(target: File, vararg entries: Pair<String, String?>): File =
    zipOf(target, *entries.map { it.first to it.second?.toByteArray() }.toTypedArray())

internal fun zipOf(target: File, vararg entries: Pair<String, ByteArray?>): File {
    target.parentFile?.mkdirs()
    ZipOutputStream(target.outputStream().buffered()).use { zip ->
        for ((name, content) in entries) {
            zip.putNextEntry(ZipEntry(name))
            if (content != null) zip.write(content)
            zip.closeEntry()
        }
    }
    return target
}

/** Relative path to content for everything below [dir]: directories as `<dir>`, symlinks as `link -> target`. */
internal fun treeOf(dir: File): Map<String, String> {
    val result = sortedMapOf<String, String>()
    if (!dir.isDirectory) return result
    val root = dir.toPath()
    Files.walkFileTree(root, object : SimpleFileVisitor<Path>() {
        override fun preVisitDirectory(directory: Path, attrs: BasicFileAttributes): FileVisitResult {
            if (directory != root) result[root.relativize(directory).joinToString("/")] = "<dir>"
            return FileVisitResult.CONTINUE
        }

        override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult {
            result[root.relativize(file).joinToString("/")] = if (attrs.isSymbolicLink) {
                "link -> ${Files.readSymbolicLink(file)}"
            } else {
                String(Files.readAllBytes(file), StandardCharsets.UTF_8)
            }
            return FileVisitResult.CONTINUE
        }
    })
    return result
}

/** Zip writer that exposes what ZipOutputStream hides: host system, external attributes, CRC and size fields. */
internal object RawZip {
    const val HOST_UNIX = 3
    private const val UTF8_FLAG = 0x800

    class Entry(
        val name: String,
        val data: ByteArray = ByteArray(0),
        val hostSystem: Int = 0,
        val externalAttributes: Long = 0,
        val flags: Int = UTF8_FLAG,
        val crc: Long = crc32(data),
        val declaredSize: Long = data.size.toLong()
    )

    fun symlink(name: String, target: String) =
        Entry(name, target.toByteArray(StandardCharsets.UTF_8), HOST_UNIX, 0xA1FFL shl 16)

    fun unixFile(name: String, content: String, mode: Int = 0x81A4) =
        Entry(name, content.toByteArray(StandardCharsets.UTF_8), HOST_UNIX, mode.toLong() shl 16)

    fun write(target: File, entries: List<Entry>) {
        val file = ByteArrayOutputStream()
        val central = ByteArrayOutputStream()
        for (entry in entries) {
            val name = entry.name.toByteArray(StandardCharsets.UTF_8)
            val localOffset = file.size()
            file.write(header(30 + name.size) {
                int(0x04034b50L) // local file header signature
                short(20) // version needed
                short(entry.flags)
                short(0) // stored
                short(0) // time
                short(0) // date
                int(entry.crc)
                int(entry.data.size.toLong())
                int(entry.declaredSize)
                short(name.size)
                short(0) // extra length
                put(name)
            })
            file.write(entry.data)
            central.write(header(46 + name.size) {
                int(0x02014b50L) // central directory header signature
                short(entry.hostSystem shl 8 or 20) // version made by
                short(20) // version needed
                short(entry.flags)
                short(0) // stored
                short(0) // time
                short(0) // date
                int(entry.crc)
                int(entry.data.size.toLong())
                int(entry.declaredSize)
                short(name.size)
                short(0) // extra length
                short(0) // comment length
                short(0) // disk number
                short(0) // internal attributes
                int(entry.externalAttributes)
                int(localOffset.toLong())
                put(name)
            })
        }
        val end = header(22) {
            int(0x06054b50L) // end of central directory signature
            short(0) // disk number
            short(0) // disk with the central directory
            short(entries.size)
            short(entries.size)
            int(central.size().toLong())
            int(file.size().toLong())
            short(0) // comment length
        }
        target.parentFile?.mkdirs()
        DataOutputStream(BufferedOutputStream(target.outputStream())).use { out ->
            out.write(file.toByteArray())
            out.write(central.toByteArray())
            out.write(end)
        }
    }

    private fun header(size: Int, fill: ByteBuffer.() -> Unit): ByteArray =
        ByteBuffer.allocate(size).order(ByteOrder.LITTLE_ENDIAN).apply(fill).array()

    private fun ByteBuffer.short(value: Int): ByteBuffer = putShort(value.toShort())

    private fun ByteBuffer.int(value: Long): ByteBuffer = putInt(value.toInt())

    private fun crc32(data: ByteArray): Long {
        val crc = CRC32()
        crc.update(data)
        return crc.value
    }
}

/** HTTP server on the loopback interface that answers fixed routes and records `METHOD path` of every request. */
internal class TestServer : AutoCloseable {
    private val server = HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0)
    private val routes = HashMap<String, (HttpExchange) -> Unit>()
    private val recorded = ConcurrentLinkedQueue<String>()

    val base: String get() = "http://${server.address.hostString}:${server.address.port}"
    val requests: List<String> get() = recorded.toList()

    init {
        server.createContext("/") { exchange ->
            recorded += "${exchange.requestMethod} ${exchange.requestURI.path}"
            val handler = routes[exchange.requestURI.path]
            if (handler == null) respond(exchange, 404) else handler(exchange)
        }
    }

    fun start() = server.start()

    /** Answers [path] with [status] and [body]; an empty body is sent without content. */
    fun respond(path: String, status: Int, body: ByteArray = ByteArray(0)) {
        routes[path] = { respond(it, status, body) }
    }

    fun redirect(path: String, location: String, status: Int = 302) {
        routes[path] = { exchange ->
            exchange.responseHeaders.add("Location", location)
            exchange.sendResponseHeaders(status, -1)
            exchange.close()
        }
    }

    fun handle(path: String, handler: (HttpExchange) -> Unit) {
        routes[path] = handler
    }

    private fun respond(exchange: HttpExchange, status: Int, body: ByteArray = ByteArray(0)) {
        exchange.sendResponseHeaders(status, if (body.isEmpty()) -1 else body.size.toLong())
        if (body.isEmpty()) exchange.close() else exchange.responseBody.use { it.write(body) }
    }

    override fun close() = server.stop(0)
}
