// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard

import ing.fuyaoskyrocket.keyboard.data.emoji.*
import ing.fuyaoskyrocket.keyboard.rime.update.HttpException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.nio.file.Files
import java.security.MessageDigest
import java.util.Base64

class EmojiFontTest {
    private val mono = EmojiResource.Monochrome
    private val google = EmojiResource.Google3D
    private val apple = EmojiResource.AppleColor
    private val sha = "a".repeat(64)
    private val commit = "b".repeat(40)

    @Test fun systemIsTheOnlyBuiltInFontAndTonesRemainIndependent() {
        assertEquals(mono, EmojiResource.saved(null, true))
        assertNull(EmojiResource.saved(null, false))
        assertNull(EmojiResource.saved("unknown", true))
        assertEquals(listOf(null), EmojiLibrary.State().choices)
        assertTrue(google.supportsTone("👩🏽‍💻"))
        assertTrue(apple.supportsTone("👍🏻"))
        assertFalse(mono.supportsTone("👩🏽‍💻"))
        assertTrue(mono.supportsTone("👩‍💻"))
    }

    @Test fun googleReadsTheLastFileCommitAndItsLfsPointer() = runBlocking {
        val pointer = "version https://git-lfs.github.com/spec/v1\noid sha256:$sha\nsize 12345678\n"
        val content = Base64.getEncoder().encodeToString(pointer.encodeToByteArray())
        val update = EmojiUpdates.latest(google, "18.0") { url ->
            when (url) {
                "https://api.github.com/repos/googlefonts/noto-emoji/commits?path=3D/fonts/Noto-3D-128.ttf&per_page=1" ->
                    """[{"sha":"$commit"}]"""
                "https://api.github.com/repos/googlefonts/noto-emoji/contents/3D/fonts/Noto-3D-128.ttf?ref=$commit" ->
                    """{"type":"file","path":"3D/fonts/Noto-3D-128.ttf","encoding":"base64","content":"$content","size":134}"""
                else -> error(url)
            }.encodeToByteArray()
        }
        assertEquals(EmojiRevision(commit, 12345678, sha), update.revision)
        assertTrue(update.url.endsWith("/$commit/3D/fonts/Noto-3D-128.ttf"))
    }

    @Test fun rateLimitedApiResolvesTheFileFeedAndExactLfsRevision() = runBlocking {
        val update = EmojiUpdates.latest(google, "18.0") { url ->
            when {
                url.startsWith("https://api.github.com/") -> throw HttpException(429, url)
                url == "https://github.com/googlefonts/noto-emoji/commits/HEAD/3D/fonts/Noto-3D-128.ttf.atom" ->
                    "<feed><id>head</id><entry>\n  <id>tag:github.com,2008:Grit::Commit/$commit</id></entry></feed>"
                url == "https://raw.githubusercontent.com/googlefonts/noto-emoji/$commit/3D/fonts/Noto-3D-128.ttf" ->
                    "version https://git-lfs.github.com/spec/v1\noid sha256:$sha\nsize 45678\n"
                else -> error(url)
            }.encodeToByteArray()
        }
        assertEquals(EmojiRevision(commit, 45678, sha), update.revision)
    }

    @Test fun webMetadataMustIdentifyTheExactFontAndFullDigest() {
        val path = "ofl/notoemoji/NotoEmoji[wght].ttf"
        val diff = "diff --git a/$path b/$path\nindex ${"c".repeat(40)}..$commit 100644\n"
        assertEquals(commit, EmojiUpdates.monoBlob(diff))
        assertThrows(IllegalArgumentException::class.java) {
            EmojiUpdates.monoBlob(diff.replace(commit, commit.take(10)))
        }
        fun asset(name: String, digest: String) =
            """<li><a href="/samuelngs/apple-emoji-ttf/releases/download/rev/$name.ttf"></a>$digest</li>"""
        val windows = asset("AppleColorEmoji-Windows", "sha256:${"e".repeat(64)}")
        val linux = asset("AppleColorEmoji-Linux", "sha256:$sha")
        assertEquals(sha, EmojiUpdates.appleAssetDigest("rev", windows + linux))
        assertThrows(NoSuchElementException::class.java) {
            EmojiUpdates.appleAssetDigest("rev", asset("AppleColorEmoji-Linux", "") + windows)
        }
    }

    @Test fun appleUsesOnlyTheMatchingStableReleaseAsset() {
        fun release(tag: String, digest: String, pre: Boolean = false) = runBlocking {
            EmojiUpdates.latest(apple, "18.0") { url ->
                assertEquals("https://api.github.com/repos/samuelngs/apple-emoji-ttf/releases/latest", url)
                """{"tag_name":"$tag","draft":false,"prerelease":$pre,"assets":[
                    {"name":"AppleColorEmoji-Windows.ttf"},
                    {"name":"AppleColorEmoji-Linux.ttf","size":9876543,"digest":"$digest"}]}""".encodeToByteArray()
            }
        }
        val latest = release("next-2027", "sha256:$sha")
        assertTrue(latest.url.endsWith("/next-2027/AppleColorEmoji-Linux.ttf"))
        assertThrows(IllegalArgumentException::class.java) { release("../old", "sha256:$sha") }
        assertThrows(IllegalArgumentException::class.java) { release("next", "missing") }
        assertThrows(IllegalArgumentException::class.java) { release("beta", "sha256:$sha", true) }
        assertThrows(IllegalArgumentException::class.java) { EmojiRevision("v1", Long.MAX_VALUE, sha) }
    }

    @Test fun ordinaryGoogleFontUsesTheGitBlobIdentity() = runBlocking {
        val latest = EmojiUpdates.latest(mono, "18.0") { url ->
            assertTrue("NotoEmoji%5Bwght%5D.ttf" in url)
            if ("commits?" in url) """[{"sha":"$commit"}]""".encodeToByteArray()
            else """{"type":"file","path":"ofl/notoemoji/NotoEmoji[wght].ttf","size":3,"sha":"f2ba8f84ab5c1bce84a7b441cb1959cfc7093b7f"}""".encodeToByteArray()
        }
        assertTrue(latest.url.startsWith("https://raw.githubusercontent.com/google/fonts/$commit/"))
        assertTrue(latest.revision.matches(latest.revision.copy(version = "new")))
        assertFalse(latest.revision.matches(latest.revision.copy(digest = "c".repeat(40))))
        val file = Files.createTempFile("emoji-git", ".ttf").toFile()
        try {
            file.writeText("abc")
            val receipt = EmojiReceipt(latest.revision,
                "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad")
            assertTrue(InstalledEmoji(file, receipt).verified())
            assertFalse(InstalledEmoji(file, receipt.copy(sha256 = sha)).verified())
        } finally {
            file.delete()
        }
        Unit
    }

    @Test fun interruptedOrInvalidReplacementKeepsTheLastCompleteInstallation() {
        val root = Files.createTempDirectory("emoji-resource").toFile()
        val source = EmojiResource.Unicode
        val store = EmojiStore(root, source)
        fun update(value: String) = EmojiUpdate(source, EmojiRevision("19.0", value.length.toLong(),
            MessageDigest.getInstance("SHA-256").digest(value.toByteArray()).toHexString()), value.toByteArray())
        try {
            val first = runBlocking { store.install(update("abc"), {}) {} }
            assertTrue(runBlocking { first.verified() })
            for (bad in listOf("", "ab", "xyz", "abcd")) {
                val attempt = update("abc").copy(catalogBytes = bad.toByteArray())
                assertThrows(IllegalStateException::class.java) { runBlocking { store.install(attempt, {}) {} } }
                assertEquals(first, store.installed())
            }
            assertThrows(IllegalStateException::class.java) {
                runBlocking { store.install(update("def"), {}) { error("glyph check") } }
            }
            assertEquals(first, EmojiStore(root, source).installed())
            val next = runBlocking { store.install(update("def"), {}) {} }
            assertEquals(next, store.installed())
            assertFalse(first.file.exists())
            next.file.writeText("bad")
            assertFalse(runBlocking { next.verified() })
            store.delete()
            assertNull(store.installed())
        } finally {
            root.deleteRecursively()
        }
    }
}
