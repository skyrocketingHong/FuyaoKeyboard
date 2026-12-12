/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 FuyaoKeyboard Contributors
 */
package ing.fuyaoskyrocket.keyboard.rime.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class ProxyPrefixTest {

    @Test
    fun acceptsAnHttpOriginWithAnOptionalPath() {
        listOf(
            "https://ghfast.top", "https://ghfast.top/", "https://ghfast.top///", "http://127.0.0.1:8080",
            "http://[::1]:8080", "https://a.b/c/d", "https://a.b/c/", "https://a.b/中文"
        ).forEach { assertTrue("'$it' should be valid", isValidProxyPrefix(it)) }
    }

    @Test
    fun rejectsEverythingElse() {
        listOf(
            "", "ghfast.top", "//a.b", "ftp://a.b", "HTTPS://a.b", "https://", "https://a.b?x=1", "https://a.b/x?y",
            "https://a.b#f", "https://a.b/x#f", "https://a.b/x y", " https://a.b", "https://a.b ", "https://a.b\n",
            "https://a b"
        ).forEach { assertFalse("'$it' should be invalid", isValidProxyPrefix(it)) }
    }

    @Test
    fun normalisesPrefixes() {
        assertNull(normalizeProxyPrefix(null))
        assertNull(normalizeProxyPrefix(""))
        assertNull(normalizeProxyPrefix("   "))
        assertEquals("https://ghfast.top", normalizeProxyPrefix("https://ghfast.top"))
        assertEquals("https://ghfast.top", normalizeProxyPrefix("https://ghfast.top///"))
        assertEquals("https://a.b/c", normalizeProxyPrefix("https://a.b/c/"))
        assertThrows(IllegalArgumentException::class.java) { normalizeProxyPrefix("https://a.b?x=1") }
        assertThrows(IllegalArgumentException::class.java) { normalizeProxyPrefix(" https://a.b") }
    }

    @Test
    fun downloadUrlIsThePrefixFollowedByTheUrl() {
        val asset = "https://github.com/owner/repo/releases/download/v20261210/fuyaorime-20261210.zip"
        assertEquals("https://ghfast.top/$asset", applyProxyPrefix("https://ghfast.top", asset))
        assertEquals("https://a.b/c/$asset", applyProxyPrefix("https://a.b/c", asset))
        assertEquals(asset, applyProxyPrefix(null, asset))
    }

    @Test
    fun sourcesRejectAnInvalidPrefixWhenCreated() {
        assertThrows(IllegalArgumentException::class.java) { FuyaoRimeReleaseSource("owner", "repo", "ftp://x") }
        assertThrows(IllegalArgumentException::class.java) {
            GenericReleaseSource("owner", "repo", "a-{version}.zip", "a b")
        }
        FuyaoRimeReleaseSource("owner", "repo", "")
        GenericReleaseSource("owner", "repo", "a-{version}.zip", null)
    }
}
