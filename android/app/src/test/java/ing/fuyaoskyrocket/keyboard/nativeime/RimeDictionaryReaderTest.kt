// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.nativeime

import ing.fuyaoskyrocket.keyboard.rime.update.InvalidPackageException
import java.io.File
import java.nio.charset.CharacterCodingException
import java.util.concurrent.CancellationException
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class RimeDictionaryReaderTest {
    @get:Rule val temp = TemporaryFolder()

    private data class Row(val parts: List<String>, val text: String, val score: Int)
    private val rows = mutableListOf<Row>()

    private fun plain(value: String) = temp.newFile().apply { writeText(value) }
    private fun archive(vararg tables: Pair<String, String>) = temp.newFile().apply {
        ZipOutputStream(outputStream()).use { zip ->
            for ((name, body) in tables) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(body.encodeToByteArray())
                zip.closeEntry()
            }
        }
    }

    private fun read(file: File, method: String = "pinyin", selection: String? = null): String {
        rows.clear()
        return RimeDictionaryReader.read(file, method, { if (it == "码") "ma" else null }, selection) {
            units, word, score -> rows.add(Row(units, word, score))
        }
    }

    @Test fun explicitReadingsTonesAndMixedAsciiTakePrecedenceOverGuesses() {
        val source = plain("\uFEFF# Rime dictionary\r\n" + "# preamble\n".repeat(7000) +
            "---\r\nname: '混输' # title\r\ncolumns: [text, code, weight]\r\n...\r\n" +
            "行\txing2\t99\r\n行\tháng\t300\n行码\txing ma\t1\n行码\n" +
            "AI助手\tAI zhu shou\t120\n5G网络\t5 g wang luo\nUSB-C接口\tu s b - c jie kou\n" +
            "错误\tinvalid\t-1\n错误\tcuo wu\tNaN\n错误\tcuo wu\tInfinity\n缺字\n" +
            "绿色\tlǜ sè\t99")
        assertEquals("混输", read(source))
        assertEquals(listOf("行", "行", "行码", "行码", "AI助手", "5G网络", "USB-C接口", "绿色"),
            rows.map { it.text })
        assertEquals(listOf("xing", "ma"), rows[2].parts)
        assertEquals(listOf("hang", "ma"), rows[3].parts)
        assertEquals(listOf("a", "i", "zhu", "shou"), rows[4].parts)
        assertEquals(listOf("5", "g", "wang", "luo"), rows[5].parts)
        assertEquals(listOf("u", "s", "b", "-", "c", "jie", "kou"), rows[6].parts)
        assertEquals(Row(listOf("lv", "se"), "绿色", 4605), rows.last())
    }

    @Test fun followsImportsOnceAndInfersCompactedRowsWithoutInstallingOptionalTables() {
        val source = archive(
            "root/fuyao_rime.dict.yaml" to "---\nname: fuyao_rime\nimport_tables:\n" +
                "  - cn_dicts/8105\n  - cn_dicts/base # common\n  - cn_dicts/base\n  - custom_dicts/names\n...\n",
            "root/cn_dicts/8105.dict.yaml" to "---\nname: 8105\n...\n银\tyin\t9500\n行\thang\t4800\n",
            "root/cn_dicts/base.dict.yaml" to "---\nname: base\ncolumns:\n  - text\n  - weight\n...\n银行\t4752",
            "root/custom_dicts/names.dict.yaml" to "---\nname: names\n...\n行银\n",
            "root/test.userdb/secret.dict.yaml" to "---\nname: private\n...\n英\tying",
            "root/melt_eng.dict.yaml" to "---\nname: en\n...\nWord\tword",
            "root/extension.lua" to "error('must not be executed')"
        )
        assertEquals("fuyao_rime", read(source))
        assertEquals(listOf("银", "行", "银行"), rows.map { it.text })
        assertEquals(Row(listOf("yin", "hang"), "银行", 4605), rows.last())
        for (key in listOf("custom_dicts/names.dict.yaml", "names")) {
            assertEquals("names", read(source, selection = key))
            assertEquals(Row(listOf("hang", "yin"), "行银", 693), rows.single())
        }
        assertThrows(IllegalArgumentException::class.java) { read(source, selection = "secret") }
    }

    @Test fun supportsBundlesWithNoRootAndThirdPartyTablesUnderAWrapper() {
        val source = archive(
            "cn_dicts/8105.dict.yaml" to "---\nname: 8105\n...\n字\tzi",
            "cn_dicts/base.dict.yaml" to "---\nname: base\n...\n字码",
            "custom_dicts/other.dict.yaml" to "---\nname: other\n...\n外\twai"
        )
        assertEquals("cn_dicts", read(source))
        assertEquals(listOf("字", "字码"), rows.map { it.text })
        val thirdParty = archive(
            "folder/table.dict.yaml" to "---\nname: root\nimport_tables: [sub/more]\n...",
            "folder/sub/more.dict.yaml" to "---\nname: more\n...\n词\tci"
        )
        assertEquals("root", read(thirdParty))
        assertEquals("词", rows.single().text)
    }

    @Test fun thirdPartyRootsControlWhichCustomAndCharacterTablesAreInstalled() {
        val source = archive(
            "root/main.dict.yaml" to "---\nname: main\nimport_tables: [custom_dicts/extra]\n...",
            "root/custom_dicts/extra.dict.yaml" to "---\nname: extra\n...\n字码",
            "root/cn_dicts/8105.dict.yaml" to "---\nname: 8105\n...\n字\tzi",
            "root/cn_dicts/base.dict.yaml" to "---\nname: base\n...\n外\twai"
        )
        assertEquals("main", read(source))
        assertEquals(Row(listOf("zi", "ma"), "字码", 693), rows.single())
    }

    @Test fun keepsJyutpingTonesAndConvertsKanaAndEnglishLabels() {
        read(plain("---\nname: jyut6ping3.chars\n...\n字\tzi6\t20%\n字\tzi\n字\tzi7\n"), "jyutping")
        assertEquals(Row(listOf("zi6"), "字", 3045), rows.single())
        read(plain("---\nname: japanese\n...\n日本\tニホン\n今日\tきょう\n東京\ttoukyou\n"), "romaji")
        assertEquals(listOf("にほん", "きょう", "とうきょう"), rows.map { it.parts.joinToString("") })
        read(plain("---\nname: en\n...\niOS\tiOS\nKeyboard\n中文\tzhongwen\n"), "english")
        assertEquals(listOf("iOS", "Keyboard"), rows.map { it.text })
        assertEquals(listOf("i", "o", "s"), rows.first().parts)
    }

    @Test fun rejectsCyclesMissingImportsAndTraversal() {
        val a = "---\nname: pinyin\nimport_tables: [b]\n...\n甲\tjia"
        val b = "---\nname: b\nimport_tables: [pinyin]\n...\n乙\tyi"
        for (file in listOf(plain(a), archive("pinyin.dict.yaml" to a),
                archive("pinyin.dict.yaml" to a, "b.dict.yaml" to b))) {
            assertThrows(IllegalArgumentException::class.java) { read(file) }
        }
        assertThrows(InvalidPackageException::class.java) { read(archive("../a.dict.yaml" to a)) }
    }

    @Test fun rejectsMalformedOrOversizedInputAndPropagatesCancellation() {
        for (input in listOf("---\nname: bad\n词\tci", "---\nname: bad\n...\n词\tnot-a-unit",
                "---\nname: bad\n...\n" + "a".repeat(16385), "---\nname: bad\n...\n词\tci\t-5")) {
            assertThrows(IllegalArgumentException::class.java) { read(plain(input)) }
        }
        val file = plain("---\nname: test\n...\n字\tzi")
        assertThrows(CancellationException::class.java) {
            RimeDictionaryReader.read(file, "pinyin", { null }) { _, _, _ -> throw CancellationException() }
        }
        file.appendBytes(byteArrayOf(-1))
        assertThrows(CharacterCodingException::class.java) { read(file) }
    }
}
