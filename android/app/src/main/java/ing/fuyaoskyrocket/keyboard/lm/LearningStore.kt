// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.lm

import android.os.CancellationSignal
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteDoneException
import ing.fuyaoskyrocket.keyboard.data.BackupPart
import ing.fuyaoskyrocket.keyboard.data.PartEstimate
import ing.fuyaoskyrocket.keyboard.data.Availability
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import ing.fuyaoskyrocket.keyboard.utils.appContext
import java.io.File
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlinx.serialization.json.Json

/** The active version leads the list, followed by the remaining versions in recency order. */
internal fun editedVersions(saved: List<PersonalModel>, version: Long, delete: Boolean): List<PersonalModel> {
    require(saved.firstOrNull()?.version != version)
    val target = saved.single { it.version == version }
    val retained = saved.filterNot { it.version == version }
    if (delete) return retained
    require(target.passed)
    return listOf(target) + retained.sortedByDescending { it.version }
}

/** Only explicit short dictionary terms are recoverable. Never persist editor text or raw input codes. */
private val technical = Regex("(?:[A-Z]{1,5}v?[0-9]{1,3}[A-Z]?|Android[0-9]{1,2})[㐀-鿿]{0,8}")
private val sensitive = Regex("(?i)otp|pin|pass(?:word|code)?|token|secret|auth|key|验证码|口令|密码|动态码|账号|密钥|https?://|www[.]|[a-z][.][a-z]{2,}")
internal fun technicalTerm(text: String) = technical.matches(text) && !sensitive.containsMatchIn(text)
internal fun safeContent(text: String) = !sensitive.containsMatchIn(text) &&
    text.none { it == '@' || it.isISOControl() || it == '/' || it == '=' || it == '_' } &&
    text.split(' ').none { token -> token.length > 20 && token.all { it in 'A'..'Z' || it in 'a'..'z' } }

internal fun dictionaryTerm(word: String) = technicalTerm(word) || word.length in 2..32 && word.all {
    it in '㐀'..'鿿' || it in 'a'..'z' || it in 'A'..'Z'
}

internal object TermCipher {
    private const val alias = "fuyao-learning-terms-v1"
    private val key by lazy {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        store.getKey(alias, null) as? SecretKey ?: KeyGenerator.getInstance("AES", "AndroidKeyStore").run {
            init(KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
            generateKey()
        }
    }
    fun seal(id: String, text: String) = sealBytes(id, text.encodeToByteArray())
    fun open(id: String, bytes: ByteArray) = openBytes(id, bytes).decodeToString()

    fun sealBytes(id: String, bytes: ByteArray): ByteArray = Cipher.getInstance("AES/GCM/NoPadding").run {
        init(Cipher.ENCRYPT_MODE, key)
        updateAAD(id.encodeToByteArray())
        iv + doFinal(bytes)
    }
    fun openBytes(id: String, bytes: ByteArray): ByteArray = Cipher.getInstance("AES/GCM/NoPadding").run {
        init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, bytes, 0, 12))
        updateAAD(id.encodeToByteArray())
        doFinal(bytes, 12, bytes.size - 12)
    }
}

internal class LearningStore(private val legacy: Boolean = false) {
    // Keep the deployed directory as the stable database location. Only the old root-level
    // ledger lacks a trustworthy language, so it is kept out of the live vocabulary.
    private val directory = if (legacy) appContext.noBackupFilesDir else File(appContext.noBackupFilesDir, "zh-Hans").also { check(it.isDirectory || it.mkdirs()) }
    private val db = SQLiteDatabase.openOrCreateDatabase(File(directory, "personal-v1.db"), null)
    private val cipher: VocabularyCipher?
    val index = WordIndex(db, ::openWord, ::readDetail)

    private fun openWord(id: String, bytes: ByteArray) = cipher?.open(id,bytes) ?: TermCipher.open(id,bytes)
    private fun sealWord(id: String, text: String) = cipher?.seal(id,text) ?: TermCipher.seal(id,text)
    private val old = AtomicFile(File(directory, "lm-counts"))

    private inline fun transaction(body: () -> Unit) {
        db.beginTransaction()
        try {
            body()
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
    }

    init {
        check(db.version in 0..1)
        if (db.version == 0) transaction {
            db.execSQL("CREATE TABLE meta (id TEXT PRIMARY KEY, value TEXT NOT NULL)")
            db.execSQL("CREATE TABLE receipts (seq INTEGER, source TEXT, payload TEXT NOT NULL, PRIMARY KEY(seq,source))")
            db.execSQL("CREATE TABLE terms (id TEXT PRIMARY KEY, cipher BLOB NOT NULL)")
            db.execSQL("CREATE TABLE versions (id INTEGER PRIMARY KEY, payload TEXT NOT NULL)")
            val counts = if (old.baseFile.exists() || File(directory, "lm-counts.bak").exists())
                Json.decodeFromString<Map<String,Int>>(old.readFully().decodeToString()) else emptyMap()
            val migrated = Preferences(legacy = counts)
            migrated.validate()
            put("prefs", Json.encodeToString(migrated))
            put("source",newSource())
            put("clock","0")
            db.version = 1
        }
        check(get("source") != null && get("prefs") != null)
        cipher = if (legacy) null else VocabularyCipher.load(get(VocabularyCipher.KEY)) {
            put(VocabularyCipher.KEY,it)
        }
        // Existing terms, selection receipts and word IDs remain in place.
        if (!legacy) db.execSQL("CREATE TABLE IF NOT EXISTS adapters (id INTEGER PRIMARY KEY, cipher BLOB NOT NULL)")
        if (!legacy) db.execSQL("CREATE TABLE IF NOT EXISTS model_evidence (id INTEGER PRIMARY KEY, payload TEXT NOT NULL)")
        val indexed = get("wordIndex") != null
        if (!legacy && !indexed) transaction {
            index.create()
            index.restore(read(),emptyList())
            put("wordIndex","1")
        }
        if (!legacy) transaction {
            db.execSQL("""CREATE TABLE IF NOT EXISTS word_detail(
                word TEXT PRIMARY KEY, language TEXT NOT NULL, manual INTEGER NOT NULL, payload BLOB NOT NULL)""")
            val columns = db.rawQuery("PRAGMA table_info(word_detail)",null).use { c ->
                buildSet { while (c.moveToNext()) add(c.getString(1)) }
            }
            if ("sources" !in columns) db.execSQL("ALTER TABLE word_detail ADD COLUMN sources INTEGER NOT NULL DEFAULT 0")
            if ("frequency" !in columns) db.execSQL("ALTER TABLE word_detail ADD COLUMN frequency INTEGER NOT NULL DEFAULT 0")
            db.execSQL("CREATE TABLE IF NOT EXISTS word_alias(code TEXT, word TEXT, PRIMARY KEY(code,word))")
            db.execSQL("CREATE INDEX IF NOT EXISTS alias_owner ON word_alias(word)")
            db.execSQL("CREATE TABLE IF NOT EXISTS history_alias(word TEXT, code TEXT, PRIMARY KEY(word,code)) WITHOUT ROWID")
        }
        if (!legacy && get("lifetime") == null) transaction {
            db.execSQL("CREATE TABLE IF NOT EXISTS added(id TEXT PRIMARY KEY, time INTEGER NOT NULL)")
            val localSource = get("source")
            put("lifetime",read().receipts.count { !it.undo && !it.derived && it.retained == null && it.key.source == localSource }.toString())
        }
        if (!legacy && get("scopedWords") == null) transaction {
            // Old receipts carry no plaintext readings. Only migrate a source flag with evidence.
            val ledger = read()
            val generated = ledger.receipts.filter { it.derived }
            for ((id,row) in generated.associateBy { it.word }) if (contains(id) && detail(id) == null) {
                val added = db.rawQuery("SELECT time FROM added WHERE id=?",arrayOf(id)).use {
                    if (it.moveToFirst()) it.getLong(0) else 0L
                }
                saveDetail(id, "", WordDetail.learned(row).copy(added = added))
            }
            if (indexed) for (r in generated) db.execSQL("""UPDATE word_use SET uses=max(0,uses-1)
                WHERE word=? AND code='' AND origin=? AND seq>=?""",arrayOf<Any>(r.word,r.key.source,r.key.number))
            for ((id,d) in ledger.preferences.decisions) if (d.choice == Choice.Pin) preserveCodes(id,d.stamp)
            put("scopedWords","1")
        }
        if (!legacy && get("wordSources") == null) transaction {
            val prefs = preferences()
            // The set of aliases is unchanged. Read each encrypted detail once, never decrypt
            // word text, and avoid rebuilding hundreds of thousands of existing index entries.
            var last = ""
            do {
                val updates = mutableMapOf<String,WordDetail>()
                var count = 0
                db.rawQuery("""SELECT word,payload,frequency FROM word_detail
                    WHERE word>? ORDER BY word LIMIT 512""",arrayOf(last)).use { c ->
                    while (c.moveToNext()) {
                        last = c.getString(0)
                        val old = readDetail(last,c.getBlob(1),c.getInt(2))
                        val current = old.migrate(last,prefs)
                        if (current !== old || current.sources != 0) updates[last] = current
                        count++
                    }
                }
                for ((id,meta) in updates) {
                    db.execSQL("UPDATE word_detail SET manual=?,sources=?,payload=? WHERE word=?",
                        arrayOf<Any>(if (meta.manual) 1 else 0,meta.sources,sealDetail(id,meta),id))
                }
            } while (count == 512)
            put("wordSources","1")
        }
        if (!legacy && get("aliasSources") == null) transaction {
            // Only mixed-source entries need per-code priority. Repair previously pinned imports
            // too, as their Flypy aliases may have been recomputed without the word length.
            var last = ""
            do {
                val batch = mutableMapOf<String,Pair<String,WordDetail>>()
                db.rawQuery("""SELECT d.word,t.cipher,d.payload,d.frequency FROM word_detail d
                    JOIN terms t ON t.id=d.word WHERE d.word>? AND (d.sources & ${WordDetail.IMPORT})<>0
                    AND (d.manual=1 OR d.word IN (SELECT word FROM pins)) ORDER BY d.word LIMIT 512""",
                    arrayOf(last)).use { c ->
                    while (c.moveToNext()) {
                        last = c.getString(0)
                        batch[last] = openWord(last,c.getBlob(1)) to readDetail(last,c.getBlob(2),c.getInt(3))
                    }
                }
                for ((id, value) in batch) saveAliases(id, value.first, value.second)
            } while (batch.size == 512)
            put("aliasSources","1")
        }
        old.delete()
    }

    // The deletion barriers of a large vocabulary can exceed CursorWindow's per-row limit.
    private fun get(id: String) = db.compileStatement("SELECT value FROM meta WHERE id=?").use {
        it.bindString(1,id)
        try { it.simpleQueryForString() } catch (_: SQLiteDoneException) { null }
    }

    private fun put(id: String, value: String) =
        db.execSQL("INSERT OR REPLACE INTO meta VALUES (?,?)", arrayOf(id, value))

    val source = requireNotNull(get("source"))
    var clock = requireNotNull(get("clock")).toLong()
        private set

    fun committed(id: String) = get("transaction") == id
    fun backupEstimates(): Map<BackupPart, PartEstimate> {
        fun summary(sql: String) = db.rawQuery(sql, null).use {
            check(it.moveToFirst())
            PartEstimate(it.getInt(0), it.getLong(1))
        }
        val prefs = preferences()
        val versions = summary("SELECT COUNT(*), SUM(length(payload)) FROM versions")
        val adapters = summary("SELECT COUNT(*), SUM(length(cipher)) FROM adapters")
        fun estimate(n: Int, bytes: Long) = if (bytes > MAX_PACKET)
            PartEstimate(n, bytes, Availability.TooLarge) else PartEstimate(n, bytes)
        val parts = BackupPart.languages.entries.associate { it.value to it.key }
        val groups = mutableMapOf<BackupPart,PartEstimate>()
        db.rawQuery("""SELECT coalesce(language,'pinyin'), count(*), sum(length(cipher)+coalesce(length(payload),0)+64)
            FROM terms LEFT JOIN word_detail ON word=id GROUP BY 1""",null).use { c ->
            while (c.moveToNext()) groups[parts.getValue(c.getString(0))] = estimate(c.getInt(1), c.getLong(2))
        }
        val costs = mutableMapOf<String,Long>()
        db.rawQuery("SELECT payload FROM receipts",null).use { c ->
            while (c.moveToNext()) {
                val json = c.getString(0)
                val lang = Json.decodeFromString<Receipt>(json).language
                costs[lang] = (costs[lang] ?: 0) + json.length
            }
        }
        db.rawQuery("""SELECT coalesce(language,'pinyin'),count(*) FROM word_use
            LEFT JOIN word_detail USING(word) GROUP BY 1""", null).use { c ->
            while (c.moveToNext()) costs[c.getString(0)] = (costs[c.getString(0)] ?: 0) + c.getLong(1)*160
        }
        for ((lang,part) in parts) {
            val base = groups[part] ?: PartEstimate()
            val decisions = prefs.select(setOf(lang))
            val bytes = if (decisions == Preferences()) 0 else Json.encodeToString(decisions).length
            groups[part] = estimate(base.count, base.bytes + (costs[lang] ?: 0) + bytes)
        }
        groups[BackupPart.PersonalModels] = estimate(versions.count, versions.bytes + adapters.bytes)
        return groups
    }

    fun preferences() = Json.decodeFromString<Preferences>(requireNotNull(get("prefs")))

    fun read(): Ledger {
        val prefs = preferences()
        val receipts = db.rawQuery("SELECT payload FROM receipts ORDER BY seq, source", null).use { cursor ->
            buildList<Receipt> { while (cursor.moveToNext()) add(Json.decodeFromString(cursor.getString(0))) }
        }
        return Ledger(prefs, receipts)
    }

    val lifetime get() = get("lifetime")?.toLongOrNull() ?: 0L
    fun newTerms(): Int {
        val since = java.time.LocalDate.now().minusDays(6).atStartOfDay(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
        return android.database.DatabaseUtils.longForQuery(db,"SELECT COUNT(*) FROM added WHERE time>=?",arrayOf(since.toString())).toInt()
    }

    fun termCount() = android.database.DatabaseUtils.longForQuery(db,"SELECT COUNT(*) FROM terms",null).toInt()

    private val historyFilter = """(d.word IS NULL
        OR (d.sources & ${WordDetail.IMPORTS or WordDetail.GENERATED})<>0
        OR EXISTS (SELECT 1 FROM word_use WHERE word=t.id AND code='' AND uses>0))"""

    fun termCount(language: String, history: Boolean = false): Int {
        require(language in wordLanguages)
        return android.database.DatabaseUtils.longForQuery(db,
            """SELECT count(*) FROM terms t LEFT JOIN word_detail d ON d.word=t.id
                WHERE coalesce(d.language,'pinyin')=? AND ${if (history) historyFilter else "d.manual=1"}""",
            arrayOf(language)).toInt()
    }

    fun activeTerms(rows: Collection<Receipt>): MutableMap<String,String> {
        val words = mutableMapOf<String,String>()
        val ids = rows.asSequence().filter { it.memory != null }.map { it.word }.distinct().toList()
        for (batch in ids.chunked(400)) {
            val filter = batch.joinToString(",") { "?" }
            db.rawQuery("SELECT id,cipher FROM terms WHERE id IN ($filter)",batch.toTypedArray()).use { c ->
                while (c.moveToNext()) words[c.getString(0)] = openWord(c.getString(0),c.getBlob(1))
            }
        }
        return words
    }

    fun text(id: String) = db.rawQuery("SELECT cipher FROM terms WHERE id=?",arrayOf(id)).use { c ->
        check(c.moveToFirst())
        openWord(id,c.getBlob(0))
    }

    fun terms(): Map<String, String> = db.rawQuery("SELECT id,cipher FROM terms", null).use { cursor ->
        buildMap {
            while (cursor.moveToNext()) {
                val id = cursor.getString(0)
                put(id, openWord(id,cursor.getBlob(1)))
            }
        }
    }

    private fun add(r: Receipt) = db.execSQL("INSERT INTO receipts VALUES (?,?,?)",
        arrayOf<Any>(r.key.number,r.key.source,Json.encodeToString(r)))

    fun detail(id: String): WordDetail? = db.rawQuery(
        "SELECT payload,frequency FROM word_detail WHERE word=?", arrayOf(id)).use { c ->
        if (c.moveToFirst()) readDetail(id,c.getBlob(0),c.getInt(1)) else null
    }

    private fun readDetail(id: String, bytes: ByteArray, frequency: Int) =
        Json.decodeFromString<WordDetail>(openWord("reading:$id",bytes)).copy(frequency = frequency)

    fun details(): Map<String,WordDetail> = db.rawQuery("SELECT word,payload,frequency FROM word_detail", null).use { c ->
        buildMap {
            while (c.moveToNext()) put(c.getString(0),readDetail(c.getString(0),c.getBlob(1),c.getInt(2)))
        }
    }

    private fun sealDetail(id: String, meta: WordDetail): ByteArray {
        meta.validate()
        // Like word_use.uses, the cumulative floor is queryable without opening private words.
        return sealWord("reading:$id",Json.encodeToString(meta.copy(frequency = 0)))
    }

    private fun saveDetail(id: String, text: String, meta: WordDetail) {
        val sealed = sealDetail(id,meta)
        db.execSQL("INSERT OR REPLACE INTO word_detail(word,language,manual,payload,frequency,sources) VALUES (?,?,?,?,?,?)",
            arrayOf<Any>(id,meta.language,if (meta.manual) 1 else 0,sealed,meta.frequency,meta.sources))
        saveAliases(id,text,meta)
    }

    private fun saveAliases(id: String, text: String, meta: WordDetail) {
        val aliases = meta.aliases(text)
        db.execSQL("DELETE FROM word_alias WHERE word=?", arrayOf(id))
        db.execSQL("DELETE FROM history_alias WHERE word=?", arrayOf(id))
        for (alias in aliases) db.execSQL("INSERT INTO word_alias VALUES (?,?)", arrayOf(alias,id))
        for (alias in meta.historyAliases(text,aliases))
            db.execSQL("INSERT INTO history_alias VALUES (?,?)", arrayOf(id,alias))
    }

    fun manualIds() = db.rawQuery("SELECT word FROM word_detail WHERE manual=1", null).use { c ->
        buildSet { while (c.moveToNext()) add(c.getString(0)) }
    }

    private fun preserveCodes(id: String, stamp: Stamp) {
        val info = detail(id) ?: WordDetail("pinyin",emptyList(),false,false,0L,stamp)
        if (info.readings.isNotEmpty() || info.fixedCodes.isNotEmpty() || info.language == "english") return
        val fixed = index.codes(id)
        if (fixed.isNotEmpty()) saveDetail(id,text(id),info.copy(fixedCodes = fixed,stamp = stamp))
    }

    fun contains(id: String) = db.rawQuery("SELECT 1 FROM terms WHERE id=?", arrayOf(id)).use { it.moveToFirst() }

    fun frequencies() = db.rawQuery("""SELECT word,max(total) FROM (
        SELECT word,sum(uses) AS total FROM word_use WHERE code='' AND uses>0 GROUP BY word
        UNION ALL SELECT word,frequency FROM word_detail WHERE frequency>0
    ) GROUP BY word""", null).use { c ->
        buildMap { while (c.moveToNext()) put(c.getString(0), c.getLong(1).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()) }
    }

    /** Clear operations need only identities, so never decrypt a whole vocabulary to select it. */
    fun wordScopes(languages: Set<String>): Map<String,WordScope> =
        db.rawQuery("""SELECT t.id,coalesce(d.language,'pinyin'),d.manual,d.sources,
            EXISTS (SELECT 1 FROM word_use WHERE word=t.id AND code='' AND uses>0)
            FROM terms t LEFT JOIN word_detail d ON d.word=t.id""", null).use { c ->
            buildMap {
                while (c.moveToNext()) {
                    val lang = c.getString(1)
                    if (lang in languages) put(c.getString(0),WordScope(lang,c.getInt(2) != 0,c.getInt(3),c.getInt(4) != 0))
                }
            }
        }

    fun hasUsage(id: String) = db.rawQuery(
        "SELECT 1 FROM word_use WHERE word=? AND code='' AND uses>0 LIMIT 1",arrayOf(id)
    ).use { it.moveToFirst() }

    fun historyWindow(language: String, prefs: Preferences, recent: Boolean, query: PersonalWordQuery?,
                      offset: Int, limit: Int,
                      signal: CancellationSignal): HistoryWindow {
        require(language in wordLanguages && offset >= 0 && limit in 1..4096)
        val keys = query?.lookupKeys(language).orEmpty()
        val args = buildList {
            add(language)
            if (query != null) {
                add(wordId(language, query.text))
                addAll(keys)
                addAll(keys)
            }
            add((limit + 1).toString())
            add(offset.toString())
        }
        return db.rawQuery(historyOrderSql(recent, keys.size), args.toTypedArray(), signal).use { cursor ->
            val ids = ArrayList<String>(limit)
            var scanned = 0
            while (scanned < limit && cursor.moveToNext()) {
                scanned++
                val id = cursor.getString(0)
                if (cursor.getInt(1) == 0 || when (prefs.decisions[id]?.choice) {
                        Choice.Pin, Choice.Ignore -> true
                        else -> false
                    }) ids.add(id)
            }
            HistoryWindow(ids, if (cursor.moveToNext()) offset + scanned else null)
        }
    }

    fun personalWords(language: String, prefs: Preferences, ids: List<String>? = null,
                      search: PersonalWordQuery? = null, checkActive: () -> Unit): List<PersonalWord> {
        require(language in wordLanguages)
        val filter = if (ids != null) {
            require(ids.size in 1..128)
            "t.id IN (${ids.joinToString(",") { "?" }})"
        } else "(d.manual=1 OR (d.sources & ${WordDetail.REVIEW})<>0)"
        val arguments = arrayOf(language) + ids.orEmpty()
        val han = search?.text?.any { it in '㐀'..'鿿' } == true
        val sql = """SELECT t.id, t.cipher, d.payload, a.time, u.code, u.uses, u.touched, d.frequency
            FROM terms t LEFT JOIN word_detail d ON t.id=d.word LEFT JOIN added a ON t.id=a.id
            LEFT JOIN word_use u ON t.id=u.word WHERE coalesce(d.language, 'pinyin')=? AND $filter ORDER BY t.id"""
        val result = db.rawQuery(sql, arguments).use { c ->
            buildList<PersonalWord> {
                var more = c.moveToFirst()
                while (more) {
                    checkActive()
                    val id = c.getString(0)
                    val word = openWord(id,c.getBlob(1))
                    // Stored readings and key aliases cannot contain Han characters.
                    if (han && !word.contains(checkNotNull(search).text, ignoreCase = true)) {
                        do { more = c.moveToNext() } while (more && c.getString(0) == id)
                        continue
                    }
                    val legacy = c.isNull(2)
                    val meta = if (legacy) WordDetail(language,emptyList(),false,false,c.getLong(3),Stamp())
                        else readDetail(id,c.getBlob(2),c.getInt(7))
                    val codes = mutableSetOf<String>()
                    var count = 0L
                    var time = 0L
                    do {
                        if (!c.isNull(4)) {
                            val code = c.getString(4)
                            if (code.isEmpty()) {
                                count += c.getLong(5)
                                if (c.getLong(5) > 0L) time = maxOf(time,c.getLong(6))
                            } else if (c.getLong(5) > 0L) codes.add(code)
                        }
                        more = c.moveToNext()
                    } while (more && c.getString(0) == id)
                    val choice = prefs.decisions[id]?.choice ?: Choice.Normal
                    val row = PersonalWord(id,word,meta,maxOf(count,meta.frequency.toLong()),time,choice,codes)
                    if (search == null || han || row.matches(search)) add(row)
                }
            }
        }
        if (ids == null) return result
        val found = result.associateBy { it.id }
        return ids.mapNotNull(found::get)
    }

    private fun term(id: String, text: String, meta: WordDetail? = null) {
        require(if (meta == null) dictionaryTerm(text) && learningId(text) == id
            else wordAllowed(meta.language,text) && wordId(meta.language,text) == id)
        db.execSQL("INSERT OR REPLACE INTO terms VALUES (?,?)", arrayOf(id, sealWord(id,text)))
        if (meta != null) saveDetail(id,text,meta)
    }

    fun importCommitted(marker: String) = get("mergedVocabulary") == marker

    /** One transaction publishes spelling aliases, terms, counters and the optional migration receipt. */
    fun importWords(
        batch: ImportedHistory, marker: String?, enabled: Boolean, prefs: Preferences,
        progress: (ImportProgress) -> Unit
    ): ImportedHistory.Receipt {
        val stamp = Stamp(clock + 1,source)
        lateinit var result: ImportedHistory.Receipt
        transaction {
            result = batch.apply(prefs,stamp,System.currentTimeMillis(),enabled,::detail,
                exists = { id -> db.rawQuery("""SELECT 1 FROM terms t LEFT JOIN word_detail d ON d.word=t.id
                    WHERE t.id=? AND $historyFilter""",arrayOf(id)).use { it.moveToFirst() } },
                put = { entry,meta ->
                    term(entry.id,entry.word,meta)
                    db.execSQL("INSERT OR IGNORE INTO added VALUES (?,?)",arrayOf<Any>(entry.id,meta.added))
                }, count = { termCount("pinyin", history = true) }, progress = progress)
            progress(ImportProgress(ImportStage.Committing,batch.entries.size,batch.entries.size))
            if (result.added + result.updated > 0) put("clock",stamp.number.toString())
            if (marker != null) put("mergedVocabulary",marker)
        }
        if (result.added + result.updated > 0) clock = stamp.number
        return result
    }

    fun append(r: Receipt, text: String?, evicted: Receipt?, prefs: Preferences?, original: Receipt?,
               detail: WordDetail?, previousUse: Long) {
        transaction {
            add(r)
            if (!r.undo && !r.derived && r.retained == null) put("lifetime",(lifetime+1).toString())
            if (text != null) {
                db.execSQL("INSERT OR IGNORE INTO added SELECT ?,? WHERE NOT EXISTS(SELECT 1 FROM terms WHERE id=?)",
                    arrayOf<Any>(r.word,r.time,r.word))
                val previous = detail(r.word)
                val incoming = detail ?: WordDetail.learned(r)
                if (previous == null) term(r.word,text,incoming)
                else {
                    val next = previous.usedAs(incoming)
                    if (next !== previous) saveDetail(r.word,text,next)
                }
            }
            index.update(r, original,previousUse)
            if (evicted != null) db.execSQL("DELETE FROM receipts WHERE seq=? AND source=?",
                arrayOf<Any>(evicted.key.number,evicted.key.source))
            if (prefs != null) put("prefs", Json.encodeToString(prefs))
            put("clock",r.key.number.toString())
        }
        clock = r.key.number
    }

    fun evidence(): List<Receipt> = db.rawQuery("SELECT payload FROM model_evidence ORDER BY id", null).use { rows ->
        buildList { while (rows.moveToNext()) add(Json.decodeFromString<Receipt>(rows.getString(0))) }
    }

    fun replace(
        data: Ledger, words: Map<String,String>, transactionId: String? = null,
        restored: List<PersonalModel> = emptyList(), evidence: List<Receipt> = emptyList(), uses: List<WordUse> = emptyList(),
        details: Map<String,WordDetail> = emptyMap()
    ) {
        val prefs = data.preferences
        val keepTrainingClock = !legacy && restored.isNotEmpty() && restored.first().version.toString() == get("activeVersion")
        val oldClear = preferences()
        val next = maxOf(clock, details.values.maxOfOrNull { it.stamp.number } ?: 0L,
            prefs.resets.values.maxOfOrNull { it.number } ?: 0L, uses.maxOfOrNull { it.latest.number } ?: 0L, prefs.cleared.number, prefs.associationEpoch.number, prefs.decisions.values.maxOfOrNull { it.stamp.number } ?: 0,
            prefs.removed.values.maxOfOrNull { it.number } ?: 0, data.receipts.maxOfOrNull { it.key.number } ?: 0)
        transaction {
            db.execSQL("DELETE FROM receipts")
            db.execSQL("DELETE FROM terms")
            if (!legacy) {
                db.execSQL("DELETE FROM word_alias")
                db.execSQL("DELETE FROM history_alias")
                db.execSQL("DELETE FROM word_detail")
            }
            db.execSQL("DELETE FROM versions")
            if (!legacy) {
                db.execSQL("DELETE FROM adapters")
                db.execSQL("DELETE FROM model_evidence")
                for (row in evidence) db.execSQL("INSERT INTO model_evidence(payload) VALUES (?)",
                    arrayOf(Json.encodeToString(row)))
                if (!keepTrainingClock) resetTrainingClock()
            }
            put("prefs", Json.encodeToString(prefs))
            put("clock",next.toString())
            data.receipts.forEach(::add)
            val generated = if (legacy) emptyMap() else data.receipts.filter { it.derived }.associateBy { it.word }
            words.forEach { (key, value) ->
                val detail = details[key]?.migrate(key,prefs) ?: generated[key]?.let { WordDetail.learned(it).copy(added = 0L) }
                term(key,value,detail)
            }
            if (!legacy) {
                index.restore(data, uses)
                for ((id,d) in prefs.decisions) if (d.choice == Choice.Pin) preserveCodes(id,d.stamp)
                if (wordLanguages.all { oldClear.reset(it) != prefs.reset(it) }) {
                    put("lifetime","0")
                    db.execSQL("DELETE FROM added")
                } else db.execSQL("DELETE FROM added WHERE id NOT IN (SELECT id FROM terms)")
            }
            restored.forEach(::insertVersion)
            put("activeVersion", restored.firstOrNull()?.version?.toString().orEmpty())
            if (transactionId != null) put("transaction",transactionId)
        }
        clock = next
    }

    fun edit(data: Ledger, old: List<Receipt>, deleted: Set<String>, keep: List<PersonalModel>,
             changes: Map<String,Pair<String,WordDetail>> = emptyMap(), reset: Set<String> = emptySet()) {
        val rows = data.receipts.associateBy { it.key }
        val next = clock + 1
        val retained = keep.mapTo(hashSetOf()) { it.version }
        val discarded = versions().filterNot { it.version in retained }
        val evidence = evidence()
        transaction {
            for (row in old) {
                val fresh = rows[row.key]
                if (row == fresh) continue
                db.execSQL("DELETE FROM receipts WHERE seq=? AND source=?", arrayOf<Any>(row.key.number,row.key.source))
                if (fresh != null) add(fresh)
            }
            if (wordLanguages.all { data.preferences.reset(it).number == next }) put("lifetime","0")
            for ((id,d) in data.preferences.decisions) if (d.choice == Choice.Pin && d.stamp.number == next)
                preserveCodes(id,d.stamp)
            for (id in deleted + reset) index.forget(id)
            for (id in reset - deleted) db.execSQL("UPDATE word_detail SET frequency=0 WHERE word=?",arrayOf(id))
            for (id in deleted) {
                db.execSQL("DELETE FROM added WHERE id=?", arrayOf(id))
                db.execSQL("DELETE FROM terms WHERE id=?", arrayOf(id))
                db.execSQL("DELETE FROM word_detail WHERE word=?", arrayOf(id))
                db.execSQL("DELETE FROM word_alias WHERE word=?", arrayOf(id))
                db.execSQL("DELETE FROM history_alias WHERE word=?", arrayOf(id))
            }
            for ((id, change) in changes) {
                term(id, change.first, change.second)
                db.execSQL("INSERT OR IGNORE INTO added VALUES (?,?)",arrayOf<Any>(id,change.second.added))
            }
            for ((id, decision) in data.preferences.decisions)
                if (decision.stamp.number == next || id in reset) index.pin(id, decision.choice == Choice.Pin)
            for (model in discarded) db.execSQL("DELETE FROM versions WHERE id=?", arrayOf<Any>(model.version))
            if (discarded.isNotEmpty()) {
                pruneAdapters()
                put("activeVersion", keep.firstOrNull()?.version?.toString().orEmpty())
                resetTrainingClock()
            }
            if (evidence.isNotEmpty()) {
                val safe = evidence.filterNot { it.word in data.preferences.removed || it.rival in data.preferences.removed }
                db.execSQL("DELETE FROM model_evidence")
                if (keep.isNotEmpty()) for (row in safe)
                    db.execSQL("INSERT INTO model_evidence(payload) VALUES (?)", arrayOf(Json.encodeToString(row)))
            }
            put("prefs", Json.encodeToString(data.preferences))
            put("clock", next.toString())
        }
        clock = next
    }

    fun acknowledge(id: String) = put("transaction", id)

    fun versions(): List<PersonalModel> {
        val active = get("activeVersion")?.toLongOrNull()
        val sql = if (legacy) "SELECT payload,NULL FROM versions ORDER BY id DESC" else
            "SELECT v.payload,a.cipher FROM versions v LEFT JOIN adapters a ON v.id=a.id ORDER BY v.id DESC"
        return db.rawQuery(sql, null).use { c ->
            buildList {
                while (c.moveToNext()) {
                    val model = Json.decodeFromString<PersonalModel>(c.getString(0))
                    when (model.format) {
                        1 -> add(model)
                        2 -> if (!c.isNull(1)) {
                            val network = runCatching {
                                val json = TermCipher.open("adapter:${model.version}", c.getBlob(1))
                                Json.decodeFromString<PersonalNetwork>(json)
                            }.getOrNull()
                            if (network != null) add(model.copy(network = network))
                        }
                    }
                }
            }.sortedByDescending { it.version == active }
        }
    }

    private fun pruneAdapters() {
        db.execSQL("DELETE FROM adapters WHERE id NOT IN (SELECT id FROM versions)")
    }

    val lastTraining get() = get("lastTraining")?.toLongOrNull() ?: 0L
    val lastEvidence get() = get("lastEvidence").orEmpty()
    private fun resetTrainingClock() {
        put("lastTraining","0")
        put("lastEvidence","")
    }

    fun ranTraining(hash: String) = transaction {
        put("lastTraining",System.currentTimeMillis().toString())
        put("lastEvidence",hash)
    }

    private fun insertVersion(model: PersonalModel) {
        check(model.passed)
        if (model.format == 2) {
            val json = Json.encodeToString(requireNotNull(model.network))
            val cipher = TermCipher.seal("adapter:${model.version}", json)
            db.execSQL("INSERT OR REPLACE INTO adapters VALUES (?,?)", arrayOf<Any>(model.version, cipher))
        }
        db.execSQL("INSERT INTO versions VALUES (?,?)", arrayOf<Any>(model.version, Json.encodeToString(model)))
    }
    fun activate(model: PersonalModel) = transaction {
        insertVersion(model)
        put("activeVersion",model.version.toString())
        put("lastTraining",System.currentTimeMillis().toString())
        put("lastEvidence",model.evidenceHash)
        db.execSQL("DELETE FROM versions WHERE id NOT IN (SELECT id FROM versions ORDER BY id DESC LIMIT 5)")
        pruneAdapters()
    }
    fun select(version: Long) = transaction {
        require(versions().any { it.version == version && it.passed })
        put("activeVersion", version.toString())
    }

    fun deleteVersion(version: Long) = transaction {
        // Read the active pointer inside the same transaction as the deletion.
        check(get("activeVersion") != version.toString())
        check(db.delete("versions", "id=?", arrayOf(version.toString())) == 1)
        pruneAdapters()
    }

    fun resetModels() = transaction {
        db.execSQL("DELETE FROM versions")
        db.execSQL("DELETE FROM model_evidence")
        pruneAdapters()
        put("activeVersion", "")
        resetTrainingClock()
    }

    fun rollback() = select(versions()[1].version)
}
