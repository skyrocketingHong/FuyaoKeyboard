// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.lm

import ing.fuyaoskyrocket.keyboard.input.voice.digest
import ing.fuyaoskyrocket.keyboard.input.voice.publish
import java.io.File
import java.security.KeyFactory
import java.security.Signature
import java.security.spec.X509EncodedKeySpec
import java.util.zip.ZipFile
import kotlinx.serialization.json.*

/** A small signed overlay, separate from the Rime home and from immutable neural token IDs. */
internal class TermUpdates(private val folder: File, private val vocabulary: String) {
    private val base = folder.resolve("terms.zip")
    private val pointer = folder.resolve("overlay")
    private val files = if (pointer.isFile) pointer.readLines().map {
        require(it.matches(Regex("terms-[a-f0-9]{64}\\.zip|terms\\.zip")))
        folder.resolve(it)
    } else listOf(base)
    private val publicKey = ZipFile(base).use { read(it,"publisher.der",1024) }
    val current = load(files.first())
    val previous get() = files.size == 2

    data class Lexicon(val version: Int, val entries: Map<String,Map<String,Int>>)

    private fun read(archive: ZipFile, name: String, max: Int): ByteArray {
        val entry = archive.entries().asSequence().single { it.name == name }
        require(entry.size in 1..max.toLong())
        return archive.getInputStream(entry).use { stream ->
            stream.readNBytes(max+1).also { require(it.size.toLong() == entry.size) }
        }
    }

    private fun load(file: File): Lexicon = ZipFile(file).use { archive ->
        require(file.length() in 1..4194304L && archive.size() == 3)
        val payload = read(archive,"overlay.json",3*1024*1024)
        require(read(archive,"publisher.der",1024).contentEquals(publicKey))
        val key = KeyFactory.getInstance("RSA").generatePublic(X509EncodedKeySpec(publicKey))
        val verify = Signature.getInstance("SHA256withRSA")
        verify.initVerify(key)
        verify.update(payload)
        require(verify.verify(read(archive,"overlay.sig",1024)))
        val meta = Json.parseToJsonElement(payload.decodeToString(throwOnInvalidSequence=true)).jsonObject
        require(meta.getValue("language").jsonPrimitive.content=="zh-Hans" &&
            meta.getValue("vocabulary").jsonPrimitive.content==vocabulary)
        val version = meta.getValue("version").jsonPrimitive.int
        val rows = meta.getValue("terms").jsonArray
        require(version>0 && rows.size in 1..20000)
        val alphabet = Regex("[a-z]{2,80}")
        val term = Regex("[一-鿿a-zA-Z]{1,32}")
        val entries=mutableMapOf<String,MutableMap<String,Int>>()
        for (row in rows) {
            val terms=row.jsonArray
            require(terms.size==4 && terms[0].jsonPrimitive.content in setOf("domain","mixed","supplement","trending"))
            val code=terms[1].jsonPrimitive.content
            val word=terms[2].jsonPrimitive.content
            val count=terms[3].jsonPrimitive.int
            require(code.matches(alphabet) && word.matches(term) &&
                count in 1..1000000)
            val group=entries.getOrPut(code){ mutableMapOf() }
            require(group.size<64 && group.put(word,count)==null)
        }
        Lexicon(version,entries)
    }

    suspend fun apply(update: File?) {
        val next=if (update==null) {
            require(previous)
            load(files[1])
            files.reversed()
        } else {
            require(load(update).version > current.version)
            val hash = update.digest()
            val file = folder.resolve("terms-$hash.zip")
            val stage = File.createTempFile("incoming-", ".tmp", folder)
            try {
                update.copyTo(stage,overwrite=true)
                require(stage.digest()==hash)
                stage.publish(file)
            } finally { stage.delete() }
            listOf(file, files.first())
        }
        folder.resolve("overlay.next").apply { writeText(next.joinToString("\n"){it.name}) }.publish(pointer)
        folder.listFiles()?.filter { it.name.startsWith("terms-") && it !in next }?.forEach { it.delete() }
    }
}
