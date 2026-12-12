/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 FuyaoKeyboard Contributors
 */
package ing.fuyaoskyrocket.keyboard.rime

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.IOException

class BundledSchemasTest {
    @get:Rule val temp = TemporaryFolder()

    private val ids = setOf("luna_pinyin", "stroke", "luna_pinyin_simp", "luna_pinyin_tw")

    private fun store() = BundledSchemas(temp.root, ids) { name -> "packaged $name" }

    private fun file(name: String) = temp.root.resolve(BundledSchemas.ASSET_DIR).resolve(name)

    @Test
    fun removalSurvivesAssetSyncAndRestoreOnlyReinstallsBundledFiles() {
        val schemas = store()
        schemas.synchronize()
        val deleted = file("luna_pinyin_tw.schema.yaml")
        val existing = file("luna_pinyin_simp.schema.yaml")
        existing.writeText("already installed")
        val dictionary = file("luna_pinyin.dict.yaml")
        dictionary.writeText("shared dictionary")
        val personal = temp.newFile("default.custom.yaml")
        personal.writeText("user patch")

        schemas.replaceRemoved(setOf("luna_pinyin_tw"))
        assertFalse(deleted.exists())
        deleted.writeText("copied by update")
        val restarted = store()
        restarted.synchronize()
        assertFalse(deleted.exists())
        assertEquals(setOf("luna_pinyin_tw"), restarted.removed)
        restarted.replaceRemoved(emptySet())
        assertEquals("packaged luna_pinyin_tw.schema.yaml", deleted.readText())
        assertEquals("shared dictionary", dictionary.readText())
        assertEquals("already installed", existing.readText())
        assertEquals("user patch", personal.readText())
        assertTrue(store().removed.isEmpty())
    }

    @Test
    fun sharedSourcesRemainAvailableToReverseLookupsAndUserOverridesRemainSelectable() {
        val schemas = store()
        schemas.synchronize()
        schemas.replaceRemoved(setOf("luna_pinyin", "stroke"))
        assertTrue(file("luna_pinyin.schema.yaml").isFile)
        assertTrue(file("stroke.schema.yaml").isFile)
        val installed = listOf(
            RimeSchemaInfo("luna_pinyin", "", "", "", "", RimeSchemaLocation.SHARED),
            RimeSchemaInfo("stroke", "", "", "", "", RimeSchemaLocation.USER)
        )
        assertEquals(setOf("luna_pinyin"), removedSchemaIds(schemas.removed, installed))
    }

    @Test
    fun refusesUnknownIdsAndRevertsPartialRestores() {
        val schemas = store()
        schemas.synchronize()
        assertThrows(IllegalArgumentException::class.java) { schemas.replaceRemoved(setOf("../unknown")) }
        val removed = setOf("luna_pinyin_simp", "luna_pinyin_tw")
        schemas.replaceRemoved(removed)
        val failure = BundledSchemas(temp.root, ids) { name ->
            if (name.startsWith("luna_pinyin_tw")) throw IOException("Missing asset")
            "packaged $name"
        }
        assertThrows(IOException::class.java) { failure.replaceRemoved(emptySet()) }
        assertEquals(removed, store().removed)
        assertFalse(file("luna_pinyin_simp.schema.yaml").exists())
        assertFalse(file("luna_pinyin_tw.schema.yaml").exists())
    }
}
