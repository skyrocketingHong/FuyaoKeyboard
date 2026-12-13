// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.data.emoji

import androidx.annotation.StringRes
import ing.fuyaoskyrocket.keyboard.R
import ing.fuyaoskyrocket.keyboard.rime.update.HttpDownloader
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.StandardCopyOption
import java.security.MessageDigest

/** One pinned, full font per style. No search string, code point or editor data enters the URL. */
internal enum class EmojiFont(val id: String, @StringRes val label: Int, val asset: EmojiFontAsset? = null) {
    System("system", R.string.system_default),
    Monochrome("monochrome", R.string.emoji_mono),
    Google3D("google_3d", R.string.emoji_google_3d, EmojiFontAsset(
        "https://media.githubusercontent.com/media/googlefonts/noto-emoji/e20cbc2bbec1926686be9f9bee7d1d2cfa1fea0e/3D/fonts/Noto-3D-128.ttf",
        147882884L, "6f4312a7c02d0c9de88095ee65e320ffe9316d2d8d56e4c515e7181fca5ed439"
    )),
    AppleColor("apple_color", R.string.emoji_apple_color, EmojiFontAsset(
        "https://github.com/samuelngs/apple-emoji-ttf/releases/download/macos-26-20260722-484daf4e/AppleColorEmoji-Linux.ttf",
        115969256L, "e37c7af6265ac4a0af6d57bc65e86109a776d9966e8343334557f63da482516f"
    ));

    // Only the bundled monochrome face lacks skin tone variants.
    fun supportsTone(text: String) = this != Monochrome || text.codePoints().noneMatch { it in 0x1F3FB..0x1F3FF }

    companion object {
        val online = entries.filter { it.asset != null }
        fun saved(id: String?, legacyMono: Boolean): EmojiFont =
            if (id == null && legacyMono) Monochrome else entries.firstOrNull { it.id == id } ?: System
    }
}

internal class EmojiFontAsset(val url: String, val bytes: Long, val sha256: String) {
    fun file(root: File) = File(root, url.substringAfterLast('/'))

    fun present(file: File) = Files.isRegularFile(file.toPath(), LinkOption.NOFOLLOW_LINKS) &&
        file.length() == bytes

    suspend fun verify(file: File) {
        check(present(file))
        val context = currentCoroutineContext()
        val digest = MessageDigest.getInstance("SHA-256")
        file.forEachBlock(128 * 1024) { block, count ->
            context.ensureActive()
            digest.update(block, 0, count)
        }
        check(digest.digest().toHexString() == sha256)
    }

    suspend fun install(root: File, onProgress: (Int) -> Unit) {
        Files.createDirectories(root.toPath())
        if (root.usableSpace < bytes) throw InsufficientFontSpace()
        val staging = File(root, "download")
        try {
            val temp = HttpDownloader.download(url, staging) { read, total ->
                check(read <= bytes && (total == -1L || total == bytes))
                onProgress((read * 100 / bytes).toInt())
            }
            publish(temp, file(root))
        } finally {
            staging.deleteRecursively()
        }
    }

    suspend fun publish(temp: File, target: File) {
        verify(temp)
        currentCoroutineContext().ensureActive()
        Files.move(temp.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
    }
}

internal class InsufficientFontSpace : Exception()
