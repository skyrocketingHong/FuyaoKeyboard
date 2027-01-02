// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.nativeime

import ing.fuyaoskyrocket.keyboard.KeyboardApplication
import ing.fuyaoskyrocket.keyboard.data.BackupTransfer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import java.io.File
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest

internal data class NativeWord(
    val text: String, val consumed: Int, val correction: Boolean = false, val reading: String = "",
    val fuzzy: Boolean = false,
    // A whole entry from an installed dictionary, as opposed to a synthesized path or a literal.
    val inDictionary: Boolean = false,
    // Start offsets of the typed syllables, not offsets into the normalized reading.
    val boundaries: List<Int> = emptyList()
)

internal object NativeLexicons {
    private val store by lazy { DictionaryStore(KeyboardApplication.getInstance().noBackupFilesDir) }

    fun available(method: String) = !KeyboardApplication.getInstance().isDirectBootMode && store.available(method)

    private val changes = MutableStateFlow(0L)
    val revision: StateFlow<Long> = changes.asStateFlow()

    suspend fun baseChecksum() = withContext(Dispatchers.IO) {
        if (KeyboardApplication.getInstance().isDirectBootMode) null else store.checksum()
    }

    fun install(input: InputStream): Set<String> {
        check(BackupTransfer.gate.tryLock())
        return try {
            store.install(input).also { changes.update { it + 1 } }
        } finally {
            BackupTransfer.gate.unlock()
        }
    }

    suspend fun browse(method: String, query: String): NativeWordList? = withContext(Dispatchers.Default) {
        if (KeyboardApplication.getInstance().isDirectBootMode) null else store.browse(method, query)
    }

    fun decode(method: String, raw: String, fuzzy: Set<String>, abbreviate: Boolean, correct: Boolean, limit: Int,
               context: String = "", mixed: Boolean = false, session: NativeDecoder.Session? = null) =
        store.current()?.decode(method, raw, fuzzy, abbreviate, correct, limit, context, mixed, session).orEmpty()
}

/** The IME keeps its old read-only mapping until a fully validated file has replaced it. */
internal class DictionaryStore(dir: File) {
    private val target = File(dir, "native-base.fydict")
    private val installLock = Any()
    private class Installed(val dictionary: Dictionary) {
        val decoder = NativeDecoder(dictionary)
    }

    @Volatile private var installed: Installed? = null
    @Volatile private var opened = false

    private fun snapshot(): Installed? {
        if (opened) return installed
        synchronized(this) {
            if (!opened) {
                if (target.isFile) installed = runCatching { Installed(Dictionary.open(target)) }.getOrNull()
                opened = true
            }
            return installed
        }
    }

    fun current(): NativeDecoder? = snapshot()?.decoder
    fun checksum() = snapshot()?.dictionary?.fileChecksum

    suspend fun browse(method: String, query: String): NativeWordList? {
        val root = METHODS[method] ?: return null
        return snapshot()?.dictionary?.let { NativeWordList.scan(it, root, method, query) }
    }

    fun available(method: String) = method in METHODS && current() != null

    fun install(input: InputStream): Set<String> = synchronized(installLock) {
        val staging = File.createTempFile("dictionary", ".tmp", target.parentFile)
        try {
            staging.outputStream().use { stream ->
                val bytes = ByteArray(65536)
                var total = 0
                while (true) {
                    val count = input.read(bytes)
                    if (count == -1) break
                    total += count
                    require(count > 0 && total <= MAX_BYTES)
                    stream.write(bytes, 0, count)
                }
                stream.fd.sync()
            }
            val next = Installed(Dictionary.open(staging, validate = true))
            synchronized(this) {
                Files.move(staging.toPath(), target.toPath(),
                    StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
                installed = next
                opened = true
            }
            METHODS.keys.toSet()
        } finally {
            staging.delete()
        }
    }
}

internal val METHODS = mapOf("pinyin" to 0, "flypy" to 0, "t9" to 0, "jyutping" to 1, "romaji" to 2, "english" to 3)
private const val MAX_BYTES = 96 * 1024 * 1024
private const val ROOTS = 4
private const val STRIDE = 16

/** The private index is a breadth-first trie of syllable IDs. Children are contiguous and sorted.
 * Each word stores its log frequency, UTF-8 byte length and surface form. */
internal class Dictionary private constructor(
    private val buffer: ByteBuffer,
    val units: List<String>,
    private val nodes: Int,
    private val count: Int,
    val entries: Int,
    private val pairs: Map<String, Int>
) {
    // Hash the complete installed file, including the trailing internal checksum.
    val fileChecksum by lazy {
        val hash = MessageDigest.getInstance("SHA-256")
        hash.update(buffer.duplicate().apply { rewind() })
        hash.digest().toHexString()
    }

    // Check adjacent word fragments without storing any text from the editing session.
    fun context(left: String, right: String): Int {
        if (pairs.isEmpty() || left.isEmpty() || right.isEmpty()) return 0
        var best = 0
        for (i in 1..minOf(2, left.length)) for (j in 1..minOf(2, right.length)) {
            val weight = pairs[left.takeLast(i) + right.take(j)] ?: continue
            best = maxOf(best, weight)
        }
        return best
    }

    private val records = nodes + STRIDE * count
    private fun u16(at: Int) = buffer.getShort(at).toInt() and 65535
    private fun address(index: Int) = nodes + STRIDE * index
    fun label(index: Int) = u16(address(index) + 12)
    fun best(index: Int) = u16(address(index) + 14)
    fun children(index: Int): IntRange {
        val pos = address(index)
        val first = buffer.getInt(pos)
        return first until first + u16(pos + 8)
    }

    fun child(index: Int, id: Int): Int {
        val range = children(index)
        var low = range.first
        var high = range.last
        while (low <= high) {
            val mid = (low + high) ushr 1
            val value = label(mid)
            if (value == id) return mid
            if (value < id) low = mid + 1 else high = mid - 1
        }
        return -1
    }

    fun wordOffset(index: Int) = records + buffer.getInt(address(index) + 4)
    fun wordCount(index: Int) = u16(address(index) + 10)
    fun nextOffset(offset: Int) = offset + 3 + buffer.get(offset + 2).toInt()
    fun weight(offset: Int) = u16(offset)
    fun text(offset: Int): String {
        val bytes = ByteArray(buffer.get(offset + 2).toInt())
        buffer.duplicate().apply { position(offset + 3) }.get(bytes)
        return bytes.decodeToString()
    }

    fun words(index: Int, limit: Int, receive: (String, Int) -> Unit) {
        var offset = wordOffset(index)
        repeat(minOf(limit, wordCount(index))) {
            receive(text(offset), weight(offset))
            offset = nextOffset(offset)
        }
    }

    /** The browser can compare UTF-8 substrings without allocating or decoding nonmatching words. */
    fun textMatch(offset: Int, needle: ByteArray): WordMatch {
        val end = nextOffset(offset) - needle.size
        for (start in offset + 3..end) {
            var i = 0
            while (i < needle.size) {
                val byte = buffer.get(start + i)
                val folded = if (byte.toInt() in 'A'.code..'Z'.code) (byte + 32).toByte() else byte
                if (folded != needle[i]) break
                i++
            }
            if (i == needle.size) return when {
                start != offset + 3 -> WordMatch.Substring
                start == end -> WordMatch.Exact
                else -> WordMatch.Prefix
            }
        }
        return WordMatch.None
    }

    // Both the first child and the first record are monotonic in breadth-first order.
    // The last node starting at or before the offset owns it, even with empty siblings.
    private inline fun owner(limit: Int, offset: Int, start: (Int) -> Int): Int {
        var low = 0
        var high = limit
        while (low < high) {
            val mid = (low + high) ushr 1
            if (start(mid) <= offset) low = mid + 1 else high = mid
        }
        return low - 1
    }

    fun reading(offset: Int, root: Int): String {
        var node = owner(count, offset, ::wordOffset)
        val parts = mutableListOf<String>()
        while (node >= ROOTS) {
            parts.add(units[label(node)])
            node = owner(node, node) { buffer.getInt(address(it)) }
        }
        check(node == root)
        return parts.asReversed().joinToString(if (root < 2) " " else "")
    }

    /** Validate the whole graph on import. All nodes and record bytes must be owned exactly once. */
    private fun validate(expected: Int) {
        val end = buffer.limit() - 32
        val digest = MessageDigest.getInstance("SHA-256")
        digest.update(buffer.duplicate().apply { limit(end) })
        val checksum = ByteArray(32)
        buffer.duplicate().apply { position(end) }.get(checksum)
        require(MessageDigest.isEqual(checksum, digest.digest()))
        var child = ROOTS
        var next = records
        var seen = 0
        val rootOf = ByteArray(count)
        for (index in 0 until count) {
            val pos = address(index)
            val size = u16(pos + 8)
            val words = u16(pos + 10)
            require(buffer.getInt(pos) == child && buffer.getInt(pos + 4) == next - records)
            require(child > index && size <= units.size && child + size <= count && words <= 4096 && (index < ROOTS || size + words > 0))
            if (index < ROOTS) {
                rootOf[index] = index.toByte()
                require(label(index) == 65535 && words == 0)
            }
            var previous = -1
            repeat(size) {
                val id = label(child)
                require(id > previous && id < units.size)
                require(allowed[rootOf[index].toInt()][id])
                rootOf[child++] = rootOf[index]
                previous = id
            }
            var score = best(index)
            repeat(words) {
                require(next + 3 <= end && u16(next) in 1..score)
                score = u16(next)
                val length = buffer.get(next + 2).toInt()
                require(length in 1..96 && next + 3 + length <= end)
                val bytes = ByteArray(length)
                buffer.duplicate().apply { position(next + 3) }.get(bytes)
                val text = bytes.decodeToString(throwOnInvalidSequence = true)
                require(text.codePoints().allMatch { cp ->
                    cp in 0x30..0x39 || cp == 0x3007 ||
                        cp == 35 || cp == 43 || cp == 45 || cp == 46 || cp == 95 || cp in 0x41..0x5a || cp in 0x61..0x7a || cp == 0x3005 ||
                        cp in 0x3041..0x30fc || cp in 0x3400..0x9fff || cp in 0x20000..0x3347f
                })
                seen++
                next += 3 + length
            }
        }
        require(child == count && next == end && seen == expected)
    }

    private val allowed by lazy {
        listOf("[a-z]{1,7}|[0-9.+#_-]", "[a-z]{1,7}[1-6]", "[ぁ-ゖー]", "[a-z]").map { pattern ->
            val rule = Regex(pattern)
            BooleanArray(units.size) { rule.matches(units[it]) }
        }
    }

    companion object {
        const val FORMAT = "FYINDEX2"

        fun open(file: File, validate: Boolean = false): Dictionary = file.inputStream().use { input ->
            val length = input.channel.size()
            require(length in 64L..MAX_BYTES.toLong())
            val data = input.channel.map(FileChannel.MapMode.READ_ONLY, 0L, length).order(ByteOrder.LITTLE_ENDIAN)
            val magic = ByteArray(8)
            data.get(magic)
            require(magic.decodeToString() == FORMAT)
            val n = data.int
            val nodes = data.int
            val words = data.int
            val notice = data.int
            require(n in 1..8192 && nodes in 5..4000000 && words in 1..3000000 && notice in 1..1048576)
            val header = ByteArray(notice)
            data.get(header)
            val pairs = mutableMapOf<String, Int>()
            if (notice > 1) {
                for (line in header.decodeToString(throwOnInvalidSequence = true).lineSequence()) {
                    if (line.isEmpty()) continue
                    val word = line.substringBefore('\t')
                    val score = line.substringAfter('\t').toInt()
                    require(word.length in 2..4 && score in 1..3500 && pairs.size < 8192)
                    pairs[word] = score
                }
            }
            val units = List(n) {
                val bytes = ByteArray(data.get().toInt().also { require(it in 1..12) })
                data.get(bytes)
                bytes.decodeToString(throwOnInvalidSequence = true)
            }
            val pos = data.position()
            require(units.distinct().size == n && pos + STRIDE * nodes + 4 * words + 32 <= length)
            data.rewind()
            Dictionary(data, units, pos, nodes, words, pairs).also { if (validate) it.validate(words) }
        }
    }
}
