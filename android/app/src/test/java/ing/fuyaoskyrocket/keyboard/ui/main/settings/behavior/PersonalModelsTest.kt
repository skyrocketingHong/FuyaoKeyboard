// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.ui.main.settings.behavior

import ing.fuyaoskyrocket.keyboard.lm.PersonalModel
import ing.fuyaoskyrocket.keyboard.lm.FrequencyModel
import ing.fuyaoskyrocket.keyboard.lm.FrequencyWeights
import ing.fuyaoskyrocket.keyboard.lm.editedVersions
import org.junit.Assert.*
import org.junit.Test

class PersonalModelsTest {
    private fun model(id: Long, passed: Boolean = true) =
        PersonalModel(id, emptyMap(), 16, 4, 0.7, if (passed) 0.4 else 0.8, 50)
    private val saved = listOf(model(30),model(20),model(10))

    @Test fun activateAndRemoveOnlyInactiveVersions() {
        val switched = editedVersions(saved,10,delete = false)
        assertEquals(listOf(10L,30L,20L),switched.map { it.version })
        val kept = editedVersions(switched,30,delete = true)
        assertEquals(listOf(10L,20L),kept.map { it.version })
        assertTrue(runCatching { editedVersions(kept,10,delete = true) }.isFailure)
        assertTrue(runCatching { editedVersions(kept,30,delete = false) }.isFailure)
        assertTrue(runCatching { editedVersions(emptyList(),30,delete = true) }.isFailure)
        assertEquals(3,saved.size)
    }

    @Test fun failedFitsAreReadOnlyAndDeletedVersionsCannotReturnFromTrainingState() {
        val failed = model(40,passed = false)
        assertEquals(saved + failed,versionRows(saved,failed))
        assertTrue(runCatching { editedVersions(saved + failed,40,delete = false) }.isFailure)
        val retained = editedVersions(saved,20,delete = true)
        assertSame(retained,versionRows(retained,saved[1]))
        assertSame(saved,versionRows(saved,saved[0]))
        assertSame(saved,versionRows(saved,model(30,passed = false)))
        assertTrue(versionRows(emptyList(),null).isEmpty())
    }

    @Test fun frequencyOnlyRunsAreManageableAndSameTimestampsNeverShareAKey() {
        fun counts(time: Long) = FrequencyModel(time,FrequencyWeights(),FrequencyWeights())
        val versions = listOf(counts(10),counts(20))
        val only = modelRows(emptyList(),null,versions)
        assertEquals(2,only.size)
        assertTrue(only.first().active)
        assertFalse(only.first().editable)
        assertTrue(only.last().editable)
        val mixed = modelRows(saved,model(50,passed=false),versions)
        assertEquals(6,mixed.map { it.key }.distinct().size)
        assertEquals(2,mixed.count { it.active })
        assertFalse(mixed.first { it.time == 50L }.editable)
    }
}
