// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.nativeime

import ing.fuyaoskyrocket.keyboard.rime.update.ZipCentralDirectory
import ing.fuyaoskyrocket.keyboard.rime.update.canonicalRelativePath
import ing.fuyaoskyrocket.keyboard.rime.update.copyEntry
import ing.fuyaoskyrocket.keyboard.rime.update.inspectPackage
import java.io.File
import java.io.OutputStream
import java.text.Normalizer
import java.util.concurrent.CancellationException
import java.util.zip.ZipFile
import kotlin.math.ln1p
import kotlin.math.roundToInt

/** Import only dictionary data. No Rime deployment, YAML object construction or script execution.
 * A ZIP entry's final integrity check can fail after rows were emitted. Commit only on success. */
internal object RimeDictionaryReader {
    private const val SUFFIX = ".dict.yaml"
    private const val MAX_TABLE_BYTES = 256L shl 20
    private const val MAX_HEADER_BYTES = 256 shl 10
    private const val MAX_LINE_BYTES = 16 shl 10
    private val roots = mapOf(
        "pinyin" to listOf("fuyao_rime", "fuyao_rime.custom", "rime_ice", "luna_pinyin", "pinyin"),
        "jyutping" to listOf("fuyao_jyutping", "jyut6ping3", "jyutping"),
        "english" to listOf("melt_eng", "english", "en"),
        "romaji" to listOf("japanese", "romaji", "nihongo")
    )

    fun read(
        file: File, method: String, fallback: (String) -> String?, selectedTable: String? = null,
        emit: (List<String>, String, Int) -> Unit
    ): String {
        require(file.length() in 1..(512L shl 20) && method in roots)
        val reader = Rows(method, fallback, emit)
        val zip = file.inputStream().use { it.read() == 'P'.code && it.read() == 'K'.code }
        val name = if (zip) {
            val inspection = inspectPackage(file)
            require(!inspection.isDiff)
            val tables = inspection.files.filterKeys { it.endsWith(SUFFIX) && !it.startsWith("__MACOSX/") }
                .mapKeys { it.key.removeSuffix(SUFFIX) }
            require(tables.size in 1..512)
            ZipFile(file).use { Archive(it, tables, reader).read(method, selectedTable?.trim().orEmpty()) }
        } else {
            require(file.length() <= MAX_TABLE_BYTES && selectedTable.isNullOrBlank())
            val table = Table(reader) { require(it.isEmpty()) { "Referenced tables require a ZIP" } }
            file.inputStream().use { it.copyTo(table, 65536) }
            table.finish()
        }
        require(reader.count > 0) { "No usable dictionary entries" }
        return name
    }

    private class Archive(
        val zip: ZipFile, val tables: Map<String, ZipCentralDirectory.Entry>, val rows: Rows
    ) {
        private val visited = mutableMapOf<String, String>()
        private val visiting = mutableSetOf<String>()
        private var bytes = 0L
        private var fuyaoBase = false

        fun read(method: String, selection: String): String {
            val defaultPinyin = method == "pinyin" && selection.isEmpty()
            val path = if (selection.isNotEmpty()) {
                requireNotNull(resolve(selection)) { "Dictionary selection missing or ambiguous" }
            } else {
                val root = roots.getValue(method).firstNotNullOfOrNull { resolve(it) }
                val depth = tables.keys.minOf { key -> key.count { it == '/' } }
                val main = tables.keys.singleOrNull { key -> key.count { it == '/' } == depth }
                if (root == null && main == null && defaultPinyin && resolve("cn_dicts/base") != null) {
                    // A ZIP can contain just the cn_dicts directory, without a top-level dictionary.
                    for (id in listOf("8105", "41448", "base", "ext", "tencent", "others")) {
                        resolve("cn_dicts/$id")?.let { visit(it) }
                    }
                    return "cn_dicts"
                }
                root ?: main ?: throw IllegalArgumentException("Select a dictionary table in the ZIP")
            }
            // Only the FuyaoRime base bundle treats custom_dicts as separately installed extras.
            // Third-party main tables may depend on these paths for their entire vocabulary.
            fuyaoBase = defaultPinyin && path.substringAfterLast('/') == "fuyao_rime"
            // Compacted FuyaoRime tables may omit predictable readings. Use the original
            // character tables for inference without installing them as part of an add-on.
            if (method == "pinyin") {
                for (id in listOf("cn_dicts/8105", "cn_dicts/41448")) {
                    val chars = resolve(id) ?: continue
                    if (chars != path) visit(chars, referencesOnly = !fuyaoBase)
                }
            }
            return visit(path)
        }

        private fun resolve(name: String, relativeTo: String = ""): String? {
            val key = name.removeSuffix(SUFFIX)
            require(key.isNotEmpty() && canonicalRelativePath(key) == key)
            if (relativeTo + key in tables) return relativeTo + key
            if (key in tables) return key
            return tables.keys.singleOrNull { it.endsWith("/$key") }
        }

        private fun visit(path: String, referencesOnly: Boolean = false): String {
            visited[path]?.let { return it }
            require(visiting.size < 32 && visiting.add(path)) { "Cyclic or excessively nested import_tables" }
            val entry = tables.getValue(path)
            bytes += entry.size
            require(bytes <= MAX_TABLE_BYTES)
            val table = Table(rows, referencesOnly) { imports ->
                if (!referencesOnly) for (name in imports) {
                    if (fuyaoBase && name.startsWith("custom_dicts/")) continue
                    val relative = path.substringBeforeLast('/', "").let { if (it.isEmpty()) "" else "$it/" }
                    val child = requireNotNull(resolve(name, relative)) { "Missing imported dictionary" }
                    visit(child)
                }
            }
            zip.copyEntry(entry, table)
            val name = table.finish()
            visiting.remove(path)
            if (!referencesOnly) visited[path] = name
            return name
        }
    }

    /** Support the scalar and string-list fields used by Rime. Ignore unrelated schema settings. */
    private class Header {
        var name = ""
        private val imports = mutableListOf<String>()
        private val columns = mutableListOf<String>()
        private var list: MutableList<String>? = null
        private var size = 0
        var text = 0
        var code = 1
        var weight = 2

        fun accept(line: String): List<String>? {
            size += line.length + 1
            require(size <= MAX_HEADER_BYTES)
            val value = line.substringBefore('#').trim()
            if (value == "...") {
                require(name.isNotEmpty())
                if (columns.isNotEmpty()) {
                    require(columns.size <= 8 && columns.distinct().size == columns.size)
                    text = columns.indexOf("text")
                    code = columns.indexOf("code")
                    weight = columns.indexOf("weight")
                    require(text >= 0)
                }
                return imports
            }
            if (value.isEmpty() || value == "---") return null
            if (value.startsWith("- ")) {
                list?.add(scalar(value.drop(2)))
            } else if (!line.first().isWhitespace()) {
                val key = value.substringBefore(':').trim()
                val body = value.substringAfter(':', "").trim()
                list = when (key) {
                    "name" -> {
                        require(name.isEmpty())
                        name = scalar(body)
                        null
                    }
                    "import_tables" -> imports
                    "columns" -> columns
                    else -> null
                }
                if (list != null && body.isNotEmpty()) {
                    require(body.startsWith('[') && body.endsWith(']'))
                    val items = body.substring(1, body.lastIndex)
                    if (items.isNotBlank()) items.split(',').mapTo(checkNotNull(list), ::scalar)
                }
            }
            require(imports.size <= 512 && columns.size <= 8)
            return null
        }

        private fun scalar(raw: String): String {
            val value = raw.trim().removeSurrounding("\"").removeSurrounding("'")
            require(value.isNotBlank() && value.length <= 128 && value.none { it.isISOControl() })
            return value
        }
    }

    /** Split before decoding so one malformed line cannot allocate the size of a dictionary. */
    private class Table(
        val rows: Rows, val referencesOnly: Boolean = false, val onImports: (List<String>) -> Unit
    ) : OutputStream() {
        private val header = Header()
        private var body = false
        private val buffer = ByteArray(MAX_LINE_BYTES)
        private var length = 0

        override fun write(b: Int) {
            if (b == 10) line() else {
                require(length < buffer.size)
                buffer[length++] = b.toByte()
            }
        }

        override fun write(bytes: ByteArray, off: Int, len: Int) {
            if (Thread.currentThread().isInterrupted) throw CancellationException()
            var start = off
            val end = off + len
            while (start < end) {
                var stop = start
                while (stop < end && bytes[stop] != 10.toByte()) stop++
                require(length + stop - start <= buffer.size)
                bytes.copyInto(buffer, length, start, stop)
                length += stop - start
                if (stop < end) line()
                start = stop + 1
            }
        }

        private fun line() {
            val line = buffer.decodeToString(0, length, throwOnInvalidSequence = true).trimEnd('\r')
            length = 0
            if (!body) {
                val imports = header.accept(line.removePrefix("\uFEFF")) ?: return
                body = true
                onImports(imports)
            } else if (line.isNotEmpty() && !line.startsWith('#')) {
                rows.accept(header, line, referencesOnly)
            }
        }

        fun finish(): String {
            if (length != 0) line()
            require(body) { "Incomplete dictionary header" }
            return header.name
        }
    }

    private class Rows(
        val method: String, val fallback: (String) -> String?, val emit: (List<String>, String, Int) -> Unit
    ) {
        private class Reading(val unit: String, val weight: Double)
        private val characters = HashMap<Int, Reading>()
        var count = 0

        fun accept(header: Header, line: String, referencesOnly: Boolean) {
            val fields = line.split('\t', limit = 9)
            val word = fields.getOrNull(header.text)?.trim() ?: return
            if (word.length !in 1..64 || word.codePointCount(0, word.length) > 32) return
            val code = fields.getOrNull(header.code)?.trim().orEmpty()
            val weight = fields.getOrNull(header.weight)?.trim().orEmpty()
            val frequency = frequency(weight, header.name) ?: return
            val parts = when (method) {
                "pinyin" -> mandarin(word, code, frequency)
                "jyutping" -> {
                    if (!word.codePoints().allMatch(::han)) return
                    code.lowercase().split(' ').filter { it.isNotEmpty() }.takeIf { it.all(jyutping::matches) }
                }
                "english" -> {
                    if (word.any { !ascii(it) }) return
                    val letters = code.ifEmpty { word }.lowercase().replace(" ", "")
                    if (letters.any { it !in 'a'..'z' }) return
                    letters.map { it.toString() }
                }
                else -> japanese(word, code)
            } ?: return
            if (referencesOnly || parts.size !in 1..32 || word.encodeToByteArray().size > 96) return
            count++
            emit(parts, word, (ln1p(frequency) * 1000).roundToInt().coerceIn(1, 65535))
        }

        private fun mandarin(word: String, code: String, weight: Double): List<String>? {
            val units = ArrayList<String>(word.length)
            var pos = 0
            var index = 0
            var hasHan = false
            while (index < word.length) {
                val cp = word.codePointAt(index)
                index += Character.charCount(cp)
                while (pos < code.length && code[pos] == ' ') pos++
                if (cp < 128 && ascii(cp.toChar())) {
                    val letter = cp.toChar().lowercaseChar()
                    if (code.isNotEmpty() && code.getOrNull(pos++)?.lowercaseChar() != letter) return null
                    units.add(letter.toString())
                    continue
                }
                if (!han(cp)) return null
                hasHan = true
                val unit = if (code.isEmpty()) {
                    characters[cp]?.unit ?: run {
                        val raw = fallback(String(Character.toChars(cp))) ?: return null
                        val part = syllable(raw) ?: return null
                        characters[cp] = Reading(part, -1.0)
                        part
                    }
                } else {
                    val end = code.indexOf(' ', pos).let { if (it == -1) code.length else it }
                    val part = syllable(code.substring(pos, end)) ?: return null
                    pos = end
                    if (index == word.length && units.isEmpty() && weight > (characters[cp]?.weight ?: -1.0)) {
                        characters[cp] = Reading(part, weight)
                    }
                    part
                }
                units.add(unit)
            }
            return units.takeIf { hasHan && pos == code.length }
        }
    }

    private val jyutping = Regex("[a-z]{1,7}[1-6]")
    private fun han(cp: Int) = cp in 0x3400..0x9fff || cp in 0x20000..0x3347f || cp == 0x3007
    private fun ascii(c: Char) = c in 'a'..'z' || c in 'A'..'Z' || c in '0'..'9' || c in ".+#-_"

    private fun syllable(raw: String): String? {
        if (raw.length !in 1..12) return null
        if (raw.length <= 7 && raw.all { it in 'a'..'z' }) return raw
        val code = if (raw.last() in '1'..'5') raw.dropLast(1) else raw
        val normalized = Normalizer.normalize(code.lowercase(), Normalizer.Form.NFD)
            .replace("u\u0308", "v").filterNot { it in "\u0300\u0301\u0304\u030c" }
        return normalized.takeIf { it.length in 1..7 && it.all { c -> c in 'a'..'z' } }
    }

    private fun japanese(word: String, code: String): List<String>? {
        if (!word.codePoints().allMatch { han(it) || it == 0x3005 || it in 0x3041..0x30fc }) return null
        val reading = code.ifEmpty { word }.lowercase().replace(" ", "")
        val kana = if (reading.all { it in 'a'..'z' || it in "'-" }) {
            val converted = Kana.convert(reading)
            if (converted.offsets.last() != reading.length) return null
            converted.text
        } else reading
        return kana.map {
            when (it) {
                in 'ぁ'..'ゖ', 'ー' -> it.toString()
                in 'ァ'..'ヶ' -> (it - 0x60).toString()
                else -> return null
            }
        }
    }

    private fun frequency(value: String, table: String): Double? {
        if (value.isEmpty()) return if (table.startsWith("jyut6ping3")) 100.0 else 1.0
        val percent = value.endsWith('%')
        val n = value.removeSuffix("%").toDoubleOrNull() ?: return null
        if (!n.isFinite() || n < 0 || (percent && n > 100)) return null
        // rime-ice uses a corpus of billions of characters but a much smaller scale for words.
        return when (table) {
            "8105" -> n / 96
            "base", "ext", "tencent" -> (n / 48).coerceAtMost(40_000.0)
            else -> n
        }.coerceIn(1.0, 500_000.0)
    }
}
