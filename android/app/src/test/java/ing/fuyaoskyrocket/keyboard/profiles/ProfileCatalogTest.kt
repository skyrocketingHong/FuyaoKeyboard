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
        val moved = list.move(duplicate.id, -2) { true }
        val refreshed = moved.merge(listOf(rime, mandarin.copy(fuzzy = emptySet())))
        assertEquals(listOf(mandarin, duplicate, cantonese, rime), refreshed.items)
        assertEquals(duplicate, refreshed.resolve(null) { true })
        assertEquals(cantonese, refreshed.resolve(cantonese.id) { true })
        assertEquals(refreshed, Json.decodeFromString<ProfileCatalog>(Json.encodeToString(refreshed)))
        assertEquals(moved, moved.move(mandarin.id, -1) { true })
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

    @Test fun oldProfilesKeepTypingDefaultsAndCopiesCanDiverge() {
        val before = Json.decodeFromString<ProfileCatalog>(
            """{"items":[{"id":"native:pinyin","name":"Pinyin"}],"defaultId":"native:pinyin"}"""
        )
        val original = before.items.single()
        assertTrue(before.cycleEnglish && original.mixed && original.localizedPunctuation)
        assertEquals("smart", original.fuzzyPriority)
        val precise = original.copy(id = "copy:work", mixed = false, localizedPunctuation = false, fuzzyPriority = "exact")
        val flexible = original.copy(id = "copy:chat", fuzzyPriority = "fuzzy")
        val next = before.copy(cycleEnglish = false).merge(listOf(precise, flexible))
        val restored = Json.decodeFromString<ProfileCatalog>(Json.encodeToString(next))
        assertFalse(restored.cycleEnglish)
        assertEquals(listOf(original, precise, flexible), restored.items)
        assertEquals(original, restored.resolve(null) { true })
    }

    @Test fun dragMovesOnlyVisibleProfilesAndKeepsHiddenSlotsInBothDirections() {
        val disabled = mandarin.copy(id = "native:flypy", enabled = false, method = "flypy")
        val absent = rime.copy(id = "rime:absent", schemaId = "absent")
        val mixed = list.copy(items = listOf(mandarin, disabled, rime, absent, cantonese, duplicate))
        fun installed(method: String) = method != "jyutping"
        val moved = mixed.move(mandarin.id, 2, ::installed)
        assertEquals(listOf(rime, disabled, duplicate, absent, cantonese, mandarin), moved.items)
        assertEquals(listOf(rime, duplicate, mandarin), moved.enabled(::installed))
        assertEquals(mixed, moved.move(mandarin.id, -2, ::installed))
        assertEquals(mixed, mixed.move(cantonese.id, -1, ::installed))
        assertEquals(mixed, mixed.move(mandarin.id, 3, ::installed))
        assertEquals(mixed, mixed.move(absent.id, -1, ::installed))
        assertEquals(mixed, mixed.move(disabled.id, 1, ::installed))
    }

    @Test fun rejoiningAppendsAndDisablingOrDeletingTheDefaultChoosesAUsableReplacement() {
        val hidden = list.copy(items = listOf(duplicate, mandarin, cantonese, rime))
        val disabled = requireNotNull(hidden.replace(duplicate.id, duplicate.copy(enabled = false)) { false })
        assertEquals(rime.id, disabled.defaultId)
        assertNull(disabled.savedSelection(duplicate.id))
        assertEquals(rime, disabled.resolve(duplicate.id) { false })
        assertNull(disabled.replace(rime.id, rime.copy(enabled = false)) { false })
        val rejoined = requireNotNull(disabled.replace(duplicate.id, duplicate) { true })
        assertEquals(listOf(mandarin, cantonese, rime, duplicate), rejoined.enabled { true })
        assertEquals(rime.id, rejoined.defaultId)
        val deleted = requireNotNull(hidden.replace(duplicate.id, null) { true })
        assertEquals(mandarin.id, deleted.defaultId)
        assertFalse(deleted.items.any { it.id == duplicate.id })
        assertEquals(mandarin, deleted.resolve(duplicate.id) { true })
    }

    @Test fun unavailableResourcesDoNotEraseThePreferredProfileOrAllowPrematureEnabling() {
        val missing = list.copy(schemas = emptySet())
        val renamed = requireNotNull(missing.replace(duplicate.id, duplicate.copy(name = "Offline")) { true })
        assertEquals(duplicate.id, renamed.defaultId)
        assertEquals(duplicate.id, renamed.savedSelection(duplicate.id))
        assertEquals(mandarin.id, renamed.resolve(null) { true }?.id)
        assertEquals("Offline", renamed.copy(schemas = setOf("pinyin")).resolve(null) { true }?.name)
        val hidden = requireNotNull(missing.replace(duplicate.id, duplicate.copy(enabled = false)) { true })
        assertNull(hidden.replace(duplicate.id, duplicate) { true })
    }

    @Test fun applicationMemoryFallsBackToLastThenDefaultAndSkipsUnavailableIds() {
        assertEquals(cantonese, list.remembered(cantonese.id, mandarin.id) { true })
        assertEquals(mandarin, list.remembered(cantonese.id, mandarin.id) { it == "pinyin" })
        assertEquals(mandarin, list.remembered("deleted", mandarin.id) { true })
        assertEquals(duplicate, list.remembered(null, "deleted") { true })
        val noLast = list.copy(rememberLast = false)
        assertNull(noLast.savedSelection(mandarin.id))
        assertEquals(duplicate, noLast.remembered(null, mandarin.id) { true })
        assertEquals(cantonese, noLast.remembered(cantonese.id, mandarin.id) { true })
        assertNull(list.copy(schemas = emptySet()).remembered(rime.id, duplicate.id) { false })
    }

    @Test fun independentCopiesCanRecoverAnOldTemplateWhoseMethodChanged() {
        val old = mandarin.copy(method = "jyutping", language = "yue")
        val migrated = ProfileCatalog().merge(listOf(old, cantonese))
        val result = migrated.appendCopy(mandarin, mandarin.name) { true }
        val created = result.items.last()
        assertEquals(old, result.items.first())
        assertEquals(old.id, result.defaultId)
        assertTrue(created.isCopy && created.enabled && created.native)
        assertEquals("pinyin", created.method)
        assertEquals("zh-Hans", created.language)
        assertEquals("Mandarin 2", created.name)
        val next = result.appendCopy(mandarin, mandarin.name) { true }
        assertEquals("Mandarin 3", next.items.last().name)
        assertNotEquals(created.id, next.items.last().id)
    }

    @Test fun copyingAHiddenSetupAppendsAnIndependentProfileOnlyWhenInstalled() {
        val source = duplicate.copy(enabled = false)
        val base = list.copy(items = list.items.dropLast(1) + source)
        val copy = base.appendCopy(source, "Work 2") { true }.items.last()
        assertTrue(copy.enabled)
        assertEquals(source.copy(id = copy.id, name = "Work 2", enabled = true), copy)
        val missing = base.copy(schemas = emptySet())
        assertFalse(missing.appendCopy(source, "Work 2") { true }.items.last().enabled)
        assertEquals(mandarin.id, base.merge(emptyList(), source.id).defaultId)
    }

    @Test fun changingTheDefaultDoesNotOverrideExplicitOrRememberedChoices() {
        val current = list.resolve(null) { true }
        val next = list.withDefault(cantonese.id) { true }
        assertEquals(duplicate, next.resolve(current?.id) { true })
        assertEquals(mandarin, next.remembered(null, mandarin.id) { true })
        assertEquals(cantonese, next.copy(rememberLast = false).remembered(null, mandarin.id) { true })
        assertEquals(next, next.withDefault(mandarin.id) { false })
        assertEquals(next, next.withDefault("removed") { true })
    }

    @Test fun restoredSettingsPreserveValidCopiesAndMatchOnlyDeployedResources() {
        val invalid = mandarin.copy(id = "")
        val legacy = list.copy(items = list.items + invalid + duplicate.copy(name = "Duplicate key"))
        val restored = legacy.restored { false }
        assertEquals(list.items, restored.items)
        assertEquals(duplicate.id, restored.defaultId)
        assertEquals(mandarin, restored.resolve(null) { true })
        val ready = restored.copy(schemas = setOf("pinyin")).merge(listOf(rime))
        assertEquals(duplicate, ready.resolve(null) { true })
    }
}
