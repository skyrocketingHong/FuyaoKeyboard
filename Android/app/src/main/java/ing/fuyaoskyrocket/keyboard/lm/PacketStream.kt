// SPDX-License-Identifier: LGPL-2.1-or-later
@file:OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)
package ing.fuyaoskyrocket.keyboard.lm

import ing.fuyaoskyrocket.keyboard.rime.backup.BackupProtection
import java.io.*
import java.security.DigestOutputStream
import java.security.MessageDigest
import java.util.concurrent.FutureTask
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.decodeFromStream
import kotlinx.serialization.json.encodeToStream

/** Keep the original JSON wire format and authenticated 1 MiB records. No plaintext spool. */
internal const val MAX_PACKET = 128 shl 20

private class Meter : OutputStream() {
    var bytes = 0
    override fun write(b: Int) = advance(1)
    override fun write(b: ByteArray, off: Int, len: Int) = advance(len)
    private fun advance(n: Int) {
        require(n <= MAX_PACKET - bytes) { "Learning packet exceeds transfer budget" }
        bytes += n
    }
}

internal fun PersonalBackup.contentHash(): String {
    val digest = MessageDigest.getInstance("SHA-256")
    DigestOutputStream(Meter(), digest).use { Json.encodeToStream(portable(),it) }
    return digest.digest().toHexString()
}

// Both directions are synchronous at the caller. Close the reader before waiting on a failed
// producer. In particular authentication failure must survive an EOF from the JSON parser.
private fun <T> pipe(write: (OutputStream) -> Unit, read: (InputStream) -> T): T {
    val input = PipedInputStream(64 * 1024)
    val output = PipedOutputStream(input)
    val writer = FutureTask { output.use(write) }
    Thread(writer, "Learning packet").start()
    val result = runCatching { input.use(read) }
    try {
        writer.get()
    } catch (failure: java.util.concurrent.ExecutionException) {
        val cause = failure.cause ?: failure
        if (cause is IOException && cause !is ing.fuyaoskyrocket.keyboard.rime.backup.BackupPasswordException)
            result.getOrThrow()
        throw cause
    }
    return result.getOrThrow()
}

internal fun PersonalBackup.protectTo(file: File, cipher: BackupProtection, purpose: String) {
    val packet = portable()
    val size = Meter().also { Json.encodeToStream(packet,it) }.bytes
    require(size > 0 && file.parentFile!!.usableSpace > size.toLong() + (1 shl 20))
    file.outputStream().buffered().use { target ->
        pipe({ Json.encodeToStream(packet,it) }) { cipher.encrypt(it,size,target,purpose) }
    }
}

internal fun readPacket(file: File, cipher: BackupProtection, purpose: String): PersonalBackup {
    require(file.length() in 1..BackupProtection.MAX_PACKET_ATTACHMENT.toLong())
    val packet = pipe({ cipher.decrypt(file,it,purpose,MAX_PACKET) }) {
        Json.decodeFromStream<PersonalBackup>(it)
    }
    return PersonalBackup.validate(packet)
}
