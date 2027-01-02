// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.data

import ing.fuyaoskyrocket.keyboard.lm.ImportedHistory
import ing.fuyaoskyrocket.keyboard.lm.Ledger
import ing.fuyaoskyrocket.keyboard.lm.PersonalBackup
import ing.fuyaoskyrocket.keyboard.lm.learningId
import ing.fuyaoskyrocket.keyboard.lm.protectTo
import ing.fuyaoskyrocket.keyboard.lm.readPacket
import ing.fuyaoskyrocket.keyboard.rime.backup.BackupProtection
import ing.fuyaoskyrocket.keyboard.nativeime.Dictionary
import ing.fuyaoskyrocket.keyboard.nativeime.DictionaryCompiler
import ing.fuyaoskyrocket.keyboard.nativeime.DictionaryLibrary
import ing.fuyaoskyrocket.keyboard.nativeime.Lexicon
import ing.fuyaoskyrocket.keyboard.nativeime.LexiconIndex
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class PortableArchiveTest {
    @get:Rule val temp = TemporaryFolder()

    @Test fun authenticatedCrossPackageArchiveAndInventory() {
        val archive = PortableArchive {}
        val source = temp.newFile().apply { writeText("private term") }
        val file = temp.newFile()
        assertThrows(IllegalArgumentException::class.java) { archive.add(BackupPart.Font, source, "../escape") }
        archive.add(BackupPart.Phrases, source, "phrases.json")
        archive.add(BackupPart.Font, source, "font")
        archive.snapshot(temp.newFolder(), BackupPart.entries.toSet())
        source.writeText("changed")
        val manifest = archive.manifest(BackupPart.entries.toSet(), "27.2", false)
        assertEquals(mapOf(BackupPart.Phrases to 1, BackupPart.Font to 1), manifest.counts)
        BackupProtection(false, false, true, "test passphrase".toCharArray()).use { protection ->
            archive.write(file, manifest, protection)
            assertTrue(PortableArchive.encrypted(file))
            assertFalse(file.readBytes().decodeToString().contains("private term"))
            val bad = temp.newFile().apply {
                writeBytes(file.readBytes().apply { this[lastIndex] = (last().toInt() xor 1).toByte() })
            }
            val staging = temp.newFolder()
            assertThrows(Exception::class.java) { archive.inspect(bad, staging, protection) }
            assertTrue(staging.list()!!.isEmpty())
            val inventory = archive.inspect(file, staging, protection)
            assertEquals(manifest, inventory.manifest)
            assertFalse(staging.resolve("Phrases").exists())
            assertTrue(inventory.contains(BackupPart.Font, "font"))
            inventory.extract(setOf(BackupPart.Phrases)) {}
            assertFalse(staging.resolve("Font").exists())
            assertFalse(staging.resolve("payload.zip").exists())
            assertEquals("private term", staging.resolve("Phrases/phrases.json").readText())
        }
    }

    @Test fun firstInstallRestoresValidatedCurrentAndPreviousIndexesWithoutPrivateSubscriptions() = runBlocking {
        val source = temp.newFolder()
        suspend fun compile(text: String): LexiconIndex {
            val compiler = DictionaryCompiler(temp.newFolder(),"pinyin")
            compiler.add(listOf("ce","shi"),text,900)
            val staged = temp.newFile()
            compiler.build(staged)
            val dictionary = Dictionary.open(staged,validate=true)
            val item = LexiconIndex(dictionary.fileChecksum,"a".repeat(64),"demo",dictionary.entries)
            staged.copyTo(source.resolve(item.fileName))
            return item
        }
        val book = Lexicon("b".repeat(64),"pinyin",compile("测试"),compile("侧室"),priority=2)
        val library = DictionaryLibrary(source)
        source.resolve("subscriptions.xml").writeText("private")
        BackupProtection(false,false,true,"test passphrase".toCharArray()).use { protection ->
            for (enabled in listOf(true,false)) {
                val manifest = listOf(book.copy(enabled=enabled))
                source.resolve(DictionaryLibrary.MANIFEST).writeText(Json.encodeToString(manifest))
                val archive = PortableArchive {}
                val file = temp.newFile()
                val parts = setOf(BackupPart.NativeBase)
                for (index in library.files()) archive.add(BackupPart.NativeBase,index)
                archive.snapshot(temp.newFolder(),parts,immutable=true)
                archive.write(file,archive.manifest(parts,"27.3",false),protection)
                val staging = temp.newFolder()
                val inventory = archive.inspect(file,staging,protection)
                assertFalse(inventory.hasSchema())
                assertEquals(enabled,inventory.hasInputSource(parts))
                assertFalse(inventory.hasInputSource(emptySet()))
                assertTrue(inventory.unsupported.isEmpty())
                assertFalse(inventory.contains(BackupPart.NativeBase,"subscriptions.xml"))
                inventory.extract(parts) {}
                val folder = BackupPart.NativeBase.directory(staging)
                val restored = DictionaryLibrary(folder)
                restored.validateBackup()
                assertEquals(manifest,restored.list())
                assertEquals(enabled,restored.available("pinyin"))
                assertTrue(folder.resolve(book.previous!!.fileName).delete())
                assertTrue(runCatching { restored.validateBackup() }.isFailure)
            }
        }
    }

    @Test fun obsoleteDictionariesDoNotBlockOtherSectionsOrCountAsInputSources() {
        val archive = PortableArchive {}
        val file = temp.newFile()
        val parts = setOf(BackupPart.NativeBase,BackupPart.Dynamic,BackupPart.PersonalMandarin)
        val fixture = temp.newFile().apply { writeText("fixture") }
        archive.add(BackupPart.NativeBase,fixture,"native-base.fydict")
        archive.add(BackupPart.Dynamic,fixture,"active")
        archive.add(BackupPart.PersonalMandarin,fixture,"data")
        BackupProtection(false,false,true,"test passphrase".toCharArray()).use { protection ->
            archive.write(file,archive.manifest(parts,"27.3",false),protection)
            val staging = temp.newFolder()
            val inventory = archive.inspect(file,staging,protection)
            assertFalse(inventory.hasInputSource(parts))
            assertEquals(setOf(BackupPart.NativeBase,BackupPart.Dynamic),inventory.unsupported)
            assertThrows(IllegalArgumentException::class.java) { inventory.extract(parts) {} }
            val selected = parts - inventory.unsupported
            inventory.extract(selected) {}
            assertEquals("fixture",BackupPart.PersonalMandarin.directory(staging).resolve("data").readText())
            assertFalse(BackupPart.NativeBase.directory(staging).exists())
            assertFalse(BackupPart.Dynamic.directory(staging).exists())
            val report = RestoreReport.portable(inventory.manifest,selected,inventory.unsupported,true,false)
            assertEquals(selected,report.restored)
            assertEquals(inventory.unsupported,report.skipped)
            assertTrue(report.attention.isEmpty())
        }
    }

    @Test fun legacyImportsCanBeSelectedAlongsideTheMandarinPacket() {
        val legacy = BackupPart.Imported
        val mandarin = BackupPart.PersonalMandarin
        val text = "测试"
        val id = learningId(text)
        val words = PersonalBackup(3,Ledger(),mapOf(id to text),emptyList())
        val bytes = ByteArrayOutputStream().apply {
            DataOutputStream(this).use { output ->
                output.writeInt(1)
                output.writeUTF(text)
                output.writeInt(12)
                output.writeUTF(learningId("native:pinyin:ceshi"))
                output.writeUTF("")
                output.writeUTF(learningId("native:t9:23744"))
            }
        }.toByteArray()
        BackupProtection(false, false, true, "test passphrase".toCharArray()).use { key ->
            val payload = temp.newFile()
            payload.outputStream().use { key.encrypt(bytes.inputStream(),bytes.size,it,legacy.name) }
            val archive = PortableArchive {}
            val file = temp.newFile()
            val parts = setOf(legacy,mandarin)
            val packet = temp.newFile()
            words.protectTo(packet,key,mandarin.name)
            archive.add(legacy,payload,"data")
            archive.add(mandarin,packet,"data")
            archive.write(file,archive.manifest(parts,"27.3",false),key)
            val work = temp.newFolder()
            val inventory = archive.inspect(file,work,key)
            inventory.extract(parts) {}
            val restored = readPacket(mandarin.directory(work).resolve("data"),key,mandarin.name)
            checkPersonalPart(mandarin,restored)
            assertEquals(words,restored)
            val plain = ByteArrayOutputStream()
            key.decrypt(legacy.directory(work).resolve("data"),plain,legacy.name,BackupProtection.MAX_LEARNING)
            val entry = ImportedHistory.decode(plain.toByteArray()).entries.single()
            assertEquals(id, entry.id)
            assertEquals(12, entry.frequency)
            assertTrue(entry.readings.isEmpty())
            val corrupt = PortableArchive {}
            corrupt.add(legacy,payload,"other")
            corrupt.write(file,corrupt.manifest(setOf(legacy),"27.3",false),key)
            assertThrows(IllegalArgumentException::class.java) { corrupt.inspect(file,temp.newFolder(),key) }
        }
    }

    @Test fun failureAndInterruptedPublicationRecoverWholeDirectories() {
        val root = temp.newFolder().canonicalFile
        val target = root.resolve("target").apply { mkdir(); resolve("old").writeText("old") }
        val fresh = root.resolve("fresh")
        val source = temp.newFolder().apply { resolve("new").writeText("new") }
        val tx = RestoreTransaction(root)
        tx.put(target, source)
        tx.put(fresh, source)
        assertThrows(IllegalStateException::class.java) { tx.apply({ false }) { error("failed") } }
        assertTrue(target.resolve("old").isFile)
        assertFalse(fresh.exists())
        tx.apply({ false }) {}
        assertTrue(target.resolve("new").isFile)
        assertTrue(fresh.resolve("new").isFile)
        assertFalse(target.resolve("old").exists())
    }
}
