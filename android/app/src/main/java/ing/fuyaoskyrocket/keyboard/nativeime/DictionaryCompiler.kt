// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.nativeime

import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.security.DigestOutputStream
import java.security.MessageDigest
import java.util.PriorityQueue
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** External merge sort bounds heap use for large encyclopedia dictionaries. Input stays in the
 * caller's staging directory. Only the final immutable index is ever exposed to the decoder. */
internal class DictionaryCompiler(private val work: File, method: String) {
    private val root = METHODS.getValue(method)
    private val labels = linkedMapOf<String, Char>()
    private val runs = mutableListOf<File>()
    private val pending = ArrayList<Row>()
    private val order = compareBy<Row> { it.code }.thenByDescending { it.score }.thenBy { it.text }
    private data class Row(val code: String, val text: String, val score: Int)
    private var rows = 0

    fun add(parts: List<String>, text: String, score: Int) {
        if (parts.size !in 1..32 || text.isEmpty() || text.encodeToByteArray().size > 96) return
        require(++rows <= 4_000_000 && score in 1..65535)
        val code = buildString {
            for (part in parts) append(labels.getOrPut(part) {
                require(labels.size < 8192 && part.encodeToByteArray().size in 1..12)
                labels.size.toChar()
            })
        }
        pending.add(Row(code, text, score))
        if (pending.size == 32768) flushRun()
    }

    private fun flushRun() {
        if (pending.isEmpty()) return
        pending.sortWith(order)
        val run = work.resolve("run-${runs.size}")
        DataOutputStream(run.outputStream().buffered()).use { output ->
            for (row in pending) {
                output.writeUTF(row.code)
                output.writeUTF(row.text)
                output.writeShort(row.score)
            }
        }
        runs.add(run)
        pending.clear()
    }

    private class Reader(file: File) {
        val input = DataInputStream(file.inputStream().buffered())
        lateinit var row: Row
        fun advance(): Boolean {
            if (input.available() == 0) return false
            row = Row(input.readUTF(), input.readUTF(), input.readUnsignedShort())
            return true
        }
    }

    private inner class Level(val depth: Int) {
        val nodes = work.resolve("nodes-$depth")
        val words = work.resolve("words-$depth")
        val index = DataOutputStream(nodes.outputStream().buffered())
        val data = DataOutputStream(words.outputStream().buffered())
        var id = 0
        var children = 0
        var count = 0
        var best = 0
        var size = 0
        fun finish() {
            index.writeShort(id)
            index.writeShort(children)
            index.writeShort(count)
            index.writeShort(best)
            index.writeInt(size)
            children = 0
            count = 0
            best = 0
            size = 0
        }
    }

    private val levels = mutableListOf<Level>()
    private val pairs = PriorityQueue<Row>(compareBy<Row> { it.score }.thenBy { it.text })
    private var prefix = ""
    private var entries = 0
    private var nodes = 4
    private var best = 0
    private var roots = 0
    private var bytes = 0
    private val seen = mutableSetOf<String>()

    private fun accept(row: Row) {
        val code = row.code
        if (prefix != code) {
            seen.clear()
            val common = prefix.commonPrefixWith(code).length
            for (i in prefix.lastIndex downTo common) levels[i].finish()
            for (i in common until code.length) {
                if (levels.size == i) levels.add(Level(i))
                levels[i].id = code[i].code
                if (i == 0) roots++ else levels[i - 1].children++
                require(++nodes <= 4_000_000)
            }
            prefix = code
        }
        val leaf = levels[code.lastIndex]
        if (leaf.count >= 4096 || !seen.add(row.text)) return
        val value = row.text.encodeToByteArray()
        leaf.data.writeShort(java.lang.Short.reverseBytes(row.score.toShort()).toInt())
        leaf.data.writeByte(value.size)
        leaf.data.write(value)
        leaf.size += value.size + 3
        leaf.count++
        bytes += value.size + 3
        require(++entries <= 3_000_000 && nodes * 16L + bytes <= (96L shl 20))
        best = maxOf(best, row.score)
        for (i in code.indices) levels[i].best = maxOf(levels[i].best, row.score)
        // High-frequency compounds provide a small local prior across adjacent word boundaries.
        if (root == 0 && row.text.length in 2..4 && row.score >= 5500 &&
            (pairs.size < 8192 || row.score > pairs.element().score)) {
            if (pairs.size == 8192) pairs.poll()
            pairs.add(row)
        }
    }

    suspend fun build(file: File) {
        flushRun()
        require(runs.isNotEmpty())
        val context = currentCoroutineContext()
        val readers = mutableListOf<Reader>()
        try {
            val queue = PriorityQueue<Reader> { a, b -> order.compare(a.row, b.row) }
            for (run in runs) {
                val reader = Reader(run)
                readers.add(reader)
                if (reader.advance()) queue.add(reader)
            }
            var processed = 0
            while (queue.isNotEmpty()) {
                if (++processed % 2048 == 0) context.ensureActive()
                val reader = queue.remove()
                accept(reader.row)
                if (reader.advance()) queue.add(reader)
            }
            for (i in prefix.indices) levels[i].finish()
        } finally {
            readers.forEach { it.input.close() }
            levels.forEach { it.index.close(); it.data.close() }
            runs.forEach { it.delete() }
        }
        writeIndex(file, context)
    }

    private fun writeIndex(file: File, context: CoroutineContext) {
        val digest = MessageDigest.getInstance("SHA-256")
        val header = buildString {
            for (row in pairs.sortedBy { it.text }) {
                append(row.text).append('\t').append(((row.score - 5000) / 2).coerceIn(1, 3500)).append('\n')
            }
            if (isEmpty()) append(' ')
        }.encodeToByteArray()
        file.outputStream().use { stream ->
            val output = DataOutputStream(DigestOutputStream(stream, digest).buffered(65536))
            fun int(n: Int) = output.writeInt(Integer.reverseBytes(n))
            fun short(n: Int) = output.writeShort(java.lang.Short.reverseBytes(n.toShort()).toInt())
            output.writeBytes(Dictionary.FORMAT)
            int(labels.size); int(nodes); int(entries); int(header.size)
            output.write(header)
            for (key in labels.keys) {
                val label = key.encodeToByteArray()
                output.writeByte(label.size)
                output.write(label)
            }
            var child = 4
            var offset = 0
            fun node(id: Int, children: Int, count: Int, score: Int, size: Int) {
                int(child); int(offset); short(children); short(count); short(id); short(score)
                child += children
                offset += size
            }
            repeat(4) { node(65535, if (it == root) roots else 0, 0, if (it == root) best else 0, 0) }
            for (level in levels) DataInputStream(level.nodes.inputStream().buffered()).use { input ->
                repeat((level.nodes.length() / 12).toInt()) {
                    if (it % 2048 == 0) context.ensureActive()
                    node(input.readUnsignedShort(), input.readUnsignedShort(), input.readUnsignedShort(),
                        input.readUnsignedShort(), input.readInt())
                }
            }
            check(child == nodes && bytes == offset)
            for (level in levels) {
                context.ensureActive()
                level.words.inputStream().use { it.copyTo(output, 65536) }
            }
            output.flush()
            stream.write(digest.digest())
            stream.fd.sync()
        }
    }
}
