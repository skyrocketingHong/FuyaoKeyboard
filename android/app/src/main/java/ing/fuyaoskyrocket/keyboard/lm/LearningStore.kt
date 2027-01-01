// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.lm

import android.database.sqlite.SQLiteDatabase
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
    // Legacy receipts have no trustworthy language. Leave that database intact for rollback.
    private val directory = if (legacy) appContext.noBackupFilesDir else File(appContext.noBackupFilesDir, "zh-Hans").also { check(it.isDirectory || it.mkdirs()) }
    private val db = SQLiteDatabase.openOrCreateDatabase(File(directory, "personal-v1.db"), null)
    val index = WordIndex(db)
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
        // Additive table keeps the original ledger readable by older keyboards.
        if (!legacy) db.execSQL("CREATE TABLE IF NOT EXISTS adapters (id INTEGER PRIMARY KEY, cipher BLOB NOT NULL)")
        if (!legacy) db.execSQL("CREATE TABLE IF NOT EXISTS model_evidence (id INTEGER PRIMARY KEY, payload TEXT NOT NULL)")
        if (!legacy && get("wordIndex") == null) transaction {
            index.create()
            index.restore(read(),emptyList())
            put("wordIndex","1")
        }
        if (!legacy && get("lifetime") == null) transaction {
            db.execSQL("CREATE TABLE IF NOT EXISTS added(id TEXT PRIMARY KEY, time INTEGER NOT NULL)")
            val localSource = get("source")
            put("lifetime",read().receipts.count { !it.undo && !it.derived && it.retained == null && it.key.source == localSource }.toString())
        }
        old.delete()
    }

    private fun get(id: String) = db.rawQuery("SELECT value FROM meta WHERE id=?", arrayOf(id)).use {
        if (it.moveToFirst()) it.getString(0) else null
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
        val raw = requireNotNull(get("prefs"))
        val prefs = Json.decodeFromString<Preferences>(raw)
        val rows = summary("SELECT COUNT(*), SUM(length(payload)) FROM receipts")
        val words = summary("SELECT COUNT(*), SUM(length(cipher)) FROM terms")
        val versions = summary("SELECT COUNT(*), SUM(length(payload)) FROM versions")
        val adapters = summary("SELECT COUNT(*), SUM(length(cipher)) FROM adapters")
        fun estimate(n: Int, bytes: Long) = if (bytes > MAX_PACKET)
            PartEstimate(n, bytes, Availability.TooLarge) else PartEstimate(n, bytes)
        val uses = summary("SELECT COUNT(*), SUM(length(word)+length(code)+length(origin)+104) FROM word_use")
        val policyBytes = if (prefs == Preferences()) 0L else raw.length.toLong()
        return mapOf(
            BackupPart.Learning to estimate(rows.count, rows.bytes + policyBytes),
            BackupPart.Vocabulary to estimate(words.count, words.bytes + uses.bytes + policyBytes),
            BackupPart.PersonalModels to estimate(versions.count, versions.bytes + adapters.bytes)
        )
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

    fun page(after: String): List<Triple<String,String,Long>> = db.rawQuery(
        """SELECT id,cipher,COALESCE((SELECT SUM(uses) FROM word_use WHERE word=id AND code=''),0)
            FROM terms WHERE id>? ORDER BY id LIMIT 64""", arrayOf(after)
    ).use { c -> buildList {
        while (c.moveToNext()) add(Triple(c.getString(0), TermCipher.open(c.getString(0), c.getBlob(1)), c.getLong(2)))
    } }

    fun activeTerms(rows: Collection<Receipt>): MutableMap<String,String> {
        val words = mutableMapOf<String,String>()
        val ids = rows.asSequence().filter { it.memory != null }.map { it.word }.distinct().toList()
        for (batch in ids.chunked(400)) {
            val filter = batch.joinToString(",") { "?" }
            db.rawQuery("SELECT id,cipher FROM terms WHERE id IN ($filter)",batch.toTypedArray()).use { c ->
                while (c.moveToNext()) words[c.getString(0)] = TermCipher.open(c.getString(0),c.getBlob(1))
            }
        }
        return words
    }

    fun terms(): Map<String, String> = db.rawQuery("SELECT id,cipher FROM terms", null).use { cursor ->
        buildMap {
            while (cursor.moveToNext()) {
                val id = cursor.getString(0)
                put(id, TermCipher.open(id, cursor.getBlob(1)))
            }
        }
    }

    private fun add(r: Receipt) = db.execSQL("INSERT INTO receipts VALUES (?,?,?)",
        arrayOf<Any>(r.key.number,r.key.source,Json.encodeToString(r)))

    private fun term(id: String, text: String) {
        require(dictionaryTerm(text) && learningId(text) == id)
        db.execSQL("INSERT OR REPLACE INTO terms VALUES (?,?)", arrayOf(id, TermCipher.seal(id, text)))
    }

    fun append(r: Receipt, text: String?, evicted: Receipt?, prefs: Preferences?, original: Receipt?) {
        transaction {
            add(r)
            if (!r.undo && !r.derived && r.retained == null) put("lifetime",(lifetime+1).toString())
            if (text != null) {
                db.execSQL("INSERT OR IGNORE INTO added SELECT ?,? WHERE NOT EXISTS(SELECT 1 FROM terms WHERE id=?)",
                    arrayOf<Any>(r.word,r.time,r.word))
                term(r.word,text)
            }
            index.update(r, original)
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
        restored: List<PersonalModel> = emptyList(), evidence: List<Receipt> = emptyList(), uses: List<WordUse> = emptyList()
    ) {
        val prefs = data.preferences
        val keepTrainingClock = !legacy && restored.isNotEmpty() && restored.first().version.toString() == get("activeVersion")
        val oldClear = Json.decodeFromString<Preferences>(requireNotNull(get("prefs"))).cleared
        val next = maxOf(clock, uses.maxOfOrNull { it.latest.number } ?: 0L, prefs.cleared.number, prefs.associationEpoch.number, prefs.decisions.values.maxOfOrNull { it.stamp.number } ?: 0,
            prefs.removed.values.maxOfOrNull { it.number } ?: 0, data.receipts.maxOfOrNull { it.key.number } ?: 0)
        transaction {
            db.execSQL("DELETE FROM receipts")
            db.execSQL("DELETE FROM terms")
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
            words.forEach { (key, value) -> term(key,value) }
            if (!legacy) {
                index.restore(data, uses)
                if (oldClear != prefs.cleared) {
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

    fun edit(data: Ledger, old: List<Receipt>, deleted: String?, keep: List<PersonalModel>) {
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
            data.preferences.decisions.entries.firstOrNull { it.value.stamp.number == next }?.let { index.forget(it.key) }
            if (deleted != null) db.execSQL("DELETE FROM added WHERE id=?", arrayOf(deleted))
            if (deleted != null) db.execSQL("DELETE FROM terms WHERE id=?", arrayOf(deleted))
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

    fun saveDecision(prefs: Preferences) {
        val next = maxOf(prefs.associationEpoch.number, prefs.decisions.values.maxOfOrNull { it.stamp.number } ?: 0L)
        check(next > clock)
        transaction {
            prefs.decisions.entries.firstOrNull { it.value.stamp.number == next }?.let {
                index.pin(it.key,it.value.choice == Choice.Pin)
            }
            put("prefs", Json.encodeToString(prefs))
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
        require(versions().any { it.version == version })
        put("activeVersion", version.toString())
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
