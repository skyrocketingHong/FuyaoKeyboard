// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.data

import ing.fuyaoskyrocket.keyboard.lm.*
import ing.fuyaoskyrocket.keyboard.rime.backup.BackupPasswordException
import java.io.ByteArrayOutputStream
import java.net.URL
import java.security.cert.Certificate
import javax.net.ssl.HttpsURLConnection
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class LearningExchangeTest {
    @get:Rule val temporary = TemporaryFolder()
    private val server = mutableMapOf<String, ByteArray>()
    private val index = "fuyao-v1.index"
    private var revision = 0
    private var conflict = false

    // The only substitute is the wire. Exercise the actual encryption, manifests, upload receipts and merge.
    private inner class Store(url: URL) : HttpsURLConnection(url) {
        val name = url.path.substringAfterLast('/')
        val sent = ByteArrayOutputStream()
        override fun getCipherSuite() = ""
        override fun getLocalCertificates(): Array<Certificate>? = null
        override fun getServerCertificates(): Array<Certificate> = emptyArray()
        override fun getInputStream() = server.getValue(name).inputStream()
        override fun getOutputStream() = sent
        override fun getContentLengthLong() = server[name]?.size?.toLong() ?: -1L
        override fun getHeaderFields() = mapOf("ETag" to listOf("\"$revision\""))
        override fun getResponseCode(): Int {
            if (requestMethod != "PUT") return if (name in server) 200 else 404
            if (conflict && name == index) return 412
            if (name !in server) assertEquals("*", getRequestProperty("If-None-Match"))
            else {
                assertEquals(index, name)
                assertEquals("\"$revision\"", getRequestProperty("If-Match"))
            }
            if (name == index) revision++
            server[name] = sent.toByteArray()
            return 201
        }
        override fun usingProxy() = false
        override fun connect() = Unit
        override fun disconnect() = Unit
    }

    private inner class Peer(label: String, phrase: String) {
        val id = newSource()
        val word = learningId(phrase)
        var data = PersonalBackup(2, Ledger(receipts = listOf(Receipt(Stamp(1,id),1,word))),
            mapOf(word to phrase), emptyList(), "zh-Hans")
        var report = TransferReport()
        val config = TransferConfig(source = id, label = label, url = "https://example.invalid/private/",
            username = "demo", password = "fixture", passphrase = "synthetic example")
        suspend fun sync(settings: TransferConfig = config) {
            val dav = SyncDav(config.url, config.username, config.password, ::Store)
            report = LearningExchange(temporary.newFolder(), settings, report, dav, id) { true }
                .sync({ remote, _ -> data = combineSources(data, remote) }) { data }
        }
    }

    @Test fun importedFrequencyTravelsAsOneMandarinRecordAndBlockedDevicesAreNotRelayed() = runBlocking {
        val phone = Peer("phone", "圆满成功")
        val tablet = Peer("tablet", "工作完成")
        val imported = WordDetail("pinyin", listOf("yuan man cheng gong"), true, false, 1L,
            Stamp(1,phone.id), frequency = 41)
        phone.data = PersonalBackup(3,Ledger(),phone.data.terms,emptyList(),details = mapOf(phone.word to imported))
        phone.sync()
        assertTrue(server.values.none { it.decodeToString().contains("圆满成功") })
        tablet.sync()
        assertEquals(imported, tablet.data.details[phone.word])
        assertEquals(1,tablet.data.ledger.receipts.size)
        assertTrue(tablet.data.uses.isEmpty())
        val original = tablet.report.receipts.getValue(tablet.id)
        tablet.sync()
        assertFalse(tablet.report.changed)
        tablet.sync(tablet.config.copy(blocked = setOf(phone.id)))
        assertNotEquals(original, tablet.report.receipts.getValue(tablet.id))
        // Exclusion concerns transmission only. The local entry is unchanged.
        assertEquals(imported, tablet.data.details[phone.word])
        assertFalse(phone.id in tablet.report.receipts)
        val observer = Peer("third", "关注细节")
        observer.sync(observer.config.copy(blocked = setOf(phone.id)))
        assertFalse(phone.word in observer.data.terms)
        assertFalse(phone.word in observer.data.details)
        assertTrue(tablet.word in observer.data.terms)
    }

    @Test fun expandingScopeRevisitsUnchangedPeersWithoutReplayingRimeOrRevivingDeletes() = runBlocking {
        val a = Peer("phone", "圆满成功")
        val b = Peer("tablet", "工作完成")
        val fresh = Stamp(2, a.id)
        val english = wordId("english", "Morning")
        val detail = WordDetail("english", listOf("morning"), true, false, 2, fresh)
        a.data = a.data.copy(format = 3, language = null, terms = a.data.terms + (english to "Morning"),
            details = mapOf(english to detail))
        val full = BackupPart.languages.keys
        val narrow = setOf(BackupPart.PersonalMandarin)
        a.sync(a.config.copy(parts = full))
        b.sync(b.config.copy(parts = narrow))
        assertEquals(a.data.terms - english + (b.word to "工作完成"), b.data.terms)
        val marker = mapOf(a.id to "3".repeat(64))
        val report = b.report.copy(dictionaries = marker).reconfigured(
            narrow + BackupPart.Dictionaries, full + BackupPart.Dictionaries)
        assertEquals(marker, report.dictionaries)
        assertTrue(report.receipts.isEmpty())
        b.report = b.report.reconfigured(narrow, full)
        b.sync(b.config.copy(parts = full))
        assertEquals(detail, b.data.details[english])
        val removed = Preferences().change(english, Choice.Delete, Stamp(3, b.id), "english")
        b.data = b.data.copy(ledger = b.data.ledger.copy(preferences = removed),
            terms = b.data.terms - english, details = emptyMap())
        b.report = b.report.reconfigured(full, narrow)
        b.sync(b.config.copy(parts = narrow))
        assertFalse(english in b.data.terms)
        b.report = b.report.reconfigured(narrow, full)
        b.sync(b.config.copy(parts = full))
        a.sync(a.config.copy(parts = full))
        assertFalse(english in b.data.terms)
        assertFalse(english in a.data.terms)
        assertEquals(2, a.data.ledger.receipts.size)
    }

    @Test fun twoDevicesExchangeEncryptedChangesRecoverMissingFilesAndRejectBadTransfers() = runBlocking {
        val a = Peer("phone","圆满成功")
        val b = Peer("tablet","工作完成")
        a.sync()
        val first = server.getValue(index)
        assertTrue(server.values.none { it.decodeToString().contains("圆满成功") })
        val local = b.data
        val wrong = runCatching { b.sync(b.config.copy(passphrase = "incorrect recovery key")) }.exceptionOrNull()
        assertTrue(wrong is BackupPasswordException)
        assertEquals(local, b.data)
        b.sync()
        a.sync()
        assertEquals(2, a.data.terms.size)
        assertEquals(a.data.ledger, b.data.ledger)
        assertEquals(a.data.terms, b.data.terms)
        val both = server.getValue(index)
        server[index] = first
        assertTrue(runCatching { a.sync() }.exceptionOrNull() is SyncConflict)
        server[index] = both
        val more = a.data.ledger.receipts + Receipt(Stamp(2,a.id),2,a.word)
        a.data = a.data.copy(ledger = Ledger(receipts = more))
        conflict = true
        assertTrue(runCatching { a.sync() }.exceptionOrNull() is SyncConflict)
        assertSame(both, server[index])
        conflict = false
        a.sync()
        b.sync()
        assertEquals(3, b.data.ledger.receipts.size)
        a.sync()
        val stable = revision
        a.sync()
        assertFalse(a.report.changed)
        assertEquals(stable, revision)
        server.remove("fuyao-" + a.report.receipts.getValue(a.id) + ".bin")
        a.sync()
        assertTrue(revision > stable)
        val item = server.getValue("fuyao-" + a.report.receipts.getValue(a.id) + ".bin")
        item[item.lastIndex] = (item.last().toInt() xor 1).toByte()
        val prior = b.data
        assertTrue(runCatching { b.sync() }.isFailure)
        assertEquals(prior, b.data)
    }
}
