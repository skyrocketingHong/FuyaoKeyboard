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
        val samples = (1L..50).map { row(it) }
        val winner = requireNotNull(fitPersonal(samples,null) {})
        assertTrue(winner.passed)
        assertEquals(10,winner.validation)
        assertTrue(winner.score(nine,ctx) > winner.score(hotel,ctx))
        val reversed = samples.take(40) + samples.drop(40).map { it.copy(word=hotel,rival=nine) }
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
}
