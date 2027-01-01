// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.lm

import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel
import java.nio.file.LinkOption
import java.nio.file.StandardOpenOption
import kotlin.math.pow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/** A validated, read-only FYKNOW02 map. Trie leaves retain offsets, not a second copy of every string. */
internal class KnowledgeLexicon private constructor(private val data: ByteBuffer) {
    private fun u16(at: Int) = data.getShort(at).toInt() and 65535
    private fun u8(at: Int) = data.get(at).toInt() and 255
    private fun string(start: Int, size: Int): String {
        val bytes = ByteArray(size)
        data.get(start, bytes)
        return bytes.decodeToString(throwOnInvalidSequence = true)
    }

    val version = data.getInt(8)
    val count = data.getInt(12)

    init {
        require(string(0, 8) == "FYKNOW02" && version > 0 && count in 1..20_000)
        val header = 16 + (count + 1) * 4
        require(data.limit() >= header && data.getInt(16) == header && data.getInt(header - 4) == data.limit())
        var previous = ""
        for (index in 0 until count) {
            val start = offset(index)
            val end = offset(index + 1)
            require(start in header..data.limit() - RECORD && end in start + RECORD..data.limit())
            val textSize = u16(start)
            val soundsSize = u16(start + 2)
            require(textSize in 1..96 && soundsSize in 1..223 && end - start == RECORD + textSize + soundsSize)
            require(data.getInt(start + 4) in 1..1_000_000 && u8(start + 8) in 1..5 &&
                u8(start + 9) in setOf(1, 3) && u16(start + 10) <= 1000 &&
                data.getInt(start + 12) in 0..data.getInt(start + 16) && data.getInt(start + 20) != 0)
            val word = word(start)
            val reading = reading(start)
            val parts = reading.split(' ')
            require(word.length in 1..32 && parts.size == word.length)
            word.forEachIndexed { i, letter ->
                val sound = parts[i]
                if (letter in '㐀'..'鿿') require(sound.length in 1..6 && sound.all { it in 'a'..'z' })
                else require(literal(letter) && sound == letter.lowercaseChar().toString())
            }
            val order = reading.replace(" ", "") + '\u0000' + word + '\u0000' + reading
            require(order > previous)
            previous = order
        }
    }

    private fun offset(index: Int) = data.getInt(16 + index * 4)
    private fun reading(at: Int) = string(at + RECORD + u16(at), u16(at + 2))
    fun word(at: Int) = string(at + RECORD, u16(at))

    /** Entries are validated in spelling order. Do not allocate a second copy of the dictionary. */
    fun exact(raw: String): List<String> {
        val key = raw.lowercase()
        if (key.length !in 2..128 || !key.all(::literal)) return emptyList()
        fun code(i: Int) = reading(offset(i)).replace(" ", "")
        var left = 0
        var right = count
        while (left < right) {
            val mid = (left + right) ushr 1
            if (code(mid) < key) left = mid + 1 else right = mid
        }
        val words = mutableListOf<Pair<String, Int>>()
        while (left < count && words.size < 64 && code(left) == key) {
            val at = offset(left++)
            words += word(at) to data.getInt(at + 4)
        }
        return words.sortedByDescending { it.second }.map { it.first }.distinct().take(8)
    }

    private fun weight(at: Int, today: Long): Int {
        val base = data.getInt(at + 4)
        val age = (today - data.getInt(at + 16)).coerceAtLeast(0L)
        val boost = if (u8(at + 8) == 2)
            (base * 0.25 * u16(at + 10) / 1000.0 * 0.5.pow(age / 14.0)).toInt() else 0
        return (base + boost).coerceAtMost(1_000_000)
    }

    fun visit(add: (List<String>, Int, Int) -> Unit) {
        val today = System.currentTimeMillis() / 86_400_000L
        for (i in 0 until count) {
            val at = offset(i)
            add(reading(at).split(' '), weight(at, today), at)
        }
    }

    data class Entry(val text: String, val reading: String, val weight: Int)

    /** Scan this immutable snapshot off the IME thread. No browsing state is retained by the map. */
    suspend fun browse(query: String): List<Entry> = withContext(Dispatchers.Default) {
        val text = query.trim()
        val code = text.filterNot { it.isWhitespace() || it == '\'' || it == '’' }.lowercase()
        val today = System.currentTimeMillis() / 86_400_000L
        val result = ArrayList<Entry>()
        for (i in 0 until count) {
            if (i % 64 == 0) ensureActive()
            val at = offset(i)
            val word = word(at)
            val reading = reading(at)
            if (text.isEmpty() || word.contains(text, ignoreCase = true) ||
                code.isNotEmpty() && reading.replace(" ", "").contains(code)) {
                result.add(Entry(word, reading, weight(at, today)))
            }
        }
        ensureActive()
        result.sortWith(compareByDescending<Entry> { it.weight }.thenBy { it.text }.thenBy { it.reading })
        result
    }

    companion object {
        const val LIMIT = 4 * 1024 * 1024
        private const val RECORD = 24
        fun literal(c: Char) = c in 'a'..'z' || c in 'A'..'Z' || c in '0'..'9' || c in ".+-#_"
        fun mixed(raw: String) = raw.length in 2..128 && raw.all(::literal) &&
            raw.any { it in 'a'..'z' || it in 'A'..'Z' } && raw.any { it !in 'a'..'z' }

        fun open(file: File): KnowledgeLexicon {
            FileChannel.open(file.toPath(), StandardOpenOption.READ, LinkOption.NOFOLLOW_LINKS).use { channel ->
                val size = channel.size()
                require(size in 16L..LIMIT.toLong())
                return KnowledgeLexicon(channel.map(FileChannel.MapMode.READ_ONLY, 0, size).order(ByteOrder.LITTLE_ENDIAN))
            }
        }
    }
}
