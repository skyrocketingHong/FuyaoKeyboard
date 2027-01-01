// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.rime.backup

import ing.fuyaoskyrocket.keyboard.lm.MAX_PACKET
import ing.fuyaoskyrocket.keyboard.rime.update.ZipCentralDirectory
import ing.fuyaoskyrocket.keyboard.rime.update.copyEntry
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.security.SecureRandom
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

internal class BackupPasswordException : IOException("Check the backup mode, password and archive integrity")

/** Passwords are transient. A normal ZIP exposes Rime files, never unprotected learning data. */
internal class BackupProtection(
    val learning: Boolean,
    val history: Boolean,
    private val full: Boolean,
    private val password: CharArray
) : AutoCloseable {
    init {
        require(!history || learning)
        if (learning || full) require(password.size in 12..256 && password.any { !it.isWhitespace() })
    }

    override fun close() = password.fill('\u0000')

    fun write(device: File, destination: File, staging: File, personal: ByteArray?) {
        val attachment = personal?.let {
            require(it.size in 1..MAX_LEARNING)
            staging.resolve(LEARNING).apply {
                outputStream().use { out ->
                    encrypt(it.inputStream(), it.size, out, LEARNING)
                }
            }
        }
        writeArchive(device,destination,staging,attachment)
    }

    fun writeArchive(device: File, destination: File, staging: File, attachment: File?, liveRoot: File? = null) {
        require(attachment == null || learning)
        val plain = staging.resolve("return.zip")
        RimeSyncArchive.write(device, plain, attachment, liveRoot)
        val result = if (full) {
            staging.resolve("protected.zip").apply {
                ZipOutputStream(outputStream().buffered()).use { zip ->
                    zip.setLevel(0)
                    zip.putNextEntry(ZipEntry(WRAPPED))
                    plain.inputStream().use { input ->
                        encrypt(input, plain.length().toInt(), zip, WRAPPED)
                    }
                    zip.closeEntry()
                }
            }
        } else plain
        require(result.length() <= MAX_ARCHIVE)
        Files.move(result.toPath(), destination.toPath(), ATOMIC_MOVE)
    }

    fun read(archive: File, staging: File): Pair<List<File>, ByteArray?> {
        return readArchive(archive,staging) { attachment ->
            require(attachment.length() <= MAX_ATTACHMENT)
            val sink = object : ByteArrayOutputStream(attachment.length().toInt()) {
                fun clear() = buf.fill(0)
            }
            try {
                decrypt(attachment, sink, LEARNING, MAX_LEARNING)
                sink.toByteArray()
            } finally { sink.clear() }
        }
    }

    fun <T> readArchive(archive: File, staging: File, skipLegacy: Boolean = false, decode: (File) -> T): Pair<List<File>, T?> {
        require(archive.length() <= MAX_ARCHIVE)
        val entries = ZipCentralDirectory.read(archive).entries
        val wrapper = entries.singleOrNull { it.name == WRAPPED }
        if ((wrapper != null) != full) throw BackupPasswordException()
        val plain = if (wrapper == null) archive else {
            require(entries.size == 1 && !wrapper.isEncrypted && !wrapper.isSymlink &&
                wrapper.size in 1..MAX_ARCHIVE && !wrapper.isDirectory &&
                wrapper.unixMode and 0xf000 in setOf(0, 0x8000))
            val payload = staging.resolve("payload")
            ZipFile(archive).use { zip -> payload.outputStream().use { zip.copyEntry(wrapper, it) } }
            staging.resolve("decrypted.zip").apply {
                outputStream().use { decrypt(payload, it, WRAPPED, MAX_ARCHIVE.toInt()) }
            }
        }
        val snapshots = Files.createDirectory(staging.resolve("snapshots").toPath()).toFile()
        var personal: T? = null
        val readLegacy: ((File) -> Unit)? = if (skipLegacy) null else { attachment ->
            if (!learning) throw BackupPasswordException()
            personal = decode(attachment)
        }
        val dictionaries = RimeSyncArchive.extract(plain, snapshots, readLegacy)
        return dictionaries to personal
    }

    private fun key(salt: ByteArray): SecretKeySpec {
        val spec = PBEKeySpec(password, salt, 600_000, 256)
        return try {
            val bytes = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
            try {
                SecretKeySpec(bytes, "AES")
            } finally {
                bytes.fill(0)
            }
        } finally {
            spec.clearPassword()
        }
    }

    // v1: big-endian length, random 16-byte salt and 8-byte nonce prefix. Each
    // AES-GCM record authenticates its purpose, total size and ordinal. Bounded
    // records avoid providers buffering an entire 256 MiB backup before doFinal.
    private fun records(
        input: DataInputStream, output: OutputStream, size: Int, salt: ByteArray,
        prefix: ByteArray, purpose: String, mode: Int, progress: (Long, Long) -> Unit
    ) {
        val key = key(salt)
        val buffer = ByteArray(BLOCK + TAG)
        try {
            var remaining = size.toUInt().toLong()
            var index = 0
            while (remaining > 0) {
                val length = minOf(remaining, BLOCK.toLong()).toInt()
                val count = if (mode == Cipher.ENCRYPT_MODE) length else length + TAG
                input.readFully(buffer, 0, count)
                val iv = ByteBuffer.allocate(12).put(prefix).putInt(index).array()
                val cipher = Cipher.getInstance("AES/GCM/NoPadding")
                cipher.init(mode, key, GCMParameterSpec(TAG * 8, iv))
                cipher.updateAAD(purpose.toByteArray())
                cipher.updateAAD(ByteBuffer.allocate(8).putInt(size).putInt(index).array())
                val block = cipher.doFinal(buffer, 0, count)
                try {
                    output.write(block)
                } finally {
                    block.fill(0)
                }
                remaining -= length
                progress(size.toUInt().toLong() - remaining, size.toUInt().toLong())
                index++
            }
            require(input.read() == -1)
        } finally {
            buffer.fill(0)
        }
    }

    internal fun encrypt(input: InputStream, size: Int, output: OutputStream, purpose: String,
                         progress: (Long, Long) -> Unit = { _, _ -> }) {
        require(size != 0 && password.size in 12..256)
        val random = SecureRandom()
        val salt = ByteArray(16).also(random::nextBytes)
        val prefix = ByteArray(8).also(random::nextBytes)
        DataOutputStream(output).apply {
            writeInt(size)
            write(salt)
            write(prefix)
        }
        records(DataInputStream(input), output, size, salt, prefix, purpose, Cipher.ENCRYPT_MODE, progress)
    }

    internal fun decrypt(file: File, output: OutputStream, purpose: String, limit: Int,
                         header: ByteArray = byteArrayOf(), progress: (Long, Long) -> Unit = { _, _ -> }) {
        try {
            DataInputStream(file.inputStream()).use { input ->
                require(input.readNBytes(header.size).contentEquals(header))
                val size = input.readInt()
                val length = size.toUInt().toLong()
                require(length in 1..limit.toUInt().toLong() && file.length() == header.size + 28L + length + ((length + BLOCK - 1) / BLOCK) * TAG)
                val salt = ByteArray(16).also(input::readFully)
                val prefix = ByteArray(8).also(input::readFully)
                records(input, output, size, salt, prefix, purpose, Cipher.DECRYPT_MODE, progress)
            }
        } catch (_: java.security.GeneralSecurityException) {
            throw BackupPasswordException()
        }
    }

    companion object {
        const val LEARNING = "keyboard-learning-v1.bin"
        private const val WRAPPED = "keyboard-backup-v1.bin"
        const val MAX_ARCHIVE = 256L shl 20
        const val MAX_LEARNING = 32 shl 20
        private const val BLOCK = 1 shl 20
        private const val TAG = 16
        const val MAX_PACKET_ATTACHMENT = MAX_PACKET + 28 + (MAX_PACKET / BLOCK) * TAG
        const val MAX_ATTACHMENT = MAX_LEARNING + 28 + (MAX_LEARNING / BLOCK) * TAG
    }
}
