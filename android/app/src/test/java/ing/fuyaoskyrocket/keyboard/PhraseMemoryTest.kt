// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard

import ing.fuyaoskyrocket.keyboard.core.CandidateWord
import ing.fuyaoskyrocket.keyboard.lm.*
import java.io.File
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class PhraseMemoryTest {
    @get:Rule val temp = TemporaryFolder()
    private val source = newSource()
    private val words = mutableMapOf<String, String>()
    private val prefix = "这次的测试"
    private val phrase = "圆满成功"
    private val sentence = prefix + phrase
    private val spelling = "zhecideceshiyuanmanchenggong"
    private val dictionary by lazy {
        val folder = temp.newFolder()
        File(folder, "cn_dicts").mkdir()
        File(folder, "cn_dicts/base.dict.yaml").writeText(
            "这次\tzhe ci\t1500\n的\tde\t5000\n测试\tce shi\t2500\n圆满\tyuan man\t1000\n成功\tcheng gong\t4000\n圆满成功\tyuan man cheng gong\t3000\n")
        PinyinLexicon.load(folder)
    }

    private fun event(n: Long, text: String, prior: String = "", code: String = "", parent: Stamp? = null,
                      epoch: Stamp? = Stamp(), src: String = source): Receipt {
        val id = learningId(text)
        words[id] = text
        val pick = LearnFeedback("full", "main", code, 1, text)
        return Receipt(Stamp(n, src), n, id, position = 1,
            memory = PhraseEvidence.learn(text, prior, pick, dictionary, epoch, parent))
    }

    private fun build(ledger: Ledger) = PhraseMemory(ledger.preferences).apply {
        ledger.receipts.forEach { add(it, words) }
    }

    @Test fun oneSentenceRecallsTheSuffixButShortContextsRequireIndependentEvidence() {
        val row = event(1, sentence, code = spelling)
        row.validate()
        val index = build(Ledger(receipts = listOf(row)))
        assertTrue(index.next(prefix).any { it.text == phrase && it.exact && it.count == 1 })
        assertTrue(index.next(prefix + "圆满").any { it.text == "成功" })
        assertTrue(index.next("测试").isEmpty())
        assertTrue(index.next("另一个测试").isEmpty())
        assertTrue(index.next(prefix + "。").isEmpty())
        assertTrue(index.lookup("full","main",spelling,spelling).any { it.text == sentence && it.count == 1 })
        assertEquals(sentence,index.lookup("full","main","zcdcsymcg","zcdcsymcg").single().text)
        assertEquals(phrase,index.lookup("full","main","ymcg","ymcg").single().text)
        assertTrue(index.lookup("wubi","other",spelling,null).isEmpty())
        index.add(row, words)
        assertTrue(index.next("测试").isEmpty())
        index.add(event(2,sentence),words)
        assertEquals(2,index.next("测试").single().count)
    }

    @Test fun confirmedAdjacentCommitsCanBeCombinedAndRevokedAtTheirSource() {
        val head = event(1,"圆满",prefix, "abcd")
        val tail = event(2,"成功",prefix + "圆满",parent=head.key)
        val index = build(Ledger(receipts = listOf(head,tail)))
        assertTrue(index.next(prefix).any { it.text == phrase })
        assertEquals("圆满",index.lookup("full","main","abcd",null).single().text)
        assertTrue(index.lookup("other","main","abcd",null).isEmpty())
        index.add(tail.copy(key=Stamp(3,source), undo=true, undoOf=tail.key, memory=null), words)
        assertEquals(listOf("圆满"),index.next(prefix).map { it.text })
        assertTrue(index.next(prefix + "圆满").isEmpty())
        index.remove(head.key)
        assertEquals(0, index.associations)
        val separate = build(Ledger(receipts = listOf(head,event(3,"成功",prefix+"圆满"))))
        assertFalse(separate.next(prefix).any { it.text == phrase })
    }

    @Test fun longContextUsesOnlySuccessfulConsecutiveCommitsAndNeverCrossesFields() {
        val recorded = mutableListOf<String>()
        val learn = CommitLearning { context, _, _ -> recorded.add(context) }
        val text = "提交前开展测试".repeat(7)
        learn.delivered(text,true,true,ModelAccess.Context)
        learn.delivered(phrase,true,true,ModelAccess.Context)
        assertEquals(text.takeLast(32), recorded.last())
        val r = event(1,phrase,recorded.last())
        assertEquals(5,r.memory!!.prefixes.size)
        learn.delivered("未上屏",false,true,ModelAccess.Context)
        learn.delivered("验证",true,true,ModelAccess.Context)
        assertEquals("",recorded.last())
        val noAssociation = build(Ledger(receipts=listOf(event(2,sentence,epoch=null))))
        assertTrue(noAssociation.next(prefix).isEmpty())
    }

    @Test fun reimportKeepsTheSameSourceOnceAndDeletionAndAssociationClearSurviveReplay() {
        val row = event(1, sentence, code=spelling)
        val data = Ledger(receipts=listOf(row))
        val learning = PersonalBackup(2,data,emptyMap(),emptyList(),"zh-Hans").encode()
        val json = learning.decodeToString()
        assertFalse(json.contains(prefix))
        assertFalse(json.contains(phrase))
        assertFalse(json.contains(spelling))
        val copy = PersonalBackup.decode(learning).ledger
        val joined = data.merge(copy)
        assertEquals(1,build(joined).next(prefix).single().count)
        val other = event(1,sentence,src=newSource())
        assertEquals(2,build(joined.merge(Ledger(receipts=listOf(other)))).next(prefix).single().count)
        val reset = Preferences(associationEpoch=Stamp(2,source))
        val merged = Ledger(reset,joined.receipts).merge(copy)
        assertEquals(0,build(merged).associations)
        assertEquals(sentence,build(merged).lookup("full","main",spelling,null).single().text)
        assertTrue(build(merged.copy(receipts=merged.receipts+event(3,sentence,epoch=reset.associationEpoch)))
            .next(prefix).any { it.text == phrase })
        for (choice in listOf(Choice.Ignore,Choice.Delete)) {
            val rule = Preferences().change(row.word,choice,Stamp(4,source))
            assertEquals(0,build(Ledger(rule).merge(joined)).associations)
            val suffixRule = Preferences().change(learningId(phrase),choice,Stamp(4,source))
            assertTrue(build(Ledger(suffixRule).merge(joined)).next(prefix).isEmpty())
        }
        assertThrows(IllegalArgumentException::class.java) {
            row.copy(memory = row.memory!!.copy(actual=spelling)).validate()
        }
        assertThrows(IllegalArgumentException::class.java) {
            row.copy(key=Stamp(3,source), undo=true, undoOf=other.key).validate()
        }
    }

    @Test fun independentRecallSurvivesAPredictedStopAndPreservesNativeIdentity() {
        val hits = listOf(Recall(phrase,true,1), Recall("操作完成",false,3))
        val scores = mapOf(phrase to -3f, "操作完成" to -2f)
        assertEquals(listOf("。",phrase),
            orderContinuations(listOf(Prediction("。",0.0)),null,hits,scores) { 0.0 })
        assertEquals(listOf("。"),
            orderContinuations(listOf(Prediction("。",0.0)),null,hits.drop(1),scores) { 0.0 })
        val many = List(16) { Prediction("候选$it", -0.01*it) }
        val visible = orderContinuations(many,null,hits,scores) { 0.0 }
        assertEquals(16,visible.distinct().size)
        assertTrue(phrase in visible)
        assertEquals(many.first().text,visible.first())
        val base = arrayOf(CandidateWord("1","圆满", ""))
        val order = checkNotNull(rankCandidates(base,prefix,mapOf("圆满" to -9f,phrase to -0.3f),
            emptyMap(),listOf(phrase),emptyList(),true,personalPaths=setOf(phrase)) { 0.0 })
        assertEquals(0,order.engineIndex(0))
        assertNull(order.engineIndex(1))
        assertEquals(phrase,order.words[1].text)
        assertTrue(order.items[1].requiresTap)
    }
}
