// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.lm

import ing.fuyaoskyrocket.keyboard.R
import ing.fuyaoskyrocket.keyboard.core.CandidateWord
import ing.fuyaoskyrocket.keyboard.data.prefs.AppPrefs
import ing.fuyaoskyrocket.keyboard.data.prefs.ManagedPreferenceEnum
import ing.fuyaoskyrocket.keyboard.rime.RimeRepository
import kotlinx.coroutines.*
import java.util.concurrent.atomic.AtomicLong

enum class InputModel(override val stringRes: Int) : ManagedPreferenceEnum {
    Traditional(R.string.lm_traditional), Local(R.string.lm_local)
}

/** Invalidated synchronously by the IME, before any queued engine work can run. */
class ModelEditor(private val beforeCursor: () -> String?) {
    @Volatile var valid = true
        private set
    val touches = AtomicLong()
    fun invalidate() {
        valid = false
        touches.incrementAndGet()
    }

    suspend fun context(): String? = withContext(Dispatchers.IO) {
        if (!valid) return@withContext null
        beforeCursor()?.takeLast(64)?.takeIf { valid }
    }

    // Some editors report a successful commit before their readback catches up.
    // Never reuse another editor's text or learn from an unconfirmed readback.
    internal suspend fun afterCommit(text: String): CommitContext? {
        if (!valid || text.isEmpty()) return null
        val expected = text.takeLast(64)
        var read = context()
        if (valid && !read.isNullOrEmpty() && !read.endsWith(expected)) {
            delay(24)
            read = context()
        }
        if (!valid) return null
        return when {
            read.isNullOrEmpty() -> CommitContext(expected, false)
            read.endsWith(expected) -> CommitContext(read, true)
            expected.endsWith(read) -> CommitContext(expected, false)
            else -> null
        }
    }
}

internal data class CommitContext(val text: String, val confirmed: Boolean)

internal fun canPredictAfter(text: String): Boolean {
    val last = text.lastOrNull() ?: return false
    if (last in '㐀'..'鿿') return true
    val latin = text.takeLastWhile { it in 'a'..'z' || it in 'A'..'Z' }
    if (latin.length !in 2..20) return false
    val lead = text.dropLast(latin.length).trimEnd()
    return lead.isEmpty() || lead.last() in '㐀'..'鿿'
}

internal data class LocalWord(val word: CandidateWord, val engineIndex: Int?, val correction: Boolean = false)

internal class LocalOrder(val items: List<LocalWord>, val originals: Int, val predictions: Boolean = false) {
    val canConfirmFirst get() = !predictions && items.firstOrNull()?.correction == false
    val extra get() = items.size - originals
    val words get() = items.map { it.word }.toTypedArray()

    fun keyIndex(symbol: Int, paged: Boolean): Int = when {
        predictions -> -1
        symbol == ' '.code -> if (canConfirmFirst) 0 else -1
        paged && symbol in '0'.code..'9'.code -> items.indexOfFirst { it.word.label.trim() == symbol.toChar().toString() }
        else -> -1
    }

    fun engineIndex(index: Int): Int? = if (index < items.size) items.getOrNull(index)?.engineIndex
        else if (predictions) null else index - extra

    fun page(offset: Int, limit: Int, fetch: (Int, Int) -> Array<CandidateWord>): Array<CandidateWord> {
        if (offset < 0 || limit <= 0) return emptyArray()
        val head = items.drop(offset).take(limit).map { it.word }
        if (predictions || head.size == limit) return head.toTypedArray()
        return (head + fetch(maxOf(offset - extra, originals), limit - head.size)).toTypedArray()
    }
}

internal object LocalCandidates {
    private val prefs get() = AppPrefs.getInstance().keyboard
    private var lexicon: PinyinLexicon? = null
    private var stamp = 0L

    @Synchronized private fun dictionary(): PinyinLexicon {
        val dir = RimeRepository.rimeDir
        val version = PinyinLexicon.stamp(dir)
        if (version != stamp || lexicon == null) {
            lexicon = PinyinLexicon.load(dir)
            stamp = version
        }
        return checkNotNull(lexicon)
    }

    @Synchronized fun release() { lexicon = null }

    suspend fun rank(editor: ModelEditor, raw: String, base: Array<CandidateWord>, generate: Boolean): LocalOrder? {
        if (!TextModels.ready() || !editor.valid) return null
        val context = if (prefs.lmContext.getValue()) editor.context().orEmpty() else ""
        val long = generate && prefs.lmSentences.getValue()
        val correct = generate && prefs.lmCorrection.getValue()
        if (!long && !correct && !prefs.lmContext.getValue()) return null
        val job = currentCoroutineContext()
        return TextModels.use { model ->
            val dict = if (correct || (long && raw.length >= 4)) dictionary() else null
            val native = base.map { it.text }
            val paths = if (long) dict?.sentences(raw).orEmpty() else emptyList()
            val edits = if (correct) {
                dict?.corrections(raw) { job.ensureActive() }.orEmpty()
                    .filterNot { it in native || it in paths }.take(PinyinLexicon.CORRECTION_LIMIT)
            } else emptyList()
            job.ensureActive()
            if (!editor.valid) return@use null
            val first = native.firstOrNull().orEmpty()
            val choices = native.filter { it.length == first.length }.take(8)
            val scores = model.scores(context, (choices + paths + edits).distinct()) { job.ensureActive() }
            fun score(text: String): Double {
                val value = scores[text] ?: return Double.NEGATIVE_INFINITY
                return value + if (prefs.lmLearning.getValue()) LocalLearning.bonus(context, text) else 0.0
            }

            val ranked = base.mapIndexed { i, word -> LocalWord(word, i) }.toMutableList()
            // Preserve prefix candidates and OOVs at their original slots.
            val slots = ranked.indices.filter { base[it].text in choices && base[it].text in scores }
            val sorted = slots.map { ranked[it] }.sortedByDescending { score(it.word.text) }
            slots.forEachIndexed { i, slot -> ranked[slot] = sorted[i] }
            val seen = native.toMutableSet()
            val alternatives = paths.filter { it in scores && seen.add(it) }.sortedByDescending(::score).take(3)
            // Dictionary matches outside the model vocabulary still make valid explicit repairs.
            val corrections = edits.sortedByDescending(::score)
            val best = ranked.firstOrNull()?.word?.text
            var slot = if (best == null) 0 else 1
            for (word in alternatives) {
                val promote = slot == 1 && word == alternatives.first() && best != null &&
                    best in scores && word.length == best.length && score(word) > score(best) + 0.2
                ranked.add(if (promote) 0 else slot, LocalWord(CandidateWord("", word, ""), null))
                slot++
            }
            for (word in corrections) ranked.add(slot++, LocalWord(CandidateWord("", word, "↺"), null, correction = true))
            if (ranked.isEmpty() || ranked.indices.all { ranked[it].engineIndex == it }) null
            else LocalOrder(ranked.mapIndexed { index, item ->
                item.copy(word = item.word.copy(label = base.getOrNull(index)?.label.orEmpty()))
            }, base.size)
        }
    }

    suspend fun afterCommit(editor: ModelEditor, text: String, selected: Boolean): LocalOrder? {
        val learning = selected && prefs.lmLearning.getValue()
        if ((!learning && !prefs.lmNext.getValue()) || !TextModels.ready()) return null
        val committed = editor.afterCommit(text) ?: return null
        val context = committed.text
        if (context.none { it in '㐀'..'鿿' }) return null
        if (learning && committed.confirmed && editor.valid) {
            LocalLearning.record(context.dropLast(text.length), text)
        }
        if (!prefs.lmNext.getValue() || !editor.valid) return null
        val job = currentCoroutineContext()
        return TextModels.use { model ->
            if (!editor.valid) return@use null
            val phrases = prefs.lmPhrases.getValue()
            val lexicon = if (phrases) dictionary() else null
            val words = model.predict(context, phrases, lexicon?.let { it::commonPhrase }) { job.ensureActive() }
            if (words.isEmpty()) return@use null
            val sorted = if (prefs.lmLearning.getValue()) words.sortedByDescending {
                LocalLearning.bonus(context, it)
            } else words
            LocalOrder(sorted.map { LocalWord(CandidateWord("", it, ""), null) }, 0, predictions = true)
        }
    }
}
