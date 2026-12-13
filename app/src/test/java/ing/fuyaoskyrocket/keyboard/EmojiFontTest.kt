// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard

import ing.fuyaoskyrocket.keyboard.data.emoji.EmojiFont
import ing.fuyaoskyrocket.keyboard.data.emoji.EmojiFontAsset
import ing.fuyaoskyrocket.keyboard.data.emoji.EmojiFonts
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.nio.file.Files

class EmojiFontTest {
    @Test fun existingProfilesKeepTheirChoiceAndOnlyInstalledStylesCanBeSelected() {
        assertEquals(EmojiFont.Monochrome, EmojiFont.saved(null, true))
        assertEquals(EmojiFont.System, EmojiFont.saved(null, false))
        assertEquals(EmojiFont.System, EmojiFont.saved("unknown", true))
        val initial = EmojiFonts.State()
        assertEquals(listOf(EmojiFont.System, EmojiFont.Monochrome), initial.choices)
        for (style in EmojiFont.online) {
            assertEquals(style, EmojiFont.saved(style.id, true))
            val next = initial.copy(installed = setOf(style))
            assertEquals(EmojiFont.System, next.selected)
            assertEquals(initial.choices + style, next.choices)
        }
    }

    @Test fun colorFacesKeepTheWholeToneAndJoinerSequence() {
        for (style in EmojiFont.online) {
            assertTrue(style.supportsTone("👩🏽‍💻"))
            assertTrue(style.supportsTone("👍🏻"))
        }
        assertFalse(EmojiFont.Monochrome.supportsTone("👩🏽‍💻"))
        assertTrue(EmojiFont.Monochrome.supportsTone("👩‍💻"))
    }

    @Test fun pinnedFilesUseSeparateHttpsUrlsAndExpectedReleaseSizes() {
        val google = checkNotNull(EmojiFont.Google3D.asset)
        val apple = checkNotNull(EmojiFont.AppleColor.asset)
        assertTrue(google.url.startsWith("https://media.githubusercontent.com/media/googlefonts/noto-emoji/"))
        assertTrue(google.url.endsWith("/3D/fonts/Noto-3D-128.ttf"))
        assertEquals(147882884L, google.bytes)
        assertTrue(apple.url.startsWith("https://github.com/samuelngs/apple-emoji-ttf/releases/download/"))
        assertTrue(apple.url.endsWith("/AppleColorEmoji-Linux.ttf"))
        assertEquals(115969256L, apple.bytes)
        for (asset in listOf(google, apple)) {
            assertTrue(Regex("[a-f0-9]{64}").matches(asset.sha256))
            assertFalse(asset.url.contains("latest"))
        }
    }

    @Test fun incompleteOrDamagedDownloadNeverReplacesAnInstalledFile() {
        val root = Files.createTempDirectory("emoji-font").toFile()
        try {
            val pack = EmojiFontAsset("https://example.test/face.ttf", 3L,
                "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad")
            val target = pack.file(root).apply { writeText("old") }
            val temp = root.resolve("download.part")
            for (bad in listOf("", "ab", "xyz", "abcd")) {
                temp.writeText(bad)
                assertThrows(IllegalStateException::class.java) { runBlocking { pack.publish(temp, target) } }
                assertEquals("old", target.readText())
            }
            temp.writeText("abc")
            runBlocking { pack.publish(temp, target) }
            assertFalse(temp.exists())
            assertEquals("abc", target.readText())
        } finally {
            root.deleteRecursively()
        }
    }
}
