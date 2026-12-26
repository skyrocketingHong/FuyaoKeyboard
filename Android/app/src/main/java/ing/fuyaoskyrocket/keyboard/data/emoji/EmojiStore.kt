// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.data.emoji

import ing.fuyaoskyrocket.keyboard.rime.update.HttpDownloader
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.StandardCopyOption
import java.security.MessageDigest

@Serializable
internal data class EmojiReceipt(val revision: EmojiRevision, val sha256: String) {
    init { require(sha256.matches(Regex("[0-9a-f]{64}"))) }
}

internal data class InstalledEmoji(val file: File, val receipt: EmojiReceipt) {
    val revision get() = receipt.revision
    suspend fun verified() = file.matches(revision.bytes) && file.receipt(revision) == receipt
}

private fun File.matches(bytes: Long) =
    Files.isRegularFile(toPath(), LinkOption.NOFOLLOW_LINKS) && length() == bytes

// GitHub identifies ordinary files by Git blob ID, Git LFS and release assets by SHA-256.
// Keep a SHA-256 receipt locally for every format, including the parsed Unicode list.
private suspend fun File.receipt(revision: EmojiRevision): EmojiReceipt? {
    val context = currentCoroutineContext()
    val hash = MessageDigest.getInstance("SHA-256")
    val blob = if (revision.digest.length == 40) MessageDigest.getInstance("SHA-1").apply {
        update("blob ${revision.bytes}\u0000".encodeToByteArray())
    } else null
    forEachBlock(128 * 1024) { block, count ->
        context.ensureActive()
        hash.update(block, 0, count)
        blob?.update(block, 0, count)
    }
    val sha = hash.digest().toHexString()
    if ((blob?.digest()?.toHexString() ?: sha) != revision.digest) return null
    return EmojiReceipt(revision, sha)
}

internal class InsufficientEmojiSpace : Exception()

/** The atomic receipt selects one immutable file. A failed update cannot invalidate the old one. */
internal class EmojiStore(private val root: File, val source: EmojiResource) {
    private val dir = root.resolve("emoji-resources/${source.id}")
    private val staging = dir.resolve("download")
    private val current = dir.resolve("current.json")
    private val legacy = when (source) {
        EmojiResource.Google3D -> root.resolve("emoji-fonts/Noto-3D-128.ttf")
        EmojiResource.AppleColor -> root.resolve("emoji-fonts/AppleColorEmoji-Linux.ttf")
        EmojiResource.Unicode -> root.resolve("emoji-test.txt")
        EmojiResource.Monochrome -> null
    }

    private fun active(receipt: EmojiReceipt) = InstalledEmoji(dir.resolve(receipt.sha256), receipt)

    fun installed(): InstalledEmoji? {
        staging.deleteRecursively()
        if (current.isFile) {
            require(current.length() in 1..2048)
            val item = active(Json.decodeFromString<EmojiReceipt>(current.readText()))
            check(item.file.matches(item.revision.bytes))
            cleanup(item.file)
            return item
        }
        val file = legacy?.takeIf { it.isFile } ?: return null
        // Old installations have no receipt. These digests are used only for local migration.
        val revision = when (source) {
            EmojiResource.Google3D -> EmojiRevision("legacy", 147882884L,
                "6f4312a7c02d0c9de88095ee65e320ffe9316d2d8d56e4c515e7181fca5ed439")
            EmojiResource.AppleColor -> EmojiRevision("legacy", 115969256L,
                "e37c7af6265ac4a0af6d57bc65e86109a776d9966e8343334557f63da482516f")
            EmojiResource.Unicode -> {
                val bytes = file.inputStream().use { EmojiCatalog.readBounded(it) }
                val catalog = EmojiCatalog.parse(bytes, EmojiUpdates.groups)
                EmojiRevision(catalog.version, bytes.size.toLong(), MessageDigest.getInstance("SHA-256").digest(bytes).toHexString())
            }
            else -> return null
        }
        return InstalledEmoji(file, EmojiReceipt(revision, revision.digest)).takeIf { file.matches(revision.bytes) }
    }

    suspend fun install(
        update: EmojiUpdate, progress: (Int) -> Unit, validate: (File) -> Unit
    ): InstalledEmoji {
        require(update.source == source)
        val revision = update.revision
        Files.createDirectories(staging.toPath())
        try {
            if (dir.usableSpace < revision.bytes) throw InsufficientEmojiSpace()
            val temp = if (source == EmojiResource.Unicode) {
                staging.resolve("emoji-test.txt").apply { writeBytes(checkNotNull(update.catalogBytes)) }
            } else HttpDownloader.download(update.url, staging) { read, total ->
                check(read <= revision.bytes && (total == -1L || total == revision.bytes))
                progress((read * 100 / revision.bytes).toInt())
            }
            progress(100)
            check(temp.matches(revision.bytes))
            val receipt = checkNotNull(temp.receipt(revision))
            validate(temp)
            val next = active(receipt)
            val pending = staging.resolve("next.json")
            pending.writeText(Json.encodeToString(receipt))
            currentCoroutineContext().ensureActive()
            temp.publish(next.file)
            pending.publish(current)
            cleanup(next.file)
            return next
        } finally {
            staging.deleteRecursively()
        }
    }

    private fun cleanup(keep: File) {
        legacy?.delete()
        dir.listFiles()?.filter { it.isFile && it != keep && it != current }?.forEach { it.delete() }
    }

    fun delete() {
        legacy?.let { Files.deleteIfExists(it.toPath()) }
        Files.deleteIfExists(current.toPath())
        dir.deleteRecursively()
    }

    private fun File.publish(target: File) {
        Files.move(toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
    }
}
