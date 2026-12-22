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
class ModelEditor(
    internal val personalized: Boolean = true,
    private val beforeCursor: (() -> String?)? = null
) {
    private companion object { val nextCacheId = AtomicLong() }
    @Volatile internal var cacheId = nextCacheId.incrementAndGet()
        private set
    @Volatile internal var bound = false
        private set
    private val recent = ArrayDeque<String>()

    @Synchronized internal fun bind(active: Boolean): Long {
        val old = cacheId
        bound = active
        cacheId = nextCacheId.incrementAndGet()
        recent.clear()
        return old
    }
    @Synchronized internal fun remember(text: String) {
        if (!bound || beforeCursor == null || !personalized || !dictionaryTerm(text)) return
        if (recent.size == 16) recent.removeFirst()
        recent.addLast(text)
    }
    @Synchronized internal fun recentBonus(text: String) = (0.16 * recent.count { it == text }).coerceAtMost(0.48)
    @Volatile var valid = true
        private set
    val touches = AtomicLong()
    @Synchronized fun invalidate() {
        valid = false
        bound = false
        recent.clear()
        touches.incrementAndGet()
    }

    suspend fun context(): String? = withContext(Dispatchers.IO) {
        if (!valid || beforeCursor == null) return@withContext null
        try {
            beforeCursor.invoke()?.takeLast(64)?.takeIf { valid }
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: RuntimeException) {
            // Some custom InputConnections support commits but reject readback.
            null
        }
    }

    // Some editors report a successful commit before their readback catches up.
    // Never reuse another editor's text. Learning has its own delivery receipt.
    internal suspend fun afterCommit(text: String): String? {
        if (!valid || text.isEmpty()) return null
        val expected = text.takeLast(64)
        var read = context()
        if (valid && !read.isNullOrEmpty() && !read.endsWith(expected)) {
            delay(24)
            read = context()
        }
        if (!valid) return null
        return when {
            read.isNullOrEmpty() -> expected
            read.endsWith(expected) -> read
            expected.endsWith(read) -> expected
            else -> null
        }
    }
}

internal fun canPredictAfter(text: String): Boolean {
    val last = text.lastOrNull() ?: return false
    if (last in '㐀'..'鿿') return true
    val latin = text.takeLastWhile { it in 'a'..'z' || it in 'A'..'Z' }
    if (latin.length !in 2..20) return false
    val lead = text.dropLast(latin.length).trimEnd()
    return lead.isEmpty() || lead.last() in '㐀'..'鿿'
}

internal data class LocalWord(val word: CandidateWord, val engineIndex: Int?, val correction: Boolean = false, val pattern: String? = null)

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

// Keep the original confidence gap. Repeated low-confidence words must not
// displace a clear winner, while an explicit pin remains authoritative.
internal fun orderPredictions(
    predictions: List<Prediction>, ending: String?, bonus: (String) -> Double
): List<String> {
    predictions.singleOrNull()?.takeIf { it.isSentenceMark() }?.let { return listOf(it.text) }
    val ordered = predictions.distinctBy { it.text }.map { item ->
        val bias = bonus(item.text)
        item.text to (item.score + if (bias >= 20.0) bias else bias.coerceIn(-1.0, 1.0))
    }.sortedByDescending { it.second }
    val words = listOfNotNull(ending) + ordered.map { it.first }.filterNot { it == ending }
    // Keep the winner. Within the next few ranks, let a different completion
    // precede a shorter or longer spelling of the same suggestion.
    val visible = mutableListOf<String>()
    val pending = words.take(PREDICTION_LIMIT).toMutableList()
    while (visible.size < 5 && pending.isNotEmpty()) {
        val slot = pending.take(5).indexOfFirst { word ->
            visible.none { word.startsWith(it) || it.startsWith(word) }
        }
        visible.add(pending.removeAt(slot.coerceAtLeast(0)))
    }
    return visible + pending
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

    suspend fun rank(editor: ModelEditor, raw: String, base: Array<CandidateWord>, generate: Boolean,
                     dictionaryId: String, adapter: String?): LocalOrder? {
        if (!editor.valid || !editor.bound) return null
        val context = if (editor.bound && prefs.lmContext.getValue()) editor.context().orEmpty() else ""
        val long = (generate || adapter != null) && prefs.lmSentences.getValue()
        val correct = (generate || adapter != null) && prefs.lmCorrection.getValue()
        val learning = editor.personalized && ModelPolicy.learning()
        if (!long && !correct && !prefs.lmContext.getValue() && !learning) return null
        val job = currentCoroutineContext()
        return TextModels.use(editor) { model ->
            val adapted = if (adapter == null) null else model.codec?.adapter?.resolve(adapter, raw, dictionary(), base.map { it.text })
            val dict = if (generate || adapted != null) dictionary() else null
            rankWith(model, context, adapted ?: raw, base, dict, long, correct,
                bonus = { editor.recentBonus(it) + (if (learning) LocalLearning.bonus(context, it, dictionaryId, raw) else 0.0) },
                correctionBonus = { if (learning) LocalLearning.correctionBonus(it) else 0.0 }) {
                job.ensureActive()
                if (!editor.valid) throw CancellationException()
            }
        }
    }

    internal data class Pool(val paths: List<String>, val frequencies: Map<String, Int>,
                             val repairs: PinyinLexicon.Repairs?, val recalled: List<PinyinLexicon.Repair>,
                             val choices: List<String>) {
        fun shortlist() = (choices.take(8) + paths.filterNot { it in choices }.take(5) +
            recalled.take(3).map { it.text } + choices.drop(8) + paths + recalled.map { it.text }).distinct()
    }

    internal fun pool(context: String, raw: String, native: List<String>, dict: PinyinLexicon?,
                      long: Boolean, correct: Boolean, joint: Boolean, correctionBonus: (String) -> Double,
                      firstCost: ((String) -> Double)? = null, unified: Boolean = false, checkActive: () -> Unit): Pool {
        val paths = if (long) dict?.sentences(raw, checkActive, joint, firstCost).orEmpty() else emptyList()
        val mixed = dict?.isEnglish(raw) == true || (paths.none { it.all { ch -> ch in '㐀'..'鿿' } } && paths.any { phrase ->
            phrase.any { it in 'A'..'Z' } || (phrase.first() !in 'a'..'z' && phrase.any { it in 'a'..'z' })
        })
        val frequencies = dict?.frequencies(raw).orEmpty()
        val repairs = if (correct && !mixed && frequencies.values.none { it >= 1000 })
            dict?.repairs(raw, checkActive, unified) else null
        val recalled = repairs?.shortlist(native, paths, correctionBonus).orEmpty()
        checkActive()
        val first = native.firstOrNull().orEmpty()
        val choices = native.filter { it.length == first.length || it in frequencies }
            .take(if (context.isNotEmpty() && first.length == 1) 16 else 8)
        return Pool(paths, frequencies, repairs, recalled, choices)
    }

    internal fun rankWith(model: CharacterModel, context: String, raw: String, base: Array<CandidateWord>,
                          dict: PinyinLexicon?, long: Boolean, correct: Boolean,
                          bonus: (String) -> Double, correctionBonus: (String) -> Double,
                          checkActive: () -> Unit = {}): LocalOrder? {
        if (model.codec == null && raw.length > 80) return null
        val native = base.map { it.text }
        val joint = model.joint != null && dict != null && raw.length in 2..(if (model.codec != null) 128 else 80) && raw.all { it in 'a'..'z' }
        val firstCost = if (joint && long && context.isNotBlank()) model.initialCosts(context, checkActive) else null
        val basePool = pool(context, raw, native, dict, long, correct, joint, correctionBonus, firstCost, model.codec != null, checkActive)
        val extra = if (joint && long) model.codec?.extra?.get(raw).orEmpty() else emptyMap()
        val pool = if (extra.isEmpty()) basePool else basePool.copy(
            paths = (extra.keys + basePool.paths).distinct().take(16),
            frequencies = basePool.frequencies + extra
        )
        val (paths, frequencies, repairs, recalled, choices) = pool
        val scores = model.scores(context, (choices + paths + recalled.map { it.text }).distinct(), checkActive)
        val decision = if (joint && scores.isNotEmpty()) {
            val input = model.codec?.pack(context, raw, native, pool, scores) ?: JointInput.pack(model::encode, context, raw, pool.shortlist().filter { it in scores },
                native, frequencies, paths, recalled, scores)
            if (input.words.isEmpty()) null else JointDecision(input, model.runJoint(input, checkActive), scores)
        } else null
        // Changes to correction order never weaken the display or tap-only requirements.
        val edits = repairs?.display(recalled, native, paths, raw, context, scores, correctionBonus).orEmpty()
            .let { options ->
                if (decision == null || options.size < 2) options else options.sortedByDescending {
                    (scores[it.text] ?: -12f) + decision.adjustment(it.text, options.first().text) - 0.12 * it.cost +
                        correctionBonus(it.pattern)
                }
            }
        val corrections = edits.map { LocalWord(CandidateWord("", it.text, "↺"), null, correction = true, pattern = it.pattern) }
        return rankCandidates(base, context, scores, frequencies, paths, corrections,
            canPromote = dict != null, ambiguous = repairs?.spelling == PinyinLexicon.Spelling.Ambiguous, decision = decision, bonus = bonus)
    }

    suspend fun afterCommit(editor: ModelEditor, text: String): LocalOrder? {
        if (!editor.bound || !prefs.lmNext.getValue()) return null
        val context = editor.afterCommit(text) ?: return null
        if (!editor.valid || context.none { it in '㐀'..'鿿' }) return null
        val job = currentCoroutineContext()
        return TextModels.use(editor) { model ->
            if (!editor.valid) return@use null
            val phrases = prefs.lmPhrases.getValue()
            val lexicon = if (phrases) dictionary() else null
            val predicted = model.predictions(context, phrases, lexicon?.let { it::commonPhrase }) { job.ensureActive() }
            val learning = editor.personalized && ModelPolicy.learning()
            val ending = if (learning) lexicon?.englishCompletion(LocalLearning.endings(context)) else null
            val sorted = orderPredictions(predicted, ending) {
                if (learning) LocalLearning.bonus(context, it) + editor.recentBonus(it) else 0.0
            }
            if (sorted.isEmpty()) return@use null
            LocalOrder(sorted.map { LocalWord(CandidateWord("", it, ""), null) }, 0, predictions = true)
        }
    }
}
