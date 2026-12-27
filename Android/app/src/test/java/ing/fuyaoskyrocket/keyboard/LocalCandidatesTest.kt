// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard

import android.text.InputType
import android.view.inputmethod.EditorInfo
import ing.fuyaoskyrocket.keyboard.core.CandidateWord
import ing.fuyaoskyrocket.keyboard.core.CapabilityFlag
import ing.fuyaoskyrocket.keyboard.core.CapabilityFlags
import ing.fuyaoskyrocket.keyboard.lm.*
import ing.fuyaoskyrocket.keyboard.lm.ModelDevice.*
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class LocalCandidatesTest {
    @get:Rule val temp = TemporaryFolder()

    @Test fun predictionConfidenceAndPagingSurviveTheExpandedMenu() {
        val items = List(16) { Prediction("词$it", -it.toDouble() / 2) }
        val words = orderPredictions(items, null) {
            when (it) {
                "词1" -> 0.7
                "词15" -> 6.0
                else -> 0.0
            }
        }
        assertEquals(16, words.size)
        assertEquals(listOf("词1", "词0"), words.take(2))
        val menu = LocalOrder(words.map { LocalWord(CandidateWord("", it, ""), null) }, 0, true)
        assertEquals(words.drop(8), menu.page(8, 16) { _, _ -> error("Rime tail") }.map { it.text })
        assertNull(menu.engineIndex(15))
        assertEquals(16, orderPredictions(items, "app") { 0.0 }.size)
        assertEquals(16, orderPredictions(items, "词1") { 0.0 }.distinct().size)
        assertEquals("词15", orderPredictions(items, null) { if (it == "词15") 20.0 else 0.0 }.first())
    }

    @Test fun nestedCompletionsKeepTheirWinnerWithoutCrowdingOtherChoices() {
        val words = listOf("吃饭", "吃", "吃饭了", "走走", "回家", "看电影", "休息")
        val predictions = words.mapIndexed { i, word -> Prediction(word, -0.1 * i) }
        val result = orderPredictions(predictions, null) { 0.0 }
        assertEquals(listOf("吃饭", "走走", "回家", "看电影", "休息"), result.take(5))
        assertEquals(words.toSet(), result.toSet())
        assertTrue(orderPredictions(emptyList(), null) { 0.0 }.isEmpty())
    }

    @Test fun mappedPagePreservesEveryRimeIndexIncludingTailAndSyntheticEntries() {
        fun word(text: String) = CandidateWord("", text, "")
        val menu = LocalOrder(listOf(LocalWord(word("九点"), 1), LocalWord(word("新"), null),
            LocalWord(word("酒店"), 0)), 2)
        fun page(offset: Int, count: Int) = menu.page(offset, count) { start, limit ->
            Array(limit) { word((start + it).toString()) }
        }.map { it.text }
        assertEquals(listOf("九点", "新", "酒店", "2", "3"), page(0, 5))
        assertEquals(listOf("酒店", "2"), page(2, 2))
        assertEquals(listOf("3", "4"), page(4, 2))
        assertEquals(listOf(1, null, 0, 2, 3), (0..4).map(menu::engineIndex))
        val suggestions = LocalOrder(listOf(LocalWord(word("开会"), null)), 0, true)
        assertTrue(suggestions.page(1, 3) { _, _ -> error("no Rime tail") }.isEmpty())
        assertNull(suggestions.engineIndex(0))
    }

    @Test fun spaceAndHardwareDigitsUseVisibleSlotsButNeverAcceptPredictions() {
        val words = listOf(LocalWord(CandidateWord("1 ", "九点", ""), 4),
            LocalWord(CandidateWord("2 ", "酒店", ""), 0))
        val order = LocalOrder(words, 2)
        assertEquals(4, order.engineIndex(order.keyIndex(' '.code, false)))
        assertEquals(0, order.engineIndex(order.keyIndex('2'.code, true)))
        assertEquals(-1, order.keyIndex('2'.code, false))
        assertEquals(-1, LocalOrder(words, 0, true).keyIndex(' '.code, true))
    }

    @Test fun correctionWithoutARimeCandidateRequiresExplicitSelection() {
        val repair = LocalWord(CandidateWord("", "是", "↺"), null, correction = true)
        val order = LocalOrder(listOf(repair), 0)
        assertFalse(order.canConfirmFirst)
        assertEquals(-1, order.keyIndex(' '.code, false))
        assertNull(order.engineIndex(0))
        val native = LocalWord(CandidateWord("", "时", ""), 0)
        val mixed = LocalOrder(listOf(native, repair), 1)
        assertTrue(mixed.canConfirmFirst)
        assertEquals(0, mixed.keyIndex(' '.code, false))
        assertEquals(1, mixed.engineIndex(2))
    }

    @Test fun retainsHomophonesBeforeCommonSuffixAndOnlyCompletePaths() {
        val dir = temp.newFolder()
        dir.resolve("cn_dicts").mkdir()
        dir.resolve("cn_dicts/base.dict.yaml").writeText(
            "时间\tshi jian\t100\n事件\tshi jian\t90\n记录\tji lu\t100\n中国\tzhong guo\t200\n"
        )
        val dict = PinyinLexicon.load(dir)
        assertEquals(listOf("时间记录", "事件记录"), dict.sentences("shijianjilu"))
        assertTrue(dict.sentences("shijianx").isEmpty())
        for (typo in listOf("zhonggup", "zhongugo", "zhonggo", "zhongguoo"))
            assertTrue("中国" in dict.corrections(typo))
    }

    @Test fun knownPhraseLookupUsesWholeWordsAndRejectsObscureEntries() {
        val dir = temp.newFolder()
        dir.resolve("cn_dicts").mkdir()
        dir.resolve("cn_dicts/base.dict.yaml").writeText(
            "新功\txin gong\t999\n新功能\txin gong neng\t44145\n看看\tkan kan\t500549\n"
        )
        val dict = PinyinLexicon.load(dir)
        assertTrue(dict.commonPhrase("新功能"))
        assertTrue(dict.commonPhrase("看看"))
        assertFalse(dict.commonPhrase("新功"))
        assertFalse(dict.commonPhrase("功能"))
        assertFalse(dict.commonPhrase("呷呷"))
    }

    @Test fun invalidEditorCannotReadContext() = runBlocking {
        val editor = ModelEditor { error("stale connection") }
        editor.invalidate()
        assertNull(editor.context())
        assertNull(editor.afterCommit("这些app"))
    }

    @Test fun onlyPredictFromTheCurrentSuccessfulCommitWhenReadbackIsAbsent() = runBlocking {
        for (missing in listOf(null, "", "app")) {
            assertEquals("这些app", ModelEditor { missing }.afterCommit("这些app"))
        }
        var reads = 0
        val delayed = ModelEditor { if (++reads == 1) "安装" else "安装这些app" }
        assertEquals("安装这些app", delayed.afterCommit("这些app"))
        assertNull(ModelEditor { "另一个输入框" }.afterCommit("这些app"))
        lateinit var invalidated: ModelEditor
        invalidated = ModelEditor { invalidated.invalidate(); null }
        assertNull(invalidated.afterCommit("这些app"))
    }

    @Test fun remoteAndSearchUseOnlyDeliveredTextAndRespectStricterFlags() = runBlocking {
        val text = InputType.TYPE_CLASS_TEXT
        fun mode(type: Int = text, options: Int = 0, remote: Boolean = false,
                 flags: CapabilityFlags = CapabilityFlags.DefaultFlags, label: String? = null) =
            modelAccess(type, options, flags, remote, listOf(label))
        val noSpell = CapabilityFlags(CapabilityFlag.NoSpellCheck)
        assertEquals(ModelAccess.Context, mode())
        assertEquals(ModelAccess.CommitOnly, mode(InputType.TYPE_NULL, remote = true, flags = noSpell))
        assertEquals(ModelAccess.PredictionOnly, mode(InputType.TYPE_NULL, flags = noSpell))
        assertEquals(ModelAccess.CommitOnly, mode(options = EditorInfo.IME_ACTION_SEARCH, flags = noSpell))
        assertEquals(ModelAccess.CommitOnly, mode(text or InputType.TYPE_TEXT_VARIATION_FILTER))
        assertEquals(ModelAccess.CommitOnly, mode(text or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS,
            EditorInfo.IME_ACTION_SEARCH, flags = noSpell))
        assertEquals(ModelAccess.Blocked, mode(options = EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING, remote = true))
        for (flag in listOf(CapabilityFlag.Password, CapabilityFlag.Sensitive, CapabilityFlag.Alpha, CapabilityFlag.Number)) {
            assertEquals(ModelAccess.Blocked, mode(remote = true, flags = CapabilityFlags(flag)))
        }
        assertEquals(ModelAccess.Blocked, mode(remote = true, label = "请输入验证码"))
        assertEquals(ModelAccess.Blocked, minOf(ModelAccess.Blocked, mode(remote = true)))
        val remote = ModelEditor()
        assertNull(remote.context())
        assertEquals("这些app", remote.afterCommit("这些app"))
    }

    @Test fun appCompletionsAndSpellFlagsStillAllowPredictionAndCorrectionWithoutReadback() = runBlocking {
        for (flag in listOf(0, InputType.TYPE_TEXT_FLAG_AUTO_COMPLETE, InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS,
            InputType.TYPE_TEXT_FLAG_AUTO_COMPLETE or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS)) {
            val access = modelAccess(InputType.TYPE_CLASS_TEXT or flag, EditorInfo.IME_ACTION_SEND,
                CapabilityFlags(CapabilityFlag.NoSpellCheck), false, emptyList())
            assertEquals(ModelAccess.CommitOnly, access)
            val editor = requireNotNull(access.editor { error("must not access editor text") })
            assertNull(editor.context())
            assertEquals("明天上午", editor.afterCommit("明天上午"))
            editor.invalidate()
            assertNull(editor.afterCommit("明天上午"))
        }
        val failing = requireNotNull(ModelAccess.Context.editor { throw UnsupportedOperationException() })
        assertEquals("今天", failing.afterCommit("今天"))
        assertNull(ModelAccess.Blocked.editor { error("blocked") })
    }

    @Test fun addressAndUnknownEditorsNeverUsePersonalData() = runBlocking {
        val learning = CommitLearning { _: String, _: String -> error("unexpected learning") }
        for (flag in listOf(CapabilityFlag.Email, CapabilityFlag.Url, CapabilityFlag.NoSpellCheck)) {
            val type = if (flag == CapabilityFlag.NoSpellCheck) InputType.TYPE_NULL else InputType.TYPE_CLASS_TEXT
            val access = modelAccess(type, 0, CapabilityFlags(flag), false, emptyList())
            assertEquals(ModelAccess.PredictionOnly, access)
            val editor = requireNotNull(access.editor { error("unexpected read") })
            assertFalse(editor.personalized)
            assertEquals("明天", editor.afterCommit("明天"))
            learning.delivered("明天", true, true, access)
            assertEquals(access, minOf(access, ModelAccess.Context))
        }
        assertEquals(ModelAccess.Blocked, minOf(ModelAccess.Blocked, ModelAccess.PredictionOnly))
    }

    @Test fun everyEligibleCommitLearnsOnceAndResetsAtEditorBoundaries() {
        val events = mutableListOf<Pair<String, String>>()
        val learning = CommitLearning { prior, text -> events.add(prior to text) }
        for (word in listOf("这些", "app", "比想象中的运行速度还要快很多", "🙂")) {
            learning.delivered(word, accepted = true, enabled = true, ModelAccess.CommitOnly)
        }
        assertEquals(listOf("", "这些", "pp", "很多"), events.map { it.first })
        assertEquals("app", events[1].second)
        learning.reset()
        learning.delivered("搜索", true, true, ModelAccess.CommitOnly)
        assertEquals("" to "搜索", events.last())
        learning.delivered("未送达", false, true, ModelAccess.Context)
        learning.delivered("停用", true, false, ModelAccess.Context)
        learning.delivered("受保护", true, true, ModelAccess.Blocked)
        learning.delivered("", true, true, ModelAccess.Context)
        assertEquals(5, events.size)
    }

    @Test fun mixedWordsUseCompleteChinesePathsAndAnExactEnglishEntry() {
        val dir = temp.newFolder()
        dir.resolve("cn_dicts").mkdir()
        dir.resolve("cn_dicts/base.dict.yaml").writeText(
            "这些\tzhe xie\t3000\n很好\then hao\t2000\n慢\tman\t1000\n"
        )
        val minimal = PinyinLexicon.load(dir)
        assertEquals(listOf("这些app"), minimal.sentences("zhexieapp"))
        assertEquals(listOf("这些app很好"), minimal.sentences("zhexieapphenhao"))
        assertTrue(minimal.sentences("zhexiezzzz").isEmpty())
        assertTrue(minimal.sentences("zhexieandroid").isEmpty())
        dir.resolve("en_dicts").mkdir()
        dir.resolve("en_dicts/en.dict.yaml").writeText("Android\tandroid\nman\tman\n")
        val dict = PinyinLexicon.load(dir)
        assertEquals(listOf("这些android"), dict.sentences("zhexieandroid"))
        assertEquals(listOf("这些慢"), dict.sentences("zhexieman"))
        assertTrue(dict.sentences("android").isEmpty())
        assertEquals(listOf("Android", "android", "ANDROID"), dict.sentences("android", joint = true))
        assertTrue("这些慢" in dict.sentences("zhexieman", joint = true))
        assertTrue("这些man" in dict.sentences("zhexieman", joint = true))
        assertTrue(dict.sentences("zhexiezzzz", joint = true).isEmpty())
        assertEquals(listOf("Android很好"), dict.sentences("androidhenhao"))
        assertEquals(listOf("CPU很好"), minimal.sentences("cpuhenhao"))
        for (text in listOf("这些app", "安装 App", "app", "这些应用")) assertTrue(canPredictAfter(text))
        for (text in listOf("", "这些a", "1234", "测试！", "https://test")) assertFalse(canPredictAfter(text))
    }

    @Test fun englishPredictionNeedsALearnedPairAndACurrentDictionaryEntry() {
        val dict = PinyinLexicon.load(temp.newFolder())
        val key = checkNotNull(mixedLearningKey("", "这些app"))
        assertTrue(key.matches(Regex("[0-9a-f]{48}")))
        assertEquals(key, mixedLearningKey("我安装了这些", "app"))
        assertEquals(key, mixedLearningKey("", "我安装了这些APP"))
        val counts = mapOf(key to 1, checkNotNull(mixedLearningKey("这些", "zzzz")) to 9)
        assertEquals("app", dict.englishCompletion(learnedEndings("这些", counts)))
        assertNull(dict.englishCompletion(learnedEndings("那些", counts)))
        assertNull(dict.englishCompletion(learnedEndings("这些", emptyMap())))
        assertNull(mixedLearningKey("", "app"))
        assertNull(mixedLearningKey("", "这些app123"))
    }

    @Test fun acceptsSingleFolderExportPrefersInt8AndRejectsDamagedWeights() = runBlocking {
        val file = temp.newFile()
        val stage = temp.newFolder()
        val hash = MessageDigest.getInstance("SHA-256").digest(byteArrayOf(1)).toHexString()
        ZipOutputStream(file.outputStream()).use { zip ->
            fun entry(name: String, bytes: ByteArray) {
                zip.putNextEntry(ZipEntry("onnx-v1/$name"))
                zip.write(bytes)
                zip.closeEntry()
            }
            entry("manifest.json", """{"architecture":{"vocab_size":8192,"context_length":128,"layers":4,"width":256},
                "input":"input_ids: int64[batch,length]","output":"logits: float32[batch,length,active_vocab]",
                "opset":18,"active_vocab":5,"files":{"model.int8.onnx":{"bytes":1,"sha256":"$hash"}}}""".encodeToByteArray())
            entry("vocabulary.json", """["<pad>","<unk>","<bos>","<eos>","词"]""".encodeToByteArray())
            entry("model.onnx", byteArrayOf(2))
            entry("model.int8.onnx", byteArrayOf(1))
        }
        extractModel(file, stage)
        val pack = ModelPackage.read(stage)
        assertEquals("model.int8.onnx", pack.file.name)
        assertEquals(4, pack.details.layers)
        assertEquals(256, pack.details.width)
        assertEquals("Tiny", pack.details.sizeName)
        assertEquals("INT8", pack.details.format)
        assertEquals(hash, pack.details.sha256)
        assertEquals("词", pack.tokens.last())
        pack.file.writeBytes(byteArrayOf(3))
        assertTrue(runCatching { ModelPackage.read(stage) }.isFailure)
    }

    @Test fun acceleratorPolicyKeepsCpuSelectableAndFp32OnTheCompatiblePath() {
        assertEquals(listOf(Gpu, Cpu), Gpu.candidates(true))
        assertEquals(listOf(Npu, Gpu, Cpu), Npu.candidates(true))
        assertEquals(listOf(Cpu), Cpu.candidates(true))
        ModelDevice.entries.forEach { assertEquals(listOf(Cpu), it.candidates(false)) }
        assertEquals(listOf(0, 1, 2), listOf(Cpu, Gpu, Npu).map { it.nativeId })
    }

    @Test fun networkImportRequiresHttpsHostNoCredentialsAndAFullHexDigest() {
        assertTrue(validModelUrl("https://example.org/keyboards/small.zip?revision=3"))
        for (link in listOf("http://example.org", "https://", "https://user@example.org",
            "https://example.org:80000", "file:///tmp/model.zip", "https://example.org/bad path")) {
            assertFalse(validModelUrl(link))
        }
        assertTrue(modelChecksum.matches("09Af".repeat(16)))
        assertFalse(modelChecksum.matches("f".repeat(63)))
        assertFalse(modelChecksum.matches("g".repeat(64)))
    }

    @Test fun delayedSurroundingReadCannotCrossCursorOrBindingChanges() = runBlocking {
        val editor = ModelEditor { null }
        editor.bind(true)
        editor.surrounding = { editor.touches.incrementAndGet(); CursorText("旧","位置") }
        assertNull(editor.read(true))
        editor.surrounding = { editor.bind(false); CursorText("旧","输入框") }
        assertNull(editor.read(true))
        editor.invalidate()
        editor.surrounding = { error("invalidated connection") }
        assertNull(editor.read(true))
    }
}
