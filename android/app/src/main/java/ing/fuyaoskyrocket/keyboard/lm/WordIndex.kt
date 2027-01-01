// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.lm

import android.database.sqlite.SQLiteDatabase
import kotlinx.serialization.Serializable

/** A per-installation counter, versioned even when an undo reduces it to zero. */
@Serializable
internal data class WordUse(val word: String, val code: String, val latest: Stamp, val count: Long, val time: Long) {
    fun validate() {
        latest.validate()
        require(latest.number > 0 && count in 0..latest.number && time in 1..System.currentTimeMillis()+86400000L)
        require(digest.matches(word) && (code.isEmpty() || digest.matches(code)))
    }
    val identity get() = Triple(word, code, latest.source)
}

internal fun Receipt.indexKeys(): Set<String> = buildSet {
    val entry = memory ?: return@buildSet
    add("")
    if (entry.actual.isNotEmpty()) add(entry.actual)
    addAll(entry.spellings[0].orEmpty())
}

internal fun PersonalBackup.mergeUses(other: PersonalBackup, prefs: Preferences, ids: Set<String>): List<WordUse> {
    val result = hashMapOf<Triple<String,String,String>, WordUse>()
    for (packet in listOf(this,other)) {
        val origin = packet.ledger.preferences
        for (entry in packet.uses) {
            val language = packet.details[entry.word]?.language ?: "pinyin"
            if (origin.reset(language) != prefs.reset(language)) continue
            if (entry.word !in ids || prefs.blocks(entry.word) ||
                origin.removed[entry.word] != prefs.removed[entry.word]) continue
            val old = result[entry.identity]
            if (old == null || old.latest < entry.latest) result[entry.identity] = entry
            else require(old.latest != entry.latest || old == entry)
        }
    }
    return result.values.sortedWith(compareBy({ it.word }, { it.code }, { it.latest.source }))
}

internal class WordIndex(private val db: SQLiteDatabase) {
    fun create() {
        db.execSQL("""CREATE TABLE IF NOT EXISTS word_use (
            word TEXT NOT NULL, code TEXT NOT NULL, origin TEXT NOT NULL, seq INTEGER NOT NULL,
            uses INTEGER NOT NULL, touched INTEGER NOT NULL, PRIMARY KEY(word,code,origin))""")
        db.execSQL("CREATE INDEX IF NOT EXISTS by_code ON word_use(code,word)")
        db.execSQL("CREATE TABLE IF NOT EXISTS pins(word TEXT PRIMARY KEY)")
    }

    fun pin(word: String, enabled: Boolean) {
        if (enabled) db.execSQL("INSERT OR IGNORE INTO pins VALUES (?)", arrayOf(word))
        else db.execSQL("DELETE FROM pins WHERE word=?", arrayOf(word))
    }

    fun forget(word: String) {
        db.execSQL("DELETE FROM word_use WHERE word=?", arrayOf(word))
        pin(word,false)
    }

    fun snapshot(): List<WordUse> = db.rawQuery(
        "SELECT word,code,origin,seq,uses,touched FROM word_use ORDER BY word,code,origin", null
    ).use { c -> buildList {
        while (c.moveToNext()) add(WordUse(c.getString(0),c.getString(1),Stamp(c.getLong(3),c.getString(2)),
            c.getLong(4),c.getLong(5)))
    } }

    fun restore(data: Ledger, entries: List<WordUse>) {
        db.execSQL("DELETE FROM word_use")
        db.execSQL("DELETE FROM pins")
        for ((id, decision) in data.preferences.decisions) if (decision.choice == Choice.Pin) pin(id,true)
        for (e in entries) {
            e.validate()
            if (!data.preferences.blocks(e.word)) db.execSQL("INSERT INTO word_use VALUES (?,?,?,?,?,?)",
                arrayOf<Any>(e.word,e.code,e.latest.source,e.latest.number,e.count,e.time))
        }
        // Backfill only verifiable evidence, including legacy backups with no counters.
        val events = data.receipts.associateBy { it.key }
        for (row in data.receipts) {
            if (!data.preferences.blocks(row.word)) update(row, row.undoOf?.let(events::get))
        }
        db.execSQL("DELETE FROM word_use WHERE NOT EXISTS (SELECT 1 FROM terms WHERE terms.id=word_use.word)")
    }

    fun update(row: Receipt, original: Receipt? = null) {
        val owner = if (row.undo) original?.takeIf { it.word == row.word } ?: return else row
        for (code in owner.indexKeys()) {
            // A generated compound is searchable, but is not a confirmed use.
            if (owner.derived && code.isEmpty()) continue
            db.execSQL("""INSERT INTO word_use(word,code,origin,seq,uses,touched) VALUES(?,?,?,?,?,?)
                ON CONFLICT(word,code,origin) DO UPDATE SET
                seq=excluded.seq, uses=MAX(0,word_use.uses+?), touched=excluded.touched
                WHERE excluded.seq>word_use.seq""",
                arrayOf<Any>(row.word,code,row.key.source,row.key.number,if (row.undo) 0 else 1,
                    row.time,if (row.undo) -1 else 1))
        }
    }

    fun aliases(keys: Set<String>, manualOnly: Boolean, cache: MutableMap<String,String>): List<Recall> {
        if (keys.isEmpty()) return emptyList()
        val sql = """SELECT t.id, t.cipher, coalesce(sum(u.uses),0), coalesce(max(u.touched),0), p.word, d.manual
            FROM (SELECT DISTINCT word FROM word_alias WHERE code IN (${keys.joinToString(",") { "?" }})) a
            JOIN terms t ON t.id=a.word JOIN word_detail d ON d.word=a.word
            LEFT JOIN word_use u ON u.word=a.word AND u.code='' LEFT JOIN pins p ON p.word=t.id
            WHERE ${if (manualOnly) "d.manual=1 OR p.word IS NOT NULL" else "1"}
            GROUP BY t.id ORDER BY p.word IS NOT NULL DESC, d.manual DESC, 3 DESC, 4 DESC LIMIT 32"""
        return db.rawQuery(sql, keys.toTypedArray()).use { c -> buildList {
            while (c.moveToNext()) {
                val id = c.getString(0)
                val text = cache.getOrPut(id) { TermCipher.open(id,c.getBlob(1)) }
                add(Recall(text,true,c.getLong(2).coerceAtMost(Int.MAX_VALUE.toLong()).toInt(),c.getLong(3),
                    pinned = !c.isNull(4), manual = c.getInt(5) != 0))
            }
        } }
    }

    fun lookup(keys: List<String>, cache: MutableMap<String,String>): List<Recall> {
        if (keys.isEmpty()) return emptyList()
        val placeholders = keys.joinToString(",") { "?" }
        val sql = """SELECT u.word, SUM(u.uses), t.cipher, MAX(u.touched),p.word FROM
            (SELECT word,origin,MAX(uses) AS uses, MAX(touched) AS touched FROM word_use
             WHERE code IN ($placeholders) AND uses>0 GROUP BY word,origin) u
            JOIN terms t ON t.id=u.word LEFT JOIN pins p ON u.word=p.word
            GROUP BY u.word ORDER BY p.word IS NOT NULL DESC,SUM(u.uses) DESC,MAX(u.touched) DESC,u.word LIMIT 16"""
        return db.rawQuery(sql, keys.toTypedArray()).use { c -> buildList {
            while (c.moveToNext()) {
                val id = c.getString(0)
                val text = cache.getOrPut(id) { TermCipher.open(id,c.getBlob(2)) }
                add(Recall(text, true,c.getLong(1).coerceAtMost(Int.MAX_VALUE.toLong()).toInt(),c.getLong(3),pinned = !c.isNull(4)))
            }
        } }
    }
}
