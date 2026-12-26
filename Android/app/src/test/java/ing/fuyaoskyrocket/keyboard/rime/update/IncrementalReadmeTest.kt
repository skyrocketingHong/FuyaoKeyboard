/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 FuyaoKeyboard Contributors
 */
package ing.fuyaoskyrocket.keyboard.rime.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class IncrementalReadmeTest {

    private val text = """
        |FuyaoRime 增量更新包
        |适用版本: 20261201 -> 20261210
        |
        |新增文件:
        |  - lua/new.lua
        |变更文件:
        |  - default.yaml
        |已从配置包移除以下文件:
        |  - lua/old.lua
        |  - cn_dicts/removed.dict.yaml
        |
        |安装后重新部署即可生效。
    """.trimMargin()

    @Test
    fun readsVersionsAndDeletions() {
        val readme = IncrementalReadme.parse(text)!!
        assertEquals(V1, readme.from)
        assertEquals(V2, readme.to)
        assertEquals(listOf("lua/old.lua", "cn_dicts/removed.dict.yaml"), readme.deletions)
        assertTrue(readme.appliesTo(V1, V2))
        assertFalse(readme.appliesTo(V2, V2))
        assertFalse(readme.appliesTo(V1, V3))
        assertFalse(readme.appliesTo(null, V2))
    }

    @Test
    fun toleratesCrLfAndRevisions() {
        val readme = IncrementalReadme.parse(
            "适用版本: 20261201 -> 20261210-v2\r\n已从配置包移除:\r\n  - a.txt\r\n  - b/c.txt\r\n"
        )!!
        assertEquals(RimeReleaseVersion(20261210, 2), readme.to)
        assertEquals(listOf("a.txt", "b/c.txt"), readme.deletions)
    }

    @Test
    fun deletionListEndsAtTheFirstOtherLine() {
        val readme = IncrementalReadme.parse(
            "适用版本: 20261201 -> 20261210\n已从配置包移除:\n  - a.txt\n其他:\n  - b.txt\n"
        )!!
        assertEquals(listOf("a.txt"), readme.deletions)
    }

    @Test
    fun itemsBeforeTheHeaderAreNotDeletions() {
        val readme = IncrementalReadme.parse(
            "适用版本: 20261201 -> 20261210\n新增文件:\n  - a.txt\n变更文件:\n  - b.txt\n"
        )!!
        assertTrue(readme.deletions.isEmpty())
    }

    @Test
    fun headerWithoutItemsGivesAnEmptyList() {
        val readme = IncrementalReadme.parse("适用版本: 20261201 -> 20261210\n已从配置包移除:\n\n后记\n")!!
        assertTrue(readme.deletions.isEmpty())
    }

    @Test
    fun deletionPathsBecomeCleanRelativePaths() {
        val readme = IncrementalReadme.parse(
            "适用版本: 20261201 -> 20261210\n已从配置包移除:\n  - ./lua//old.lua\n  - cn_dicts/gone/\n"
        )!!
        assertEquals(listOf("lua/old.lua", "cn_dicts/gone"), readme.deletions)
    }

    @Test
    fun missingOrMalformedVersionLineIsNotUsable() {
        assertNull(IncrementalReadme.parse("no header\n已从配置包移除:\n  - a.txt\n"))
        assertNull(IncrementalReadme.parse("适用版本: 20261201 -> 20261301\n"))
        assertNull(IncrementalReadme.parse("适用版本: bad -> 20261210\n"))
        assertNull(IncrementalReadme.parse(""))
    }

    @Test
    fun unsafeDeletionPathsAreNotUsable() {
        val versionLine = "适用版本: 20261201 -> 20261210\n已从配置包移除:\n"
        assertNull(IncrementalReadme.parse(versionLine + "  - ../outside\n"))
        assertNull(IncrementalReadme.parse(versionLine + "  - /etc/passwd\n"))
        assertNull(IncrementalReadme.parse(versionLine + "  - a b\n"))
        assertNull(IncrementalReadme.parse(versionLine + "  - .\n"))
    }
}
