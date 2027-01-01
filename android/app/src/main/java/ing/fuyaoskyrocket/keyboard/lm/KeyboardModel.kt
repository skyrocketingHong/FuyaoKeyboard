// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.lm

import ing.fuyaoskyrocket.keyboard.core.CandidateWord
import ing.fuyaoskyrocket.keyboard.data.prefs.AppPrefs
import ing.fuyaoskyrocket.keyboard.profiles.Profiles
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** Keyboard operations are stable across model versions. Validated package data selects the decoder. */
internal object KeyboardModel {
    private val prefs get() = AppPrefs.getInstance().keyboard

    suspend fun rank(editor: ModelEditor, raw: String, base: Array<CandidateWord>, generate: Boolean,
                     dictionaryId: String, adapter: String?, schema: String = "", keyEvidence: KeyEvidence? = null,
                     wholeCandidate: Boolean, preserve: (LocalOrder?) -> Unit = {}): LocalOrder? {
        if (!editor.valid || !editor.bound) return null
        val cursor = if (editor.bound && prefs.lmContext.getValue()) editor.read(prefs.lmRight.getValue()) else null
        val context = cursor?.left.orEmpty()
        val long = (generate || adapter != null) && prefs.lmSentences.getValue()
        val correct = (generate || adapter != null) && prefs.lmCorrection.getValue()
        val learning = editor.personalized && ModelPolicy.learning() && LocalLearning.ready
        if (!long && !correct && !prefs.lmContext.getValue() && !learning) return null
        val job = currentCoroutineContext()
        return TextModels.use(editor) { model ->
            val adapted = if (adapter == null) null else model.codec?.adapter?.resolve(adapter, raw, LocalCandidates.dictionary(), base.map { it.text })
            val dict = if (generate || adapted != null) LocalCandidates.dictionary() else null
            val recall = if (learning && editor.canRecall && schema.isNotEmpty())
                LocalLearning.recall(schema, dictionaryId, raw, if (generate) raw else adapted) else emptyList()
            LocalCandidates.rankWith(model, context, adapted ?: raw, base, dict, long, correct,
                bonus = { if (learning) editor.recentBonus(it) + LocalLearning.bonus(context, it, dictionaryId, raw) else 0.0 },
                correctionBonus = { if (learning) LocalLearning.correctionBonus(it) else 0.0 },
                recall = recall, cursor = cursor, preserve = preserve,
                v6Pinyin = generate || (adapted != null && model.codec?.paths?.neural == true), wholeCandidate = wholeCandidate, keyEvidence = keyEvidence.takeIf { adapted == null }) {
                job.ensureActive()
                if (!editor.valid) throw CancellationException()
            }
        }
    }

    internal data class Generated(
        val words: List<String>, val frequencies: Map<String, Int>,
        val complete: Set<String>, val abbreviated: Map<String, Int>,
        val grades: Map<String, Int> = emptyMap(), val enhanced: Boolean = false
    )

    fun generate(dict: PinyinLexicon?, raw: String, long: Boolean, joint: Boolean,
                 firstCost: ((String) -> Double)?, graph: PinyinPaths?, context: String, query: FloatArray?, checkActive: () -> Unit): Generated {
        val lexical = if (long) dict?.sentences(raw, checkActive, joint, firstCost).orEmpty() else emptyList()
        val frequencies = dict?.frequencies(raw).orEmpty()
        if (graph == null || !long || !joint || dict == null || dict.isEnglish(raw) && !graph.enhanced)
            return Generated(lexical, frequencies, emptySet(), emptyMap())
        val found = graph.search(raw, context, query, checkActive)
        val full = lexical.toMutableSet()
        // Only a one-arc reading has a positive frequency. Keep it independent of term overlays.
        val short = mutableMapOf<String, Int>()
        val counts = frequencies.toMutableMap()
        for (item in found) {
            if (item.short) short[item.text] = item.frequency else full.add(item.text)
            if (item.frequency > 0) counts[item.text] = maxOf(counts[item.text] ?: 0, item.frequency)
        }
        // Retain both the new word graph and the installed scheme's exact segmentations.
        val words = (found.take(4).map { it.text } + lexical.take(4) +
            found.drop(4).map { it.text } + lexical.drop(4)).distinct().take(if (graph.neural) 32 else 16)
        val grades = if (graph.enhanced) found.associate { it.text to if (it.text in full) 0 else it.grade } else emptyMap()
        return Generated(words, counts, full, short - full, grades, graph.enhanced)
    }

    fun correct(dict: PinyinLexicon?, raw: String, generated: Generated, unified: Boolean,
                keyEvidence: KeyEvidence?, checkActive: () -> Unit): PinyinLexicon.Repairs? {
        if (dict == null || (!generated.enhanced && generated.abbreviated.isNotEmpty()) ||
            generated.frequencies.any { (word, count) -> word !in generated.abbreviated && count >= 1000 })
            return null
        val mixed = dict.isEnglish(raw) || (generated.words.none { it.all { ch -> ch in '㐀'..'鿿' } } &&
            generated.words.any { phrase -> phrase.any { it in 'A'..'Z' } ||
                (phrase.first() !in 'a'..'z' && phrase.any { it in 'a'..'z' }) })
        return if (mixed) null else dict.repairs(raw, checkActive, unified, keyEvidence)
    }

    suspend fun predict(editor: ModelEditor, text: String?, dictionaryId: String, preserve: (LocalOrder?) -> Unit): LocalOrder? {
        if (!editor.bound || Profiles.current()?.predict != true) return null
        val contextual = prefs.lmContext.getValue()
        val right = contextual && prefs.lmRight.getValue()
        val cursor = when {
            text == null -> if (contextual && editor.canRecall) editor.read(right) else null
            !canPredictAfter(text) -> null
            contextual -> editor.confirmed(text,right)
            else -> CursorText(text,"")
        } ?: return null
        val context = cursor.left
        if (!editor.valid || (context + cursor.right).none { it in '㐀'..'鿿' }) return null
        val job = currentCoroutineContext()
        return TextModels.use(editor) { model ->
            if (!editor.valid) return@use null
            val phrases = prefs.lmPhrases.getValue()
            val rime = Profiles.current()?.native == false
            val lexicon = if (phrases && rime) LocalCandidates.dictionary() else null
            val predicted = model.predictions(context, phrases, lexicon?.let { it::commonPhrase }) { job.ensureActive() }
            val learning = editor.personalized && ModelPolicy.learning() && LocalLearning.ready
            val ending = if (learning && ModelPolicy.associations)
                lexicon?.let { it.englishCompletion(LocalLearning.endings(context))
                    ?: if (editor.canRecall) LocalLearning.english(context) else null } else null
            val recall = if (phrases && learning && editor.canRecall)
                LocalLearning.continuations(context, dictionaryId) else emptyList()
            val scores = if (recall.isEmpty()) emptyMap() else
                model.scores(context, recall.map { it.text }) { job.ensureActive() }
            val sorted = orderContinuations(predicted, ending, recall, scores) {
                when {
                    learning -> LocalLearning.bonus(context, it, dictionaryId) + editor.recentBonus(it)
                    rime && editor.canRecall -> 0.18 * PersonalTraining.weight(dictionaryId, it)
                    else -> 0.0
                }
            }
            fun menu(words: List<String>) = if (words.isEmpty()) null else
                LocalOrder(words.map { word -> LocalWord(CandidateWord("",word,""),null,
                    personal = word == ending || recall.any { it.text == word }) },0,predictions=true)
            val baseline = menu(sorted.filterNot { cursor.right.startsWith(it) }.takeIf { context.isNotBlank() }.orEmpty())
            if (cursor.right.isBlank() || sorted.isEmpty()) return@use baseline
            preserve(baseline)
            val gains = model.insertionGains(cursor,sorted) { job.ensureActive() }
            if (gains.isEmpty()) baseline else menu(refinePredictions(sorted,cursor.right,gains))
        }
    }
}
