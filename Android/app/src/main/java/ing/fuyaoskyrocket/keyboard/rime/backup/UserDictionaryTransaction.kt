/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 FuyaoKeyboard Contributors
 */
package ing.fuyaoskyrocket.keyboard.rime.backup

import ing.fuyaoskyrocket.keyboard.lm.LocalLearning
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.security.DigestInputStream
import java.security.MessageDigest
import java.util.UUID
import kotlin.io.path.ExperimentalPathApi
import kotlin.io.path.deleteRecursively

/** The caller holds the Rime maintenance lock and has released all sessions. */
@OptIn(ExperimentalPathApi::class)
object UserDictionaryTransaction {
    private const val FORMAT = 2
    private const val JOURNAL = "pending"
    private const val MAX_DATABASES = 4096
    private val databaseName = Regex("""[\p{L}\p{N}_][\p{L}\p{N}_.-]*\.userdb""")

    @Synchronized
    fun merge(
        rimeDir: File, workspace: File, snapshots: List<File>,
        mergeLearning: ((String) -> Unit)? = null,
        committed: (String) -> Boolean = { LocalLearning.committed(it) },
        restore: (File) -> Boolean
    ) {
        require(snapshots.isNotEmpty())
        val databases = snapshots.map { file ->
            require(file.name.endsWith(".userdb.txt") && Files.isRegularFile(file.toPath(), NOFOLLOW_LINKS))
            file.name.removeSuffix(".txt").also(::checkName)
        }.distinct()
        require(databases.size <= MAX_DATABASES)
        val root = directory(rimeDir.toPath())
        val work = directory(Files.createDirectories(workspace.toPath()))
        require(!work.startsWith(root) && !root.startsWith(work))
        recover(rimeDir, workspace, committed)

        val transaction = if (mergeLearning == null) "" else UUID.randomUUID().toString()
        val journal = work.resolve(JOURNAL)
        val temporary = work.resolve("preparing")
        val backup = work.resolve("original")
        backup.deleteRecursively()
        Files.createDirectory(backup)
        Files.deleteIfExists(temporary)
        try {
            FileOutputStream(temporary.toFile()).use { stream ->
                val output = DataOutputStream(stream)
                output.writeInt(FORMAT)
                output.writeUTF(root.toString())
                output.writeUTF(transaction)
                output.writeInt(databases.size)
                for (name in databases) {
                    output.writeUTF(name)
                    val database = root.resolve(name)
                    val exists = !Files.notExists(database, NOFOLLOW_LINKS)
                    output.writeBoolean(exists)
                    if (exists) output.write(copyDatabase(database, backup.resolve(name)))
                }
                output.flush()
                stream.fd.sync()
            }
            Files.move(temporary, journal, ATOMIC_MOVE)
            for (snapshot in snapshots) {
                if (!restore(snapshot)) throw IOException("Rime rejected a user dictionary snapshot")
            }
            // With learning data, the SQLite transaction records the commit
            // decision atomically with the merged state. Dictionary-only
            // restores retain their original journal deletion commit point.
            mergeLearning?.invoke(transaction)
            Files.delete(journal)
        } catch (failure: Throwable) {
            try {
                recover(rimeDir, workspace, committed)
                if (transaction.isNotEmpty() && committed(transaction)) return
            } catch (recovery: Exception) {
                failure.addSuppressed(recovery)
            }
            throw failure
        } finally {
            if (Files.notExists(journal, NOFOLLOW_LINKS)) {
                runCatching { backup.deleteRecursively() }
                runCatching { Files.deleteIfExists(temporary) }
            }
        }
    }

    @Synchronized
    fun recover(
        rimeDir: File, workspace: File,
        committed: (String) -> Boolean = { LocalLearning.committed(it) }
    ) {
        if (Files.notExists(workspace.toPath(), NOFOLLOW_LINKS)) return
        val work = directory(workspace.toPath())
        val journal = work.resolve(JOURNAL)
        if (Files.notExists(journal, NOFOLLOW_LINKS)) return
        val root = directory(rimeDir.toPath())
        val backup = directory(work.resolve("original"))
        if (!Files.isRegularFile(journal, NOFOLLOW_LINKS)) throw IOException("Invalid restore journal")
        val databases = linkedMapOf<String, Boolean>()
        Files.newInputStream(journal, NOFOLLOW_LINKS).use { stream ->
            val input = DataInputStream(stream)
            val format = input.readInt()
            if (format !in 1..FORMAT || input.readUTF() != root.toString()) {
                throw IOException("Restore journal does not match the Rime directory")
            }
            val transaction = if (format == 1) "" else input.readUTF()
            if (transaction.isNotEmpty() && committed(transaction)) {
                Files.delete(journal)
                runCatching { backup.deleteRecursively() }
                return
            }
            val count = input.readInt()
            if (count !in 1..MAX_DATABASES) throw IOException("Invalid dictionary count")
            repeat(count) {
                val name = input.readUTF().also(::checkName)
                val existed = when (input.readUnsignedByte()) {
                    0 -> false
                    1 -> true
                    else -> throw IOException("Invalid dictionary state")
                }
                if (databases.put(name, existed) != null) throw IOException("Duplicate dictionary")
                if (existed) {
                    val expected = ByteArray(32).also(input::readFully)
                    if (!expected.contentEquals(copyDatabase(backup.resolve(name), null))) {
                        throw IOException("The original dictionary backup is damaged")
                    }
                }
            }
            if (input.read() != -1) throw IOException("Invalid restore journal")
        }
        // Validate every backup before replacing any live database. The originals stay intact
        // until all copies have completed, including when the two roots use different volumes.
        for ((name, existed) in databases) {
            val database = root.resolve(name)
            database.deleteRecursively()
            if (existed) copyDatabase(backup.resolve(name), database)
        }
        Files.delete(journal)
        runCatching { backup.deleteRecursively() }
    }

    private fun directory(path: Path): Path {
        if (!Files.isDirectory(path, NOFOLLOW_LINKS)) throw IOException("Expected a dictionary directory")
        return path.toRealPath()
    }

    private fun checkName(name: String) {
        if (!databaseName.matches(name) || ".." in name) throw IOException("Invalid user dictionary name")
    }

    /** A LevelDB database consists of ordinary files in a single directory. */
    private fun copyDatabase(source: Path, target: Path?): ByteArray {
        val database = directory(source)
        val digest = MessageDigest.getInstance("SHA-256")
        if (target != null) Files.createDirectory(target)
        Files.newDirectoryStream(database).use { files ->
            for (file in files.sortedBy { it.fileName.toString() }) {
                if (!Files.isRegularFile(file, NOFOLLOW_LINKS)) throw IOException("Unexpected database entry")
                digest.update(file.fileName.toString().toByteArray())
                digest.update(0.toByte())
                digest.update(Files.size(file).toString().toByteArray())
                digest.update(0.toByte())
                DigestInputStream(Files.newInputStream(file, NOFOLLOW_LINKS), digest).use { input ->
                    if (target == null) {
                        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                        while (input.read(buffer) != -1) { /* verify the complete file */ }
                    } else {
                        FileOutputStream(target.resolve(file.fileName).toFile()).use { output ->
                            input.copyTo(output)
                            output.fd.sync()
                        }
                    }
                }
            }
        }
        return digest.digest()
    }
}
