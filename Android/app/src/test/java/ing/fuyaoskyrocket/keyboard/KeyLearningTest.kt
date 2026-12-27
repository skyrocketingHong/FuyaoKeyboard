// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard

import ing.fuyaoskyrocket.keyboard.lm.*
import ing.fuyaoskyrocket.keyboard.core.CandidateWord
import ing.fuyaoskyrocket.keyboard.rime.RimeConfigLeaf
import ing.fuyaoskyrocket.keyboard.rime.RimeConfigValueType
import ing.fuyaoskyrocket.keyboard.rime.RimeMenuSwitch
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class KeyLearningTest {
    @get:Rule val temp = TemporaryFolder()
    private val point = KeyTap(0, 3, 0)

    private fun lexicon(): PinyinLexicon {
        val dir = temp.newFolder()
        dir.resolve("cn_dicts").mkdir()
        dir.resolve("cn_dicts/base.dict.yaml").writeText(
            "你好\tni hao\t3000\n你包\tni bao\t3000\n早上\tzao shang\t1000\n" +
                "中国\tzhong guo\t3000\n人民\tren min\t2000\n测试\tce shi\t2500\n")
        return PinyinLexicon.load(dir)
    }

    private fun rules(vararg algebra: String) = FuzzyPinyin.from(algebra.mapIndexed { i, value ->
        RimeConfigLeaf("/speller/algebra/@$i", RimeConfigValueType.STRING, value)
    })
    private fun switches(on: Boolean) = listOf(RimeMenuSwitch("fuzzy_pinyin", emptyList(),
        listOf("标准","模糊"), if (on) 1 else 0, ""))

    // FuyaoRime overlay/fuyao_rime.custom.yaml, speller/algebra/+. Keep this fixture
    // self-contained so a Keyboard checkout does not need a deployed Rime directory.
    private val fullPinyinRules = listOf(
        "derive/^([zcs])h/$1/",
        "derive/^([zcs])([^h])/$1h$2/",
        "derive/^l/n/",
        "derive/^n/l/",
        "derive/eng$/en/",
        "derive/en$/eng/",
        "derive/in$/ing/",
        "derive/ing$/in/",
        "derive/on$/ong/",
        "derive/ong$/on/",
        "derive/un$/uen/",
        "derive/ui$/uei/",
        "derive/iu$/iou/",
    )

    @Test fun fuyaoAliasesAreDirectionalAndIndependentOfAnOptionalSwitch() {
        val active = rules(*fullPinyinRules.toTypedArray()).effective(emptyList())
        for ((reading, alias) in listOf("zhong" to "zong", "chuan" to "cuan", "shi" to "si",
            "lan" to "nan", "zhen" to "zheng", "lin" to "ling", "dong" to "don")) {
            assertTrue(reading, active.equivalent(alias, reading))
            assertTrue(alias, active.equivalent(reading, alias))
        }
        for ((reading, alias) in listOf("dun" to "duen", "gui" to "guei", "liu" to "liou")) {
            assertTrue(reading, active.equivalent(alias, reading))
            assertFalse(alias, active.equivalent(reading, alias))
        }
        assertTrue(active.equivalent("zonlin", "zhong ning"))
        assertFalse(active.equivalent("fang", "hang"))
        assertFalse(active.equivalent("fang", "fan"))
        val partial = rules(*fullPinyinRules.filterNot { it == "derive/in$/ing/" }.toTypedArray())
        assertFalse(partial.equivalent("ming", "min"))
        assertTrue(partial.equivalent("min", "ming"))
        val options = RimeMenuSwitch("dialect", listOf("normal", "mohu"), listOf("标准", "模糊"), 1, "")
        assertFalse(partial.effective(listOf(options.copy(index = 0))).active)
        assertSame(partial, partial.effective(listOf(options)))
        assertFalse(FuzzyPinyin.None.effective(listOf(options)).active)
        assertFalse(rules("derive/^(a+)+$/n/").effective(switches(true)).active)
    }

    @Test fun nextCompositionKeepsOnlyTheIdenticalFreshFirstTap() {
        val trace = KeyTrace()
        trace.press('n', point)
        trace.clear(firstTap = 'n')
        "igao".forEach { trace.press(it, point) }
        val evidence = trace.evidence("nigao", FuzzyPinyin.None, KeyStatistics())!!
        assertNotNull(evidence.update(KeyEdit(0, "n>m")))
        assertNull(evidence.update(KeyEdit(5, "o>i")))
        assertNotNull(evidence.update(KeyEdit(5, ">i")))
        trace.clear(firstTap = 'n')
        assertFalse(trace.hasTaps())
        trace.press('g', point)
        trace.clear(firstTap = 'h')
        assertFalse(trace.hasTaps())
        trace.press('n', point)
        trace.clear()
        trace.press('i', point)
        assertNull(trace.evidence("ni", FuzzyPinyin.None, KeyStatistics()))
    }

    @Test fun onlySinglePhysicalBackspaceCanContributeToManualReplacement() {
        for (other in listOf(null, ' ', '\n', '!', '1')) {
            val trace = KeyTrace()
            "nig".forEach { trace.press(it, point) }
            trace.press(other, point)
            "hao".forEach { trace.press(it, point) }
            assertNull(trace.evidence("nihao", FuzzyPinyin.None, KeyStatistics()))
        }
        val trace = KeyTrace()
        trace.press('g', point)
        trace.press('\b', point)
        "hao".forEach { trace.press(it, point) }
        assertNull(trace.evidence("hao", FuzzyPinyin.None, KeyStatistics())!!.update(null))
        trace.clear()
        "nigg".forEach { trace.press(it, point) }
        repeat(2) { trace.press('\b', point) }
        "hao".forEach { trace.press(it, point) }
        assertNull(trace.evidence("nihao", FuzzyPinyin.None, KeyStatistics()))
        "nig".forEach { trace.press(it, point) }
        trace.press('\b', null)
        assertFalse(trace.hasTaps())
        "nihao".forEach { trace.press(it, point) }
        trace.press('\b', point)
        trace.press('o', point)
        val evidence = trace.evidence("nihao", FuzzyPinyin.None, KeyStatistics())!!
        assertNull(evidence.update(null))
        assertNull(evidence.update(KeyEdit(1, "i>o")))
    }

    @Test fun repeatedLettersCountOnePatternWithoutAttributingEitherContact() {
        val raw = "nihaao"
        val trace = KeyTrace()
        raw.forEach { trace.press(it, point) }
        val evidence = trace.evidence(raw, FuzzyPinyin.None, KeyStatistics())!!
        val edit = lexicon().repairs(raw, evidence = evidence).recalled.single { it.text == "你好" }.keyEdit!!
        assertEquals("aa>a", edit.pattern)
        val update = evidence.update(edit)!!
        assertNull(update.tap)
        assertEquals(KeyUpdate.of(KeyEdit(3, "aa>a"), point).bucket, update.bucket)
        assertNull(evidence.update(null))
    }

    @Test fun shortcutsRespectTapOnlyAndPredictionBoundaries() {
        val native = LocalWord(CandidateWord("", "你好", ""), 0)
        val correction = LocalWord(CandidateWord("", "你号", ""), null, correction = true)
        val recall = LocalWord(CandidateWord("", "拟好", ""), null, requiresTap = true)
        val menu = LocalOrder(listOf(native, correction, recall), 1)
        assertTrue(menu.canConfirmFirst)
        assertFalse(menu.canConfirmImplicitly(1))
        assertFalse(menu.canConfirmImplicitly(2))
        assertFalse(LocalOrder(listOf(native), 0, predictions = true).canConfirmImplicitly(0))
        assertFalse(LocalOrder(listOf(recall), 0).canConfirmFirst)
        assertTrue(LocalOrder(listOf(native, native.copy(engineIndex = 1)), 2).canConfirmImplicitly(1))
    }

    @Test fun activeRulesRespectDirectionAndSyllableBoundaries() {
        val fuzzy = rules("derive/^([zcs])h/$1/", "fuzz/([aei])n$/$1ng/")
        assertTrue(fuzzy.equivalent("zongguo","zhong guo"))
        assertTrue(fuzzy.equivalent("renming","ren min"))
        assertFalse(fuzzy.equivalent("zhaoshang","zao shang"))
        assertFalse(fuzzy.equivalent("nigao","ni hao"))
        assertFalse(fuzzy.equivalent("zhongguo","zhong guo"))
        assertFalse(rules("derive/^zh/$9/","fuzz/(/x/").active)
    }

    @Test fun switchAndSchemaChangesRestoreNormalCorrections() {
        val dict = lexicon()
        val fuzzy = rules("derive/^zh/z/", "fuzz/in$/ing/")
        for ((raw, word) in listOf("zongguo" to "中国", "renming" to "人民")) {
            val normal = dict.repairs(raw, evidence = KeyEvidence(fuzzy.effective(switches(false))))
            assertTrue(normal.recalled.any { it.text == word })
            assertFalse(normal.nativeAlias)
            val shielded = dict.repairs(raw, evidence = KeyEvidence(fuzzy.effective(switches(true))))
            assertTrue(shielded.nativeAlias)
            assertFalse(shielded.recalled.any { it.text == word })
            val other = dict.repairs(raw, evidence = KeyEvidence(rules("derive/^l/n/")))
            assertTrue(other.recalled.any { it.text == word })
        }
        assertFalse(FuzzyPinyin.None.effective(switches(true)).active)
        assertFalse(FuzzyPinyin.None.effective(switches(false)).active)
    }

    @Test fun configuredAliasesCanApplyToSeveralSyllablesAndNeverRunSchemaRegexes() {
        val fuzzy = rules("derive/^([zcs])h/$1/", "derive/^([zcs])([^h])/$1h$2/", "derive/ong$/on/")
        assertTrue(fuzzy.equivalent("zoncuan","zhong chuan"))
        assertTrue(fuzzy.equivalent("zhongchuan","zong cuan"))
        assertFalse(fuzzy.equivalent("zhhongguo","zhong guo"))
        assertTrue(lexicon().nativeAlias("zonguo","中国",fuzzy))
        val unsafe = rules("derive/^(a+)+$/n/", "fuzz/^(a|aa)*$/l/", "derive/^([zcs])h/$9/",
            "derive/^([zcs])h/$1$1/", "derive/^[a-z].*/h/", "derive/^n/$9/")
        assertFalse(unsafe.active)
        assertFalse(unsafe.equivalent("ni", "li"))
    }

    @Test fun nativeFuzzyWinnerSurvivesHighFrequencyAlternativeEvenWithCorrectionDisabled() {
        val folder = temp.newFolder()
        folder.resolve("cn_dicts").mkdir()
        folder.resolve("cn_dicts/base.dict.yaml").writeText(
            "中国\tzhong guo\t5000\n总国\tzong guo\t9000\n人民\tren min\t3000\n")
        val dict = PinyinLexicon.load(folder)
        val fuzzy = rules("derive/^zh/z/","derive/in$/ing/")
        assertTrue(dict.nativeAlias("zongguorenming","中国人民",fuzzy))
        assertFalse(dict.nativeAlias("zongguo","总国",fuzzy))
        val base = arrayOf(CandidateWord("", "中国", ""), CandidateWord("", "总国", ""))
        val model = CharacterModel(listOf("<pad>","<unk>","<bos>","<eos>","中","国","总"),128) { _, n, _ ->
            FloatArray(n) { if (it == 0) -8f else -1f }
        }
        fun rank(correct: Boolean, rules: FuzzyPinyin) = LocalCandidates.rankWith(model, "中", "zongguo",
            base, dict, false, correct, { if (it == "总国") 2.0 else 0.0 }, { 0.0 },
            keyEvidence = KeyEvidence(rules))
        for (correct in listOf(false,true)) {
            assertNull(rank(correct,fuzzy))
            assertEquals("总国",rank(correct,rules("derive/^l/n/"))?.words?.first()?.text)
        }
    }

    @Test fun unrelatedRulesDoNotSuppressAnActualManualCorrection() {
        val trace = KeyTrace()
        "nig".forEach { trace.press(it,point) }
        trace.press('\b',point)
        "hao".forEach { trace.press(it,point) }
        val unrelated = rules("derive/^zh/z/", "derive/in$/ing/")
        val evidence = trace.evidence("nihao",unrelated,KeyStatistics(),"ni hao")!!
        assertNotNull(evidence.update(null))
        assertNull(evidence.update(KeyEdit(2,"h>g")))
        val alias = rules("derive/^h/g/")
        assertNull(trace.evidence("nihao",alias,KeyStatistics(),"ni hao")!!.update(null))
        assertFalse(alias.explainsReplacement("zhongguo","zhong guo",KeyEdit(1,"g>h")))
        assertTrue(alias.explainsReplacement("nihao","ni hao",KeyEdit(2,"g>h")))
    }

    @Test fun oneTapIsNotAnErrorProfileAndSlotsAreNormalized() {
        assertNull(KeyTap.from(Float.NaN,4f,30,30,false,false))
        assertNull(KeyTap.from(4f,4f,0,30,false,false))
        val tap = KeyTap.from(70f,20f,80,40,false,false)!!
        assertEquals(3, tap.dx)
        assertEquals(0, tap.dy)
        val edit = KeyEdit(2,"g>h")
        val hit = KeyUpdate.of(edit, tap)
        val once = KeyStatistics().add(hit)
        assertEquals(0.0, once.bonus(hit), 0.0)
        val observed = once.add(hit).add(hit)
        assertTrue(observed.bonus(hit) > observed.bonus(KeyUpdate.of(edit, KeyTap(0,-3,0))))
        for (layout in 1..3) assertEquals(0.0,observed.bonus(KeyUpdate.of(edit, KeyTap(layout,3,0))),0.0)
        assertEquals(0.0,observed.bonus(KeyUpdate.of(KeyEdit(2,"h>g"), tap)),0.0)
    }

    @Test fun correctionsUseExactPositionAndRemainTapOnly() {
        val dict = lexicon()
        val trace = KeyTrace()
        "nigao".forEach { trace.press(it, point) }
        val before = dict.repairs("nigao")
        val edit = before.recalled.single { it.text == "你好" }.keyEdit!!
        assertEquals(KeyEdit(2,"g>h"), edit)
        val sample = trace.evidence("nigao", FuzzyPinyin.None, KeyStatistics())!!.update(edit)!!
        val learned = (1..12).fold(KeyStatistics()) { state, _ -> state.add(sample) }
        val evidence = trace.evidence("nigao", FuzzyPinyin.None, learned)
        val after = dict.repairs("nigao", evidence = evidence)
        assertEquals("你好",after.recalled.first().text)
        assertTrue(after.recalled.first().keyBonus in 0.01..0.6)
        assertTrue(after.shortlist(listOf("你好"), emptyList()) { 0.0 }.none { it.text == "你好" })
        assertTrue(dict.repairs("ceshi", evidence = evidence).recalled.isEmpty())
    }

    @Test fun acceptOnlyAlignedTapSequencesAndOneConfirmedReplacement() {
        val trace = KeyTrace()
        fun sample() = trace.evidence("nihao",FuzzyPinyin.None,KeyStatistics())?.update(null)
        "nig".forEach { trace.press(it,point) }
        trace.press('\b',point)
        "hao".forEach { trace.press(it,point) }
        assertEquals(KeyUpdate.of(KeyEdit(2,"g>h"),point).bucket,sample()!!.bucket)
        assertNull(trace.evidence("nihao",rules("derive/^h/g/"),KeyStatistics())!!.update(null))
        trace.clear()
        assertNull(sample())
        "ni".forEach { trace.press(it,point) }
        trace.press('h',null)
        "ao".forEach { trace.press(it,point) }
        assertNull(trace.evidence("nihao",FuzzyPinyin.None,KeyStatistics()))
        "nihao".forEach { trace.press(it,point) }
        assertNull(trace.evidence("nihao",FuzzyPinyin.None,null))
    }

    @Test fun confirmedDiagonalMisHitsFavorTheLearnedDirection() {
        fun at(x: Int, y: Int) = KeyUpdate.of(KeyEdit(2, "g>h"), KeyTap(0,x,y))
        val observed = (-3..3).fold(KeyStatistics()) { stats, x -> stats.add(at(x,x)) }
        assertTrue(observed.bonus(at(2,2)) > observed.bonus(at(2,-2)))
        assertEquals(observed.bonus(at(2,2)), KeyStatistics.decode(observed.encode()).bonus(at(2,2)), 0.0)
    }

    @Test fun calibrationIsBoundedAndContainsNoReplayHistory() {
        val hit = KeyUpdate.of(KeyEdit(2,"g>h"),point)
        val observations = (1..512).fold(KeyStatistics()) { state, _ -> state.add(hit) }
        val bytes = observations.encode()
        assertEquals(18,bytes.size)
        assertEquals(observations.bonus(hit),KeyStatistics.decode(bytes).bonus(hit),0.0)
        for (invalid in listOf(bytes.dropLast(1).toByteArray(), bytes + bytes.copyOfRange(4,18),
                bytes.copyOf().also { it[0] = 1 }, bytes.copyOf().also { it[4] = -1 })) {
            assertThrows(IllegalArgumentException::class.java) { KeyStatistics.decode(invalid) }
        }
    }

    @Test fun consistentRepeatedSubstitutionsOutweighScatteredContacts() {
        fun tap(x: Int) = KeyUpdate.of(KeyEdit(1,"g>h"),KeyTap(0,x,0))
        val concentrated = List(8) { tap(0) }.fold(KeyStatistics(),KeyStatistics::add)
        val scattered = List(8) { tap(if (it % 2 == 0) -3 else 3) }.fold(KeyStatistics(),KeyStatistics::add)
        assertTrue(concentrated.bonus(tap(0)) > scattered.bonus(tap(0)))
        assertTrue(concentrated.bonus(tap(0)) <= 0.6)
    }
}
