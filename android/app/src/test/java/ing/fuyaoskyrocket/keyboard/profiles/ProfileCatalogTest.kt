// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.profiles

import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test

class ProfileCatalogTest {
    private val mandarin = KeyboardProfile("native:pinyin", "Mandarin", fuzzy = setOf("z>zh"))
    private val cantonese = KeyboardProfile("native:jyutping", "Cantonese", method = "jyutping", language = "yue")
    private val rime = KeyboardProfile("rime:pinyin", "Mandarin", "pinyin", method = "rime")
    private val duplicate = rime.copy(id = "copy:1", name = "Work", modelId = "a".repeat(64))
    private val list = ProfileCatalog(schemas = setOf("pinyin")).merge(
        listOf(mandarin, cantonese, rime, duplicate), duplicate.id)

    @Test fun identicalLanguagesAndNamesStayIndependentAfterReorderingAndReinstallation() {
        val moved = list.move(duplicate.id, -2)
        val refreshed = moved.merge(listOf(rime, mandarin.copy(fuzzy = emptySet())))
        assertEquals(listOf(mandarin, duplicate, cantonese, rime), refreshed.items)
        assertEquals(duplicate, refreshed.resolve(null) { true })
        assertEquals(cantonese, refreshed.resolve(cantonese.id) { true })
        assertEquals(refreshed, Json.decodeFromString<ProfileCatalog>(Json.encodeToString(refreshed)))
        assertEquals(moved, moved.move(mandarin.id, -1))
    }

    @Test fun unavailableAndDisabledEntriesAreSkippedWithoutForgettingTheDefault() {
        val unavailable = list.copy(schemas = emptySet())
        assertEquals(mandarin, unavailable.resolve(duplicate.id) { true })
        assertNull(unavailable.resolve(duplicate.id) { false })
        val restored = unavailable.copy(schemas = setOf("pinyin"))
        assertEquals(duplicate, restored.resolve(null) { false })
        val disabled = restored.copy(items = restored.items.map { it.copy(enabled = it != duplicate) })
        assertEquals(rime, disabled.resolve(duplicate.id) { false })
    }

    @Test fun enablingOneRimeFeatureNeverSilentlyEnablesTheOther() {
        val rank = rime.ranking(true)
        assertTrue(rank.model && rank.rank && !rank.predict)
        val predict = rime.prediction(true)
        assertTrue(predict.model && !predict.rank && predict.predict)
        assertEquals(rank, predict.ranking(true).prediction(false))
        assertFalse(rank.ranking(false).model)
        assertFalse(predict.prediction(false).model)
        assertTrue(mandarin.copy(learn = true, model = false).ranking(false).learn)
    }
}
