// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.nativeime

import ing.fuyaoskyrocket.keyboard.input.voice.publish
import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
internal data class LexiconIndex(val sha256: String, val sourceHash: String, val name: String, val count: Int) {
    val fileName get() = "$sha256.idx"
}

@Serializable
internal data class Lexicon(
    val id: String, val method: String, val active: LexiconIndex, val previous: LexiconIndex? = null,
    val enabled: Boolean = true, val priority: Int = 1, val category: String = "base",
    val table: String = "", val paused: Boolean = false,
    val customName: String = "", val autoUpdate: Boolean = true
) {
    val methods get() = METHODS.keys.filterTo(mutableSetOf()) { METHODS[it] == METHODS[method] }
}

internal val dictionaryKinds = listOf("base", "extended", "trending", "slang", "mixed", "wiki",
    "moegirl", "names", "places", "idioms", "poetry")

/** The small manifest is the only mutable pointer. Read-only mappings retained by an IME or
 * browser remain valid after an update. Download addresses never enter this portable directory. */
internal class DictionaryLibrary(private val folder: File) {
    companion object {
        const val FOLDER = "native-lexicons"
        const val MANIFEST = "indexes.json"
        private val hash = Regex("[0-9a-f]{64}")
    }

    private val pointer = folder.resolve(MANIFEST)
    private class Snapshot(val books: List<Lexicon>, val indexes: Map<String, Dictionary>) {
        private val enabled = books.filter { it.enabled && it.active.sha256 in indexes }
        val methods = enabled.flatMap { it.methods }.toSet()
        val decoder = NativeDecoder(enabled.map { DecoderSource(indexes.getValue(it.active.sha256), (it.priority - 1) * 850) })
    }

    @Volatile private var loaded: Snapshot? = null
    private fun current(): Snapshot = loaded ?: synchronized(this) {
        loaded ?: runCatching { open(read(), false) }.getOrElse { Snapshot(emptyList(), emptyMap()) }.also { loaded = it }
    }

    fun list() = current().books
    fun hasIndex(book: Lexicon) = book.active.sha256 in current().indexes &&
        Files.isRegularFile(folder.resolve(book.active.fileName).toPath(), NOFOLLOW_LINKS)
    fun available(method: String) = method in current().methods
    fun decoder() = current().decoder

    fun fallback(): (String) -> String? {
        val snapshot = current()
        val characters = mutableMapOf<String, Pair<Int, String>>()
        for (book in snapshot.books) {
            if (!book.enabled || book.method != "pinyin") continue
            val dict = snapshot.indexes[book.active.sha256] ?: continue
            for (child in dict.children(0)) {
                val reading = dict.units[dict.label(child)]
                dict.words(child, 4096) { text, weight ->
                    if (text.codePointCount(0, text.length) == 1 && weight > (characters[text]?.first ?: 0))
                        characters[text] = weight to reading
                }
            }
        }
        return { characters[it]?.second }
    }

    suspend fun browse(id: String, method: String, query: String): NativeWordList? {
        val snapshot = current()
        val source = snapshot.books.find { it.id == id && method in it.methods } ?: return null
        val dictionary = snapshot.indexes[source.active.sha256] ?: return null
        return NativeWordList.scan(dictionary, METHODS.getValue(method), method, query)
    }

    private fun read(): List<Lexicon> {
        if (!pointer.exists()) return emptyList()
        require(Files.isRegularFile(pointer.toPath(), NOFOLLOW_LINKS) && pointer.length() in 1..262144)
        return Json.decodeFromString<List<Lexicon>>(pointer.readText())
    }

    private fun open(books: List<Lexicon>, verify: Boolean): Snapshot {
        require(books.size <= 64 && books.distinctBy { it.id }.size == books.size)
        val indexes = mutableMapOf<String, Dictionary>()
        val prior = loaded?.indexes.orEmpty()
        for (book in books) {
            require(book.customName == book.customName.trim() && validDictionaryName(book.customName))
            require(hash.matches(book.id) && book.priority in 0..2 && book.category in dictionaryKinds &&
                book.method in setOf("pinyin", "jyutping", "romaji", "english") && book.table.length <= 256)
            for (item in listOfNotNull(book.active, book.previous)) {
                require(hash.matches(item.sha256) && hash.matches(item.sourceHash) &&
                    item.name.length in 1..256 && item.name.none(Char::isISOControl))
                if (!verify && item !== book.active) continue
                val file = folder.resolve(item.fileName)
                val dict = try {
                    require(Files.isRegularFile(file.toPath(), NOFOLLOW_LINKS))
                    val opened = (if (!verify) prior[item.sha256] else null) ?: Dictionary.open(file, validate = verify)
                    require(opened.entries == item.count && (!verify || item.sha256 == opened.fileChecksum))
                    for (root in 0..3) {
                        require(opened.children(root).isEmpty() == (root != METHODS.getValue(book.method)))
                    }
                    opened
                } catch (error: Exception) {
                    if (verify) throw error
                    continue
                }
                if (item === book.active) indexes[item.sha256] = dict
            }
        }
        return Snapshot(books, indexes)
    }

    private fun names(books: List<Lexicon>) = books.flatMap {
        listOfNotNull(it.active.fileName, it.previous?.fileName)
    }.toSet()

    fun files(): List<File> {
        val books = read()
        if (books.isEmpty()) return emptyList()
        require(books.all { hash.matches(it.active.sha256) && it.previous?.sha256?.matches(hash) != false })
        return listOf(pointer) + names(books).map(folder::resolve)
    }

    fun validateBackup() {
        val books = read()
        require(books.isNotEmpty() && folder.list()?.toSet() == names(books) + MANIFEST)
        open(books, true)
    }

    /** Caller holds the backup gate. Do not accidentally overwrite an unreadable manifest. */
    @Synchronized fun replace(old: Lexicon?, next: Lexicon?, staged: File? = null) {
        val before = read()
        val id = requireNotNull(next?.id ?: old?.id)
        check(old == before.find { it.id == id })
        val updated = when {
            next == null -> before - requireNotNull(old)
            old == null -> before + next
            else -> before.map { if (it.id == id) next else it }
        }
        folder.mkdirs()
        if (next != null && staged == null && next.active != old?.active) {
            val target = folder.resolve(next.active.fileName)
            require(hash.matches(next.active.sha256) && Files.isRegularFile(target.toPath(), NOFOLLOW_LINKS))
            require(Dictionary.open(target, validate = true).fileChecksum == next.active.sha256)
        }
        if (staged != null) {
            val index = requireNotNull(next).active
            require(hash.matches(index.sha256))
            staged.publish(folder.resolve(index.fileName))
        }
        val keep = names(updated)
        val temp = File.createTempFile("publish-", ".tmp", folder)
        try {
            val snapshot = open(updated, false)
            if (next != null) check(next.active.sha256 in snapshot.indexes)
            val bytes = Json.encodeToString(updated).encodeToByteArray()
            require(bytes.size <= 262144)
            temp.outputStream().use { it.write(bytes); it.fd.sync() }
            temp.publish(pointer)
            loaded = snapshot
        } finally {
            temp.delete()
        }
        folder.listFiles()?.filter { it.name.endsWith(".idx") && it.name !in keep }?.forEach { it.delete() }
    }
}
