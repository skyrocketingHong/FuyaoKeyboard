// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.lm

import ing.fuyaoskyrocket.keyboard.input.voice.digest
import ing.fuyaoskyrocket.keyboard.input.voice.publish
import ing.fuyaoskyrocket.keyboard.input.voice.sha256
import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption
import java.security.KeyFactory
import java.security.Signature
import java.security.interfaces.RSAPublicKey
import java.security.spec.X509EncodedKeySpec
import java.util.zip.ZipFile
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** Model-independent read-only resource snapshots. Callers serialize changes under the text-model lock. */
internal class KnowledgeStore(private val folder: File, private val trusted: String = PUBLISHER) {
    data class Snapshot(val lexicon: KnowledgeLexicon, val rollback: Boolean)

    @Serializable
    private data class Manifest(val format: Int, val language: String, val version: Int,
                                val bytes: Int, val sha256: String, val entries: Int)
    @Serializable
    private data class Receipt(val active: String, val previous: String?, val version: Int, val highest: Int)
    private val json = Json { ignoreUnknownKeys = true }
    private val pointer = folder.resolve("active.json")

    private fun receipt(): Receipt? {
        if (!pointer.exists()) return null
        require(Files.isRegularFile(pointer.toPath(), LinkOption.NOFOLLOW_LINKS) && pointer.length() in 1..1024)
        return json.decodeFromString<Receipt>(pointer.readText()).also {
            require(it.active.matches(name) && it.previous?.matches(name) != false && it.active != it.previous &&
                it.version > 0 && it.highest >= it.version)
        }
    }

    /** Only the two published versions belong to a portable backup. Never copy temporary files. */
    fun files(): List<File> {
        val record = receipt() ?: return emptyList()
        return listOf(pointer) + listOfNotNull(record.active, record.previous).flatMap { id ->
            val directory = folder.resolve(id)
            require(Files.isDirectory(directory.toPath(), LinkOption.NOFOLLOW_LINKS))
            limits.keys.map(directory::resolve)
        }
    }

    suspend fun checkArchive(installed: KnowledgeStore? = null) {
        val record = requireNotNull(receipt())
        val expected = files().toSet()
        require(folder.walkTopDown().filter { it.isFile }.toSet() == expected)
        val current = verify(record.active)
        val prior = record.previous?.let { verify(it).version } ?: 0
        require(record.version == current.version && record.highest == maxOf(prior, current.version))
        require(record.highest >= (installed?.receipt()?.highest ?: 0))
    }

    private suspend fun verify(id: String): KnowledgeLexicon {
        val directory = folder.resolve(id)
        require(Files.isDirectory(directory.toPath(), LinkOption.NOFOLLOW_LINKS))
        for ((part, limit) in limits) {
            val file = directory.resolve(part)
            require(Files.isRegularFile(file.toPath(), LinkOption.NOFOLLOW_LINKS) && file.length() in 1..limit.toLong())
        }
        val der = directory.resolve("publisher.der").readBytes()
        require(der.sha256() == trusted)
        val key = KeyFactory.getInstance("RSA").generatePublic(X509EncodedKeySpec(der)) as RSAPublicKey
        require(key.modulus.bitLength() >= 2048)
        val message = directory.resolve("manifest.json").readBytes()
        val verifier = Signature.getInstance("SHA256withRSA")
        verifier.initVerify(key)
        verifier.update(message)
        require(verifier.verify(directory.resolve("manifest.sig").readBytes()))
        val manifest = json.decodeFromString<Manifest>(message.decodeToString(throwOnInvalidSequence = true))
        val binary = directory.resolve("lexicon.bin")
        require(manifest.format == 2 && manifest.language == "zh-Hans" &&
            manifest.bytes.toLong() == binary.length() && binary.digest() == manifest.sha256)
        return KnowledgeLexicon.open(binary).also {
            require(it.version == manifest.version && it.count == manifest.entries)
        }
    }

    suspend fun load(): Snapshot? {
        val record = receipt() ?: return null
        val data = verify(record.active)
        require(record.version == data.version)
        return Snapshot(data, record.previous != null)
    }

    private fun publish(next: Receipt) {
        val temp = File.createTempFile("active-", ".tmp", folder)
        try {
            temp.writeText(json.encodeToString(next))
            temp.publish(pointer)
        } finally {
            temp.delete()
        }
    }

    suspend fun install(archive: File): Snapshot {
        require(archive.length() in 1..(5L shl 20))
        folder.mkdirs()
        val old = receipt()
        val dir = Files.createTempDirectory(folder.toPath(), "knowledge-").toFile()
        var published = false
        val lexicon: KnowledgeLexicon
        try {
            ZipFile(archive).use { zip ->
                require(zip.size() == limits.size && zip.entries().asSequence().map { it.name }.toSet() == limits.keys)
                for ((part, limit) in limits) {
                    val e = zip.getEntry(part)
                    require(e.size in 1..limit.toLong())
                    zip.getInputStream(e).use { it.copyBounded(dir.resolve(part), limit) }
                }
            }
            lexicon = verify(dir.name)
            require(lexicon.version > (old?.highest ?: 0))
            publish(Receipt(dir.name, old?.active, lexicon.version, lexicon.version))
            published = true
        } finally {
            if (!published) dir.deleteRecursively()
        }
        folder.listFiles()?.filter { it.name.matches(name) && it.name != dir.name && it.name != old?.active &&
            Files.isDirectory(it.toPath(), LinkOption.NOFOLLOW_LINKS) }?.forEach { it.deleteRecursively() }
        return Snapshot(lexicon, old != null)
    }

    suspend fun rollback(): Snapshot {
        val old = checkNotNull(receipt())
        val target = checkNotNull(old.previous)
        val lexicon = verify(target)
        require(lexicon.version <= old.highest)
        publish(Receipt(target, old.active, lexicon.version, old.highest))
        return Snapshot(lexicon, true)
    }

    companion object {
        private const val PUBLISHER = "7afc430af8894b40c862d20c4dc3cc66d60d8f447813235d2be8d15f72235690"
        private val name = Regex("knowledge-[0-9]+")
        private val limits = mapOf("manifest.json" to 65536, "publisher.der" to 1024, "manifest.sig" to 1024,
            "lexicon.bin" to KnowledgeLexicon.LIMIT)
    }
}
