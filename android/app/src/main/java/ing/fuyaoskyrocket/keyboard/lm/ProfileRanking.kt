// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.lm

import ing.fuyaoskyrocket.keyboard.profiles.decoderMethod
import ing.fuyaoskyrocket.keyboard.core.CandidateWord
import ing.fuyaoskyrocket.keyboard.core.isLuaConversion
import ing.fuyaoskyrocket.keyboard.data.prefs.AppPrefs
import ing.fuyaoskyrocket.keyboard.profiles.KeyboardProfile
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** A Rime menu must remain a permutation, including duplicates, annotations and original indexes. */
internal fun LocalOrder.preservesMenu(base: Array<CandidateWord>): Boolean {
    if (predictions || items.size != base.size || originals != base.size) return false
    val seen = BooleanArray(base.size)
    return items.all { item ->
        val i = item.engineIndex ?: return false
        if (i !in base.indices || seen[i] || item.word.copy(label = base[i].label) != base[i]) return false
        seen[i] = true
        true
    }
}

/** Only native Mandarin may expand the search. The scorer never opens the Rime workspace. */
internal suspend fun rankProfile(
    profile: KeyboardProfile, editor: ModelEditor, raw: String, base: Array<CandidateWord>,
    whole: Boolean, dictionary: String, preserve: (LocalOrder?) -> Unit
): LocalOrder? {
    if (!profile.rank || !editor.valid || !editor.bound || base.isEmpty()) return null
    val prefs = AppPrefs.getInstance().keyboard
    val cursor = if (prefs.lmContext.getValue()) editor.read(prefs.lmRight.getValue()) else null
    val context = cursor?.left.orEmpty()
    val job = currentCoroutineContext()
    val active = {
        job.ensureActive()
        if (!editor.valid || !editor.bound) throw CancellationException()
    }
    return TextModels.use(editor) { model ->
        active()
        val native = base.map { it.text }
        val codec = model.codec
        val expand = profile.native && profile.decoderMethod(raw) == "pinyin" && whole && raw.length in 2..128 &&
            (raw.all { it in 'a'..'z' } || profile.mixed && codec?.paths?.enhanced == true && KnowledgeLexicon.mixed(raw))
        val graph = codec?.paths?.takeIf { expand && prefs.lmSentences.getValue() }
        val partial = base.filter { it.comment.isNotEmpty() }.mapTo(hashSetOf()) { it.text }
        val found = graph?.search(raw, context, checkActive = active).orEmpty().filter {
            it.text !in partial && (!it.short || profile.abbreviate) &&
                (profile.mixed || it.text.all { c -> c in '㐀'..'鿿' })
        }
        val paths = (found.map { it.text } + if (expand) codec?.extra?.get(raw).orEmpty().keys else emptySet())
            .filter { it !in partial && (profile.mixed || it.all { c -> c in '㐀'..'鿿' }) }
            .distinct().take(32)
        val complete = found.filterNot { it.short }.mapTo(mutableSetOf()) { it.text }
        val short = found.filter { it.short }.associate { it.text to it.frequency } - complete
        val grades = found.associate { it.text to it.grade }
        val counts = found.associate { it.text to it.frequency }
        val choices = base.filter { !it.isLuaConversion && it.comment.isBlank() }.map { it.text }.take(16)
        val pool = LocalCandidates.Pool(paths, counts, null, emptyList(), choices, complete,
            short, graph != null, grades, graph?.enhanced == true)
        val budget = graph?.scoreLimit ?: JointInput.COUNT
        val words = pool.shortlist(budget == 8).filter { it.length in 1..32 }.take(budget)
        if (words.size < 2) return@use null
        val scores = model.scores(context, words, active)
        val decision = if (expand && codec != null && model.joint != null && scores.isNotEmpty()) {
            val input = codec.pack(context, raw, native, pool, scores)
            if (input.words.isEmpty()) null else JointDecision(input, model.runJoint(input, active), scores)
        } else null
        val learning = profile.native && editor.personalized && ModelPolicy.learning() && LocalLearning.ready
        val pinned = profile.native && editor.canRecall && LocalLearning.pinned(base.first().text)
        fun ranked(extra: Map<String, Double>): LocalOrder? {
            val result = rankCandidates(base, context, scores, counts, paths, emptyList(),
                canPromote = whole && !pinned && !KnowledgeLexicon.mixed(raw), decision = decision,
                complete = complete, abbreviated = short, grades = grades, enhanced = pool.enhanced) {
                val bonus = when {
                    learning -> editor.recentBonus(it) + LocalLearning.bonus(context, it, dictionary, raw)
                    !profile.native && editor.canRecall -> 0.18 * PersonalTraining.weight(dictionary, it)
                    else -> 0.0
                }
                bonus + (extra[it] ?: 0.0).times(0.45).coerceIn(-0.9, 0.9)
            }
            return result?.takeIf { profile.native || it.preservesMenu(base) }
        }
        val initial = ranked(emptyMap())
        if (cursor == null || cursor.right.isBlank()) return@use initial
        preserve(initial)
        val gains = model.insertionGains(cursor, words, active)
        if (gains.isEmpty()) initial else ranked(gains)
    }
}
