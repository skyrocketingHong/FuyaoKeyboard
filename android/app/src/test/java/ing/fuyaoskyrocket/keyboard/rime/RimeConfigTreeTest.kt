/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 FuyaoKeyboard Contributors
 */
package ing.fuyaoskyrocket.keyboard.rime

import ing.fuyaoskyrocket.keyboard.rime.RimeConfigNode.Array as ConfigArray
import ing.fuyaoskyrocket.keyboard.rime.RimeConfigNode.Object as ConfigObject
import ing.fuyaoskyrocket.keyboard.rime.RimeConfigNode.Value
import ing.fuyaoskyrocket.keyboard.rime.RimeConfigValueType.BOOL
import ing.fuyaoskyrocket.keyboard.rime.RimeConfigValueType.DOUBLE
import ing.fuyaoskyrocket.keyboard.rime.RimeConfigValueType.INT
import ing.fuyaoskyrocket.keyboard.rime.RimeConfigValueType.NULL
import ing.fuyaoskyrocket.keyboard.rime.RimeConfigValueType.STRING
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RimeConfigTreeTest {

    private fun string(path: String, value: String) = RimeConfigLeaf(path, STRING, value)

    private fun leaf(path: String, type: RimeConfigValueType, value: String) =
        RimeConfigLeaf(path, type, value)

    @Test
    fun leavesBecomeATree() {
        val tree = buildRimeConfigTree(
            listOf(
                string("/schema/schema_id", "luna_pinyin"),
                leaf("/menu/page_size", INT, "5"),
                leaf("/switcher/fold_options", BOOL, "true"),
                leaf("/translator/spelling_hints", DOUBLE, "0.5")
            )
        )
        assertEquals(listOf("schema", "menu", "switcher", "translator"), tree.entries.keys.toList())
        assertEquals(
            ConfigObject(linkedMapOf<String, RimeConfigNode>("schema_id" to Value(STRING, "luna_pinyin"))),
            tree.entries["schema"]
        )
        assertEquals(Value(INT, "5"), (tree.entries["menu"] as ConfigObject).entries["page_size"])
        assertEquals(Value(BOOL, "true"), (tree.entries["switcher"] as ConfigObject).entries["fold_options"])
        assertEquals(Value(DOUBLE, "0.5"), (tree.entries["translator"] as ConfigObject).entries["spelling_hints"])
    }

    @Test
    fun nestedMapsAndListsAreIndexedWithAtN() {
        val tree = buildRimeConfigTree(
            listOf(
                string("/switches/@0/name", "ascii_mode"),
                leaf("/switches/@0/reset", INT, "0"),
                string("/switches/@0/states/@0", "中文"),
                string("/switches/@0/states/@1", "西文"),
                string("/switches/@1/name", "full_shape"),
                string("/schema_list/@1/schema", "stroke")
            )
        )
        assertEquals(listOf("switches", "schema_list"), tree.entries.keys.toList())
        val switches = tree.entries["switches"] as ConfigArray
        assertEquals(2, switches.items.size)
        val ascii = switches.items[0] as ConfigObject
        assertEquals(listOf("name", "reset", "states"), ascii.entries.keys.toList())
        assertEquals(listOf(Value(STRING, "中文"), Value(STRING, "西文")), (ascii.entries["states"] as ConfigArray).items)
        assertEquals(Value(STRING, "full_shape"), (switches.items[1] as ConfigObject).entries["name"])
        val schemaList = tree.entries["schema_list"] as ConfigArray
        assertEquals(
            Value(STRING, "stroke"),
            (schemaList.items[1] as ConfigObject).entries["schema"]
        )
        // item 0 was never given: it is a hole, not an object
        assertEquals(Value(NULL, ""), schemaList.items[0])
    }

    @Test
    fun sparseListsKeepTheirIndexes() {
        val tree = buildRimeConfigTree(listOf(string("/a/@2/x", "v"), string("/b/@0/y", "w")))
        val a = tree.entries["a"] as ConfigArray
        assertEquals(3, a.items.size)
        assertEquals(listOf(Value(NULL, ""), Value(NULL, "")), a.items.take(2))
        assertEquals(Value(STRING, "v"), (a.items[2] as ConfigObject).entries["x"])
        val b = tree.entries["b"] as ConfigArray
        assertEquals(1, b.items.size)
        assertTrue(b.items[0] is ConfigObject)
    }

    @Test
    fun duplicatesKeepTheFirstLeaf() {
        val tree = buildRimeConfigTree(listOf(string("/a", "first"), string("/a", "second")))
        assertEquals(Value(STRING, "first"), tree.entries["a"])
    }

    @Test
    fun conflictingPathsKeepTheEarlierShape() {
        // a leaf, then a path that needs it to be an object
        val leafFirst = buildRimeConfigTree(listOf(string("/a", "leaf"), string("/a/b", "child")))
        assertEquals(Value(STRING, "leaf"), leafFirst.entries["a"])
        // an object, then a leaf at the same path
        val objectFirst = buildRimeConfigTree(listOf(string("/a/b", "child"), string("/a", "leaf")))
        assertEquals(listOf("b"), (objectFirst.entries["a"] as ConfigObject).entries.keys.toList())
        // an array, then a path that addresses it with a key
        val arrayFirst = buildRimeConfigTree(listOf(string("/a/@0/x", "v"), string("/a/x", "w")))
        assertTrue(arrayFirst.entries["a"] is ConfigArray)
    }

    @Test
    fun malformedPathsAreSkipped() {
        val tree = buildRimeConfigTree(
            listOf(
                string("/good", "kept"),
                string("no-leading-slash", "dropped"),
                string("/", "dropped"),
                string("/double//slash", "dropped"),
                string("/list/@x/a", "dropped"),
                string("/list/@-1/a", "dropped"),
                string("/list/@/a", "dropped"),
                string("/list/@99999999999999999999/a", "dropped"),
                string("/list/@999999999/a", "dropped"),
                string("", "dropped")
            )
        )
        assertEquals(listOf("good"), tree.entries.keys.toList())
    }

    @Test
    fun nullAndUnknownTypesBecomeNullValues() {
        val tree = buildRimeConfigTree(
            listOf(
                leaf("/a", NULL, "not kept"),
                RimeConfigLeaf.fromRow(arrayOf("/b", "unknown", "1")),
                RimeConfigLeaf.fromRow(arrayOf("/c", "int", "1"))
            )
        )
        assertEquals(Value(NULL, ""), tree.entries["a"])
        assertEquals(Value(NULL, ""), tree.entries["b"])
        assertEquals(Value(INT, "1"), tree.entries["c"])
        assertEquals(RimeConfigLeaf("/c", INT, "1"), RimeConfigLeaf.fromRow(arrayOf("/c", "INT", "1")))
        assertEquals(NULL, RimeConfigValueType.fromName("nonsense"))
        assertEquals(DOUBLE, RimeConfigValueType.fromName("double"))
    }

    @Test
    fun leafOrderIsPreserved() {
        val tree = buildRimeConfigTree(listOf(string("/z", "1"), string("/a", "2"), string("/m", "3")))
        assertEquals(listOf("z", "a", "m"), tree.entries.keys.toList())
        assertEquals(emptyMap<String, RimeConfigNode>(), buildRimeConfigTree(emptyList()).entries)
    }

    @Test
    fun recognizeOnlyTheOriginalFuyaoFullPinyinCredit() {
        val old = RimeSchemaInfo("fuyao_rime", "Fuyao Rime", "2026-03-08", "Dvel", "Fuyao Rime\n", RimeSchemaLocation.USER)
        assertEquals("扶摇skyrocketing", old.displayAuthor)
        assertEquals("Dvel", old.author)
        assertEquals("Dvel", old.copy(schemaId = "rime_ice").displayAuthor)
        assertEquals("Dvel", old.copy(name = "Other").displayAuthor)
        assertEquals("Local", old.copy(author = "Local").displayAuthor)
        assertEquals("扶摇skyrocketing", old.copy(author = "扶摇skyrocketing").displayAuthor)
    }

    @Test
    fun schemaInfoIsBuiltFromARow() {
        assertEquals(
            RimeSchemaInfo("my", "Mine", "1.0", "", "desc", RimeSchemaLocation.USER),
            RimeSchemaInfo.fromRow(arrayOf("my", "Mine", "1.0", null, "desc", "user"))
        )
        val shared = RimeSchemaInfo.fromRow(arrayOf("luna", "Luna", null, null, null, "shared"))
        assertEquals(RimeSchemaLocation.SHARED, shared!!.location)
        assertEquals("", shared.author)
        assertNull(RimeSchemaInfo.fromRow(arrayOf("  ", null, null, null, null, null)))
    }
}
