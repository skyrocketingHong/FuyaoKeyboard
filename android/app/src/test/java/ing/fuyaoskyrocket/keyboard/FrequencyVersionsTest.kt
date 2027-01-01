// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.lm

import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test

class FrequencyVersionsTest {
    private val word = learningId("巡检")
    private val other = wordId("english","robot")
    private val remote = learningId("联想")
    private fun version(time: Long, local: Int = 0, rime: Int = 0) = FrequencyModel(time,
        if (local > 0) FrequencyWeights.fit(mapOf(word to local)) else FrequencyWeights(),
        if (rime > 0) FrequencyWeights.fit(mapOf(remote to rime)) else FrequencyWeights())

    @Test fun selectionDoesNotChangeTrainingOrderOrCreateDuplicateFits() {
        val series = (1L..5L).fold(FrequencyVersions.empty) { history,time ->
            history.trained(version(time,local = time.toInt()))
        }
        val chosen = series.edit(2L, delete = false)
        assertEquals(listOf(2L,5L,4L,3L,1L),chosen.records.map { it.updated })
        assertEquals(5L,chosen.latest?.updated)
        assertSame(chosen,chosen.trained(version(8L,local = 5)))
        val fitted = chosen.trained(version(6L,local = 6))
        assertEquals(listOf(6L,5L,4L,3L,2L),fitted.records.map { it.updated })
        assertEquals(fitted.records,FrequencyVersions.decode(fitted.encode()).records)
    }

    @Test fun onlyInactiveVersionsCanBeDeletedAndActivationSurvivesReopen() {
        val first = version(10L,rime = 4)
        val second = version(11L,rime = 8)
        val trained = FrequencyVersions.empty.trained(first).trained(second)
        assertThrows(IllegalArgumentException::class.java) { trained.edit(11L,delete = true) }
        assertThrows(IllegalArgumentException::class.java) { trained.edit(11L,delete = false) }
        val switched = FrequencyVersions.decode(trained.edit(10L, delete = false).encode())
        assertEquals(first,switched.current)
        assertEquals(second,switched.latest)
        val reduced = switched.edit(11L,delete = true)
        assertEquals(listOf(first),FrequencyVersions.decode(reduced.encode()).records)
        assertTrue(runCatching { reduced.edit(11L,delete = false) }.isFailure)
        assertTrue(runCatching { reduced.edit(11L,delete = true) }.isFailure)
        assertEquals(2,trained.records.size)
    }

    @Test fun nativeRemovalInvalidatesInactiveCopiesWithoutClearingUnrelatedActiveWeights() {
        val remoteOnly = version(1L,rime = 3)
        val affected = version(2L,local = 4)
        val otherOnly = version(3L,rime = 8).copy(native = FrequencyWeights.fit(mapOf(other to 7)))
        val prior = FrequencyVersions.empty.trained(remoteOnly).trained(affected).trained(otherOnly)
        assertSame(prior,prior.invalidate(native = true,removed = emptySet()))
        val protected = prior.invalidate(native = true,removed = setOf(word))
        assertEquals(listOf(otherOnly,remoteOnly),protected.records)
        assertTrue(runCatching { protected.edit(2L,delete = false) }.isFailure)
        val mixed = version(4L,rime = 9).copy(native = FrequencyWeights.fit(mapOf(word to 3,other to 7)))
        val erased = prior.trained(mixed).invalidate(native = true,removed = setOf(word))
        assertEquals(setOf(other),erased.current?.native?.weights?.keys)
        assertEquals(mixed.rime,erased.current?.rime)
        assertTrue(FrequencyVersions.decode(erased.encode()).records.none { word in it.native.weights })
        val reset = erased.invalidate(native = true,removed = null)
        assertEquals(mixed.rime,reset.current?.rime)
        assertTrue(reset.records.all { it.native.terms == 0 })
        assertTrue(reset.invalidate(native = false,removed = null).records.isEmpty())
    }

    @Test fun rimeResetCannotBeUndoneByReactivatingAnOldVersion() {
        val local = version(10L,local = 3)
        val rimeOnly = version(20L,rime = 8)
        val combined = version(30L,local = 4,rime = 8)
        val trained = FrequencyVersions.empty.trained(local).trained(rimeOnly).trained(combined)
        val kept = trained.invalidate(native = false, removed = null)
        assertEquals(combined.native,kept.current?.native)
        assertEquals(listOf(30L,10L),kept.records.map { it.updated })
        assertTrue(kept.edit(10L,delete = false).records.all { it.rime.terms == 0 })
        assertTrue(runCatching { kept.edit(20L,delete = false) }.isFailure)
    }

    @Test fun readsSingleModelAndRejectsConflictingOrOversizedHistory() {
        val one = version(42L, local = 4)
        val migrated = FrequencyVersions.decode(Json.encodeToString(one).encodeToByteArray())
        assertEquals(listOf(one), migrated.records)
        val next = migrated.trained(version(42L,local = 5))
        assertEquals(43L, next.current?.updated)
        assertEquals(next.records, FrequencyVersions.decode(next.encode()).records)
        for (invalid in listOf(emptyList(),listOf(one,one),listOf(version(0L,rime = 1)),
                listOf(version(2L)),(1L..6L).map { version(it, rime = it.toInt()) })) {
            assertTrue(runCatching {
                FrequencyVersions.decode(Json.encodeToString(invalid).encodeToByteArray())
            }.isFailure)
        }
    }
}
