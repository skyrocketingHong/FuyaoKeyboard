// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.lm

import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test

class PersonalDataTest {
    private val a = newSource()
    private val b = newSource()
    private val nine = learningId("九点")
    private val hotel = learningId("酒店")
    private val ctx = learningId("改到")
    private fun row(n: Long, src: String = a) = Receipt(Stamp(n,src),n,nine,ctx,hotel,2)
    private fun diverse(n: Long) = if (n % 2 == 0L) row(n) else row(n).copy(
        word = learningId("校车"), rival = learningId("小车")
    )
    @Test fun idempotentMergeAndRemovalBarriers() {
        val first = Ledger(receipts=listOf(row(1)))
        val second = Ledger(receipts=listOf(row(1,b)))
        val joined = first.merge(second)
        assertEquals(joined, second.merge(first))
        assertEquals(joined,joined.merge(first).merge(second))
        assertEquals(2,joined.receipts.size)
        val deleted = Ledger(Preferences().change(nine,Choice.Delete,Stamp(2,a)))
        assertTrue(deleted.merge(joined).receipts.isEmpty())
        val relearned = Ledger(deleted.preferences.change(nine,Choice.Normal,Stamp(3,a)),listOf(row(3)))
        assertEquals(relearned,joined.merge(relearned))
        val cleared = Ledger(Preferences(cleared=Stamp(4,b)))
        assertEquals(cleared,cleared.merge(relearned))
        assertThrows(IllegalArgumentException::class.java) { first.merge(Ledger(receipts=listOf(row(1).copy(position=3)))) }
        assertThrows(IllegalArgumentException::class.java) { first.merge(Ledger(receipts=listOf(row(2).copy(word="raw")))) }
    }
    @Test fun holdoutAndRegression() {
        val samples = (1L..50).map(::diverse)
        val winner = requireNotNull(fitPersonal(samples,null) {})
        assertTrue(winner.passed)
        assertEquals(10,winner.validation)
        assertTrue(winner.score(nine,ctx) > winner.score(hotel,ctx))
        val reversed = samples.take(40) + samples.drop(40).map { it.copy(word=it.rival,rival=it.word) }
        val failed = requireNotNull(fitPersonal(reversed,null) {})
        assertFalse(failed.passed)
        assertEquals(winner.weights, failed.weights)
        assertNull(fitPersonal(samples.take(3),winner) {})
        assertThrows(InterruptedException::class.java) { fitPersonal(samples,null) { throw InterruptedException() } }
    }
    @Test fun historyDoesNotDoubleCountOrInventData() {
        val prefs = Preferences(legacy=mapOf(nine to 7))
        val scores = PersonalScores(prefs)
        assertEquals(scores.bonus(nine,ctx,7,null),scores.bonus(nine,ctx,0,null),0.0001)
        val json = Json.encodeToString(Ledger(prefs))
        assertFalse(json.contains("九点"))
        assertEquals(prefs,Json.decodeFromString<Ledger>(json).preferences)
        assertTrue(PersonalScores(prefs.change(nine,Choice.Pin,Stamp(1,a))).bonus(nine,ctx,0,null)>10)
        assertFalse(dictionaryTerm("验证码1234"))
    }

    @Test fun backspaceNeedsCursorConfirmationAndWithdrawsPositiveTrainingPairs() {
        val learning = CommitLearning { _: String, _: String -> }
        learning.waitForDeletion(5,nine)
        assertNull(learning.confirmedDeletion(5,5,5,5))
        assertNull(learning.confirmedDeletion(5,5,4,4))
        learning.waitForDeletion(5,nine)
        learning.reset()
        assertNull(learning.confirmedDeletion(5,5,4,4))
        learning.waitForDeletion(5,nine)
        assertEquals(nine, learning.confirmedDeletion(5,5,4,4))
        val old = row(2)
        assertEquals(listOf(row(1)), personalPairs(listOf(row(1), old, old.copy(key=Stamp(3,a),undo=true))))
    }

    @Test fun evictionAndPinningDoNotRequireRetraining() {
        val scores = PersonalScores(Preferences())
        val event = row(1).copy(time=System.currentTimeMillis())
        scores.add(event)
        scores.add(event.copy(key=Stamp(2,a)))
        scores.remove(event)
        assertEquals(1,scores.count(nine))
        scores.preferences = scores.preferences.change(nine,Choice.Pin,Stamp(3,a))
        assertEquals(20.0,scores.bonus(nine,ctx,0,null),0.0)
        scores.preferences = scores.preferences.change(nine,Choice.Normal,Stamp(4,a))
        assertEquals(1,scores.count(nine))
        scores.remove(event.copy(key=Stamp(2,a)))
        assertEquals(0,scores.count(nine))
    }

    @Test fun contextualLearningRequiresAConfirmedPredictionAndForgetsTheSession() {
        val events = mutableListOf<LearnFeedback?>()
        val learning = CommitLearning { _, _, event -> events.add(event) }
        val picked = LearnFeedback("schema", "dict", "", 2, "测试", prediction = true)
        learning.delivered("准备开会", true, true, ModelAccess.Context)
        learning.delivered("明天", true, true, ModelAccess.Context, picked)
        assertEquals(predictionKey("准备开会"), events.last()?.priorKey)
        assertNotEquals(predictionKey("取消开会"), events.last()?.priorKey)
        learning.delivered("测试", false, true, ModelAccess.Context, picked)
        learning.delivered("明天", true, true, ModelAccess.Context, picked)
        assertEquals("", events.last()?.priorKey)
        learning.delivered("测试", true, true, ModelAccess.PredictionOnly, picked)
        assertEquals(3, events.size)
    }

    @Test fun neuralResidualSeparatesOppositePreferencesAndNeverFitsTheHoldout() {
        val x = predictionKey("提早改到")
        val y = predictionKey("临时改到")
        val data = (1L..600).map {
            if (it % 2L == 0L) row(it).copy(code = x)
            else row(it).copy(word = hotel, rival = nine, code = y)
        }
        val result = requireNotNull(fitPersonal(data, null) {})
        assertTrue(result.passed)
        assertEquals(2, result.format)
        assertTrue(result.score(nine, ctx, x) > result.score(hotel, ctx, x))
        assertTrue(result.score(nine, ctx, y) < result.score(hotel, ctx, y))
        assertEquals(120, result.validation)
        val persisted = Json.encodeToString(requireNotNull(result.network))
        val restored = Json.decodeFromString<PersonalNetwork>(persisted)
        assertEquals(result.network.score(nine, ctx, x), restored.score(nine, ctx, x), 1e-8)
        assertFalse(Json.encodeToString(result).contains("hidden"))
        val flipped = data.take(480) + data.drop(480).map { it.copy(word = it.rival, rival = it.word) }
        assertFalse(requireNotNull(fitPersonal(flipped, null) {}).passed)
        assertThrows(InterruptedException::class.java) {
            fitPersonal(data, null) { if (it == 85) throw InterruptedException() }
        }
    }

    @Test fun rollbackRequiresTwoFreshWindowsOfWorseChoices() {
        val old = requireNotNull(fitPersonal((1L..40).map(::diverse), null) {}).copy(version = 1)
        val active = old.copy(version = 2, weights = old.weights.mapValues { -it.value })
        val versions = listOf(active, old)
        val fresh = (3L..102).map { row(it) }
        assertTrue(preferPrevious(fresh, versions))
        assertFalse(preferPrevious(fresh.drop(1), versions))
        assertFalse(preferPrevious(fresh.take(50) + fresh.drop(50).map {
            it.copy(word = hotel, rival = nine)
        }, versions))
        assertFalse(preferPrevious(fresh, listOf(active.copy(version = 101), old)))
    }

    @Test fun clearingLinksSanitizesOldPeersAndPreservesTypingCounts() {
        val data = Ledger(receipts=listOf(row(1).copy(mixed=nine+ctx, code=ctx, prediction=true),
            row(2).copy(code=nine, prediction=false)))
        val clean = data.withoutAssociations(Stamp(3,a))
        assertEquals(clean, data.merge(clean))
        assertEquals(clean, clean.merge(data))
        assertTrue(clean.receipts.all { it.context.isEmpty() && it.mixed.isEmpty() })
        assertEquals(listOf("",nine), clean.receipts.map { it.code })
        val scores = PersonalScores(clean.preferences)
        clean.receipts.forEach(scores::add)
        assertEquals(2, scores.count(nine))
        assertTrue(scores.endings(ctx).isEmpty())
    }

    @Test fun rejectedInputCannotSupplyTheNextContextAndEventsAreDistinct() {
        val results = mutableListOf<String>()
        val learning = CommitLearning { prior, _ -> results.add(prior) }
        val choice = LearnFeedback("full","main","jiudian",2,"酒店")
        learning.delivered("九点",true,true,ModelAccess.Context,choice)
        val first = learning.lastId
        learning.delivered("敏感1234",true,true,ModelAccess.Context,choice)
        assertNull(learning.lastId)
        learning.delivered("九点",true,true,ModelAccess.Context,choice)
        assertNotEquals(first, learning.lastId)
        assertEquals(listOf("",""), results)
    }

    @Test fun partialEditWithdrawsWithoutPenalizingTheWholeSelection() {
        val selected = row(1)
        val partial = selected.copy(key=Stamp(2,a),undo=true,undoOf=selected.key,partial=true)
        val scores = PersonalScores(Preferences())
        scores.add(selected)
        scores.add(partial)
        assertEquals(0,scores.count(nine))
        assertTrue(effectiveReceipts(listOf(selected,partial)).isEmpty())
        val pairs = (1L..22).map(::diverse)
        val fit = requireNotNull(fitPersonal(pairs,null) {})
        assertTrue(fit.hasEvidence(pairs + row(23)))
        assertFalse(fit.hasEvidence(pairs.drop(1)))
    }

    @Test fun onlyShortConfirmedModelNamesPassTheNumberException() {
        for (term in listOf("M20S","RM65","ROS2","H264","YOLOv8","Android17","RM65机械臂")) {
            assertFalse(acceptableCommit(term))
            assertTrue(acceptableCommit(term,true))
            assertTrue(dictionaryTerm(term))
        }
        for (term in listOf("OTP123","PIN12","验证码1234","13800138000","A123456","123456789012345678",
            "a@b.com","www.test.com","https://a.cn","password","token_abcdef","Bearer=abc")) {
            assertFalse(acceptableCommit(term,true))
        }
    }

    @Test fun retainedInputCannotIncludeDraftTextAndCannotCountTwice() {
        val trail = EditTrail()
        var cursor = 4
        for ((word,code) in listOf("电力" to "dianli","巡检" to "xunjian","机器人" to "jiqiren")) {
            val feedback = LearnFeedback("full","main",code,1,word).also { it.eventId = newSource() }
            trail.append(cursor,word,feedback)
            cursor += word.length
        }
        assertTrue(trail.snapshot(cursor).isEmpty())
        assertFalse(trail.verify(cursor,"原草稿不同"))
        assertTrue(trail.verify(cursor,"已有草稿电力巡检机器人"))
        val kept = trail.snapshot(cursor)
        val words = compounds(kept,null)
        assertEquals(setOf("电力巡检","巡检机器人","电力巡检机器人"), words.map { it.word }.toSet())
        assertEquals("dianlixunjianjiqiren",words.last().code)
        kept.forEach { it.combined = true }
        assertTrue(compounds(kept,null).isEmpty())
        trail.edited(cursor-1)
        assertTrue(trail.snapshot(cursor).isEmpty())
        assertTrue(trail.snapshot(cursor-1).isEmpty())
    }

    @Test fun aFailedOrIneligibleActionNeverReinforcesOrResends() {
        var actions = 0
        var signals = 0
        submitOnce(true,{ actions++; false }) { signals++ }
        submitOnce(false,{ actions++; true }) { signals++ }
        assertEquals(2,actions)
        assertEquals(0,signals)
        submitOnce(true,{ actions++; true }) { signals++ }
        assertEquals(3,actions)
        assertEquals(1,signals)
        val base = row(1)
        val sent = Receipt(Stamp(2,a),2,base.word,retained=base.key)
        assertEquals(listOf(base),effectiveReceipts(listOf(base,sent)))
        val score = PersonalScores(Preferences())
        score.add(base)
        score.add(sent)
        assertEquals(1,score.count(base.word))
    }

    @Test fun repeatedWordsAndEditsKeepOnlyContiguousConfirmedChoices() {
        val trail = EditTrail()
        fun add(at: Int, word: String) {
            val selection = LearnFeedback("full","main","",1,word).also { it.eventId = newSource() }
            trail.append(at,word,selection)
        }
        add(0,"下午")
        add(2,"三点")
        trail.edited(3)
        trail.edited(2)
        add(2,"四点")
        assertTrue(trail.verify(4,"下午四点"))
        assertEquals(listOf("下午四点"),compounds(trail.snapshot(4),null).map { it.word })
        add(10,"四点")
        assertTrue(trail.verify(12,"其他文字四点"))
        assertEquals(1,trail.snapshot(12).size)
        trail.clear()
        assertTrue(trail.snapshot(12).isEmpty())
    }

    @Test fun repeatedConfirmedFirstChoicesAreGuardsNotNegativePairs() {
        val pairs = (1L..20).map { diverse(it).copy(code = ctx) }
        val first = (21L..23).map { row(it).copy(word = hotel, position = 1, rival = "", code = ctx) }
        assertEquals(pairs, personalPairs(pairs + first))
        assertFalse(requireNotNull(fitPersonal(pairs + first, null) {}).passed)
        assertTrue(requireNotNull(fitPersonal(pairs + first.map { it.copy(position = 0) }, null) {}).passed)
    }

    @Test fun repeatedWordOrReplayedReceiptCannotFillTheTrainingAndValidationWindows() {
        assertNull(fitPersonal((1L..100).map { row(it) }, null) {})
        assertNull(fitPersonal(List(20) { diverse((it % 4).toLong() + 1) }, null) {})
        assertNull(fitPersonal((1L..16).map(::diverse) + (17L..20).map { row(it) }, null) {})
        val eligible = (1L..8).map(::diverse)
        val fit = requireNotNull(fitPersonal(eligible, null) {})
        assertTrue(fit.weights.values.all { kotlin.math.abs(it) <= 1.0 / 3 })
        val trainingOnly = eligible.take(4) + eligible.drop(4).map { it.copy(word = it.rival, rival = it.word) }
        assertEquals(fit.weights, requireNotNull(fitPersonal(trainingOnly, null) {}).weights)
    }

    @Test fun scheduleUsesOnlyActiveChoicesAndRespectsCooldown() {
        val first = (1L..500).map { row(it).copy(position=1,rival="") }
        assertTrue(personalPairs(first).isEmpty())
        val choices = (501L..520).map(::diverse)
        assertNull(fitPersonal(first + choices.take(7),null) {})
        val early = requireNotNull(fitPersonal(first + choices.take(8), null) {})
        assertTrue(early.passed)
        assertEquals(4, early.samples)
        assertEquals(4, early.validation)
        val ledger = Ledger(receipts = choices.take(8))
        val saved = PersonalBackup(2, ledger, emptyMap(), listOf(early), "zh-Hans")
        assertEquals(1, PersonalBackup.decode(saved.encode()).compatibleVersions(ledger).size)
        val trained = requireNotNull(fitPersonal(first+choices,null) {})
        assertEquals(16,trained.samples)
        assertEquals(4,trained.validation)
        assertEquals(4,trained.correctAfter)
        assertEquals(AUTO_INTERVAL-1,trainingDelay(100,101))
        assertEquals(0L,trainingDelay(100,100+AUTO_INTERVAL))
        assertEquals(0L,trainingDelay(0,101))
        assertEquals(trained.evidenceHash,evidenceHash(personalPairs(choices+first)))
    }
}
