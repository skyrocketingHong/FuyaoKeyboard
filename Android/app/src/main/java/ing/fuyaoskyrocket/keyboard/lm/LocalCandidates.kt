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
    private companion object {
        val nextCacheId = AtomicLong()
        val reads = Dispatchers.IO.limitedParallelism(2)
    }
    internal var surrounding: (suspend (Boolean) -> CursorText?)? = null
    @Volatile internal var cacheId = nextCacheId.incrementAndGet()
        private set
    @Volatile internal var bound = false
        private set
    private val recent = ArrayDeque<String>()
    internal val keyTrace = KeyTrace()
    internal val canRecall get() = personalized && beforeCursor != null

    @Synchronized internal fun bind(active: Boolean): Long {
        val old = cacheId
        bound = active
        cacheId = nextCacheId.incrementAndGet()
        recent.clear()
        keyTrace.clear()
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
        keyTrace.clear()
        touches.incrementAndGet()
    }

    internal suspend fun read(right: Boolean): CursorText? = withContext(reads) {
        if (!valid || beforeCursor == null) return@withContext null
        val owner = cacheId
        val touched = touches.get()
        try {
            val provider = surrounding
            val result = if (provider != null) provider(right) else beforeCursor.invoke()?.let {
                CursorText(clipContext(it,128,true),"")
            }
            result?.takeIf { valid && owner == cacheId && touches.get() == touched }
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: RuntimeException) {
            null
        }
    }

    suspend fun context(): String? = read(false)?.left
    internal suspend fun afterCommit(text: String): String? = confirmed(text,false)?.left

    internal suspend fun confirmed(text: String, right: Boolean): CursorText? {
        if (!valid || text.isEmpty()) return null
        val expected = clipContext(text,128,true)
        var snapshot = read(right)
        if (valid && !snapshot?.left.isNullOrEmpty() && !snapshot.left.endsWith(expected)) {
            delay(24)
            snapshot = read(right)
        }
        if (!valid) return null
        val left = snapshot?.left.orEmpty()
        return when {
            left.isEmpty() -> CursorText(expected,"")
            left.endsWith(expected) -> snapshot
            expected.endsWith(left) -> CursorText(expected,"")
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

internal data class LocalWord(val word: CandidateWord, val engineIndex: Int?, val correction: Boolean = false, val pattern: String? = null,
                              val keyEdit: KeyEdit? = null, val requiresTap: Boolean = false, val personal: Boolean = false,
                              val conversion: Boolean = false)

internal class LocalOrder(
    val items: List<LocalWord>, val originals: Int, val predictions: Boolean = false, val usesModel: Boolean = true
) {
    val canConfirmFirst get() = items.isNotEmpty() && canConfirmImplicitly(0)
    // Explicit taps carry the displayed text; a shortcut must not accept an added suggestion.
    fun canConfirmImplicitly(index: Int): Boolean = !predictions &&
        (index >= items.size || items.getOrNull(index)?.let { !it.correction && !it.requiresTap } == true)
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
    predictions.firstOrNull()?.takeIf { it.isSentenceMark() }?.let { mark ->
        val alternatives = predictions.filterNot { it.isSentenceMark() }
        if (alternatives.isEmpty()) return listOf(mark.text)
        return listOf(mark.text) + orderPredictions(alternatives, null, bonus).take(PREDICTION_LIMIT - 1)
    }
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

/** Keep an inferred stop, but allow one confirmed long-prefix completion alongside its punctuation.
 * Personal completions come from successful choices and must be scored by the same decoder. */
internal fun orderContinuations(predictions: List<Prediction>, ending: String?, recall: List<Recall>,
                                scores: Map<String, Float>, bonus: (String) -> Double): List<String> {
    if (recall.isEmpty()) return orderPredictions(predictions, ending, bonus)
    val stop = predictions.firstOrNull()?.takeIf { it.isSentenceMark() }
    val extra = recall.mapNotNull { hit ->
        val score = scores[hit.text]?.takeIf { it.isFinite() } ?: return@mapNotNull null
        if (stop != null && !hit.exact || !hit.exact && score < -6.8f) return@mapNotNull null
        val evidence = (if (hit.exact) 0.5 else 0.0) + 0.1 * hit.count.coerceAtMost(5)
        Prediction(hit.text, score + evidence)
    }
    if (stop != null) {
        val alternative = extra.maxByOrNull { it.score + bonus(it.text) }
        val words = orderPredictions(predictions, null, bonus)
        return (listOfNotNull(stop.text, alternative?.text) + words.drop(1)).distinct().take(PREDICTION_LIMIT)
    }
    val result = orderPredictions(predictions + extra, ending, bonus).toMutableList()
    // A matching long prefix may introduce one weak hint even when the base list is already full.
    val hint = extra.firstOrNull { item -> recall.any { it.text == item.text && it.exact } }
    if (hint != null && hint.text !in result) result.add(minOf(3, result.size), hint.text)
    return result.take(PREDICTION_LIMIT)
}

internal object LocalCandidates {
    private val prefs get() = AppPrefs.getInstance().keyboard
    private var lexicon: PinyinLexicon? = null
    private var stamp = 0L

    @Synchronized internal fun dictionary(): PinyinLexicon {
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
                     dictionaryId: String, adapter: String?, schema: String = "", keyEvidence: KeyEvidence? = null,
                     preserve: (LocalOrder?) -> Unit = {}): LocalOrder? {
        if (!editor.valid || !editor.bound) return null
        val cursor = if (editor.bound && prefs.lmContext.getValue()) editor.read(prefs.lmRight.getValue()) else null
        val context = cursor?.left.orEmpty()
        val long = (generate || adapter != null) && prefs.lmSentences.getValue()
        val correct = (generate || adapter != null) && prefs.lmCorrection.getValue()
        val learning = editor.personalized && ModelPolicy.learning() && LocalLearning.ready
        if (!long && !correct && !prefs.lmContext.getValue() && !learning) return null
        val job = currentCoroutineContext()
        return TextModels.use(editor) { model ->
            val adapted = if (adapter == null) null else model.codec?.adapter?.resolve(adapter, raw, dictionary(), base.map { it.text })
            val dict = if (generate || adapted != null) dictionary() else null
            val recall = if (learning && editor.canRecall && schema.isNotEmpty())
                LocalLearning.recall(schema, dictionaryId, raw, if (generate) raw else adapted) else emptyList()
            rankWith(model, context, adapted ?: raw, base, dict, long, correct,
                bonus = { if (learning) editor.recentBonus(it) + LocalLearning.bonus(context, it, dictionaryId, raw) else 0.0 },
                correctionBonus = { if (learning) LocalLearning.correctionBonus(it) else 0.0 },
                recall = recall, cursor = cursor, preserve = preserve, keyEvidence = keyEvidence.takeIf { adapted == null }) {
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
                      firstCost: ((String) -> Double)? = null, unified: Boolean = false,
                      keyEvidence: KeyEvidence? = null, checkActive: () -> Unit): Pool {
        val paths = if (long) dict?.sentences(raw, checkActive, joint, firstCost).orEmpty() else emptyList()
        val mixed = dict?.isEnglish(raw) == true || (paths.none { it.all { ch -> ch in '㐀'..'鿿' } } && paths.any { phrase ->
            phrase.any { it in 'A'..'Z' } || (phrase.first() !in 'a'..'z' && phrase.any { it in 'a'..'z' })
        })
        val frequencies = dict?.frequencies(raw).orEmpty()
        val repairs = if (correct && !mixed && frequencies.values.none { it >= 1000 })
            dict?.repairs(raw, checkActive, unified, keyEvidence) else null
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
                          recall: List<Recall> = emptyList(), keyEvidence: KeyEvidence? = null,
                          cursor: CursorText? = null, preserve: (LocalOrder?) -> Unit = {},
                          checkActive: () -> Unit = {}): LocalOrder? {
        if (model.codec == null && raw.length > 80) return null
        val native = base.map { it.text }
        val joint = model.joint != null && dict != null && raw.length in 2..(if (model.codec != null) 128 else 80) && raw.all { it in 'a'..'z' }
        val firstCost = if (joint && long && context.isNotBlank()) model.initialCosts(context, checkActive) else null
        val basePool = pool(context, raw, native, dict, long, correct, joint, correctionBonus, firstCost, model.codec != null, keyEvidence, checkActive)
        val extra = if (joint && long) model.codec?.extra?.get(raw).orEmpty() else emptyMap()
        // Keep explicit correction and native slots. Only confirmed spelling hits may add a new path.
        val personal = recall.map { it.text }.filter { word ->
            word !in native && word !in extra && word !in basePool.paths &&
                basePool.recalled.none { it.text == word }
        }.distinct().take(8)
        val pool = if (extra.isEmpty() && personal.isEmpty()) basePool else basePool.copy(
            paths = (personal + extra.keys + basePool.paths).distinct().take(16),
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
                        correctionBonus(it.pattern) + it.keyBonus
                }
            }
        val corrections = edits.map { LocalWord(CandidateWord("", it.text, "↺"), null, correction = true, pattern = it.pattern, keyEdit = it.keyEdit) }
        val fuzzy = keyEvidence?.fuzzy
        val protect = fuzzy != null && dict != null &&
            dict.nativeAlias(raw, native.firstOrNull().orEmpty(), fuzzy)
        val now = System.currentTimeMillis()
        val established = recall.filter { it.established(now) }.associateBy { it.text }
        fun ranked(extra: Map<String,Double>) = rankCandidates(base, context, scores, frequencies, paths, corrections,
            canPromote = dict != null && !protect,
            ambiguous = repairs?.spelling == PinyinLexicon.Spelling.Ambiguous, decision = decision,
            personalPaths = personal.toSet(), established = established.keys) { word ->
            val repeated = established[word]?.let { 0.45 * kotlin.math.ln1p(it.count.toDouble()).coerceAtMost(3.0) } ?: 0.0
            bonus(word) + repeated + ((extra[word] ?: 0.0) * 0.45).coerceIn(-0.9,0.9)
        }
        val original = ranked(emptyMap())
        if (cursor == null || cursor.right.isBlank() || protect) return original
        preserve(original)
        val gains = model.insertionGains(cursor, (choices + paths).distinct(), checkActive)
        return if (gains.isEmpty()) original else ranked(gains)
    }

    suspend fun predict(editor: ModelEditor, text: String?, dictionaryId: String, preserve: (LocalOrder?) -> Unit): LocalOrder? {
        if (!editor.bound || !prefs.lmNext.getValue()) return null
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
            val lexicon = if (phrases) dictionary() else null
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
                if (learning) LocalLearning.bonus(context, it, dictionaryId) + editor.recentBonus(it) else 0.0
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
