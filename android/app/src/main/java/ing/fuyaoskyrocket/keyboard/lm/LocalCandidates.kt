// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.lm

import ing.fuyaoskyrocket.keyboard.core.CandidateWord
import ing.fuyaoskyrocket.keyboard.rime.RimeRepository
import kotlinx.coroutines.*
import java.util.concurrent.atomic.AtomicLong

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
    @Synchronized internal fun forgetRecent() = recent.clear()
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

    internal data class Pool(
        val paths: List<String>, val frequencies: Map<String, Int>,
        val repairs: PinyinLexicon.Repairs?, val recalled: List<PinyinLexicon.Repair>,
        val choices: List<String>, val complete: Set<String> = emptySet(),
        val abbreviated: Map<String, Int> = emptyMap(), val v6: Boolean = false,
        val grades: Map<String, Int> = emptyMap(), val enhanced: Boolean = false
    ) {
        fun shortlist(reduced: Boolean = false): List<String> {
            val constrained = enhanced && reduced
            val nativeSlots = if (constrained) 4 else if (v6) 6 else 8
            val pathSlots = if (constrained) 3 else 13 - nativeSlots
            // A high-ranked path can also occur deep in the Rime page. Deduplicate
            // against reserved slots only and retain the original engine index in pack().
            val reserved = if (enhanced) choices.take(nativeSlots) else choices
            val proposed = paths.filterNot { it in reserved }.toMutableList()
            if (enhanced) {
                val whole = proposed.filter { grades[it] == 1 }.maxByOrNull { abbreviated[it] ?: 0 }
                if (whole != null && (abbreviated[whole] ?: 0) > 0) {
                    val index = proposed.indexOf(whole)
                    if (index >= pathSlots) java.util.Collections.swap(proposed, pathSlots - 1, index)
                }
            }
            val edits = recalled.take(3).map { it.text }
            val sentences = if (enhanced && !constrained && edits.size < 3) proposed.drop(pathSlots)
                .filter { it.length >= 6 && it in complete && (grades[it] ?: 0) == 0 }
                .take(3 - edits.size) else emptyList()
            return (choices.take(nativeSlots) + proposed.take(pathSlots) + edits + sentences +
                choices.drop(nativeSlots) + paths + recalled.map { it.text }).distinct()
        }
    }

    internal fun pool(context: String, raw: String, native: List<String>, dict: PinyinLexicon?,
                      long: Boolean, correct: Boolean, joint: Boolean, correctionBonus: (String) -> Double,
                      firstCost: ((String) -> Double)? = null, unified: Boolean = false,
                      keyEvidence: KeyEvidence? = null, graph: PinyinPaths? = null, query: FloatArray? = null, checkActive: () -> Unit): Pool {
        val generated = KeyboardModel.generate(dict, raw, long, joint, firstCost, graph, context, query, checkActive)
        val (paths, frequencies) = generated
        val repairs = if (correct) KeyboardModel.correct(dict, raw, generated, unified, keyEvidence, checkActive) else null
        val recalled = repairs?.shortlist(native, paths, correctionBonus).orEmpty()
        checkActive()
        val first = native.firstOrNull().orEmpty()
        val choices = native.filter { generated.enhanced || it.length == first.length || it in frequencies ||
            graph != null && it in paths }.take(if (graph != null || context.isNotEmpty() && first.length == 1) 16 else 8)
        return Pool(paths, frequencies, repairs, recalled, choices, generated.complete, generated.abbreviated, graph != null, generated.grades, generated.enhanced)
    }

    internal fun rankWith(model: CharacterModel, context: String, raw: String, base: Array<CandidateWord>,
                          dict: PinyinLexicon?, long: Boolean, correct: Boolean,
                          bonus: (String) -> Double, correctionBonus: (String) -> Double,
                          recall: List<Recall> = emptyList(), keyEvidence: KeyEvidence? = null,
                          v6Pinyin: Boolean = true, wholeCandidate: Boolean = true,
                          cursor: CursorText? = null, preserve: (LocalOrder?) -> Unit = {},
                          checkActive: () -> Unit = {}): LocalOrder? {
        if (model.codec == null && raw.length > 80) return null
        val native = base.map { it.text }
        val mixed = KnowledgeLexicon.mixed(raw)
        if (mixed && model.codec?.paths?.enhanced != true) return null
        val joint = model.joint != null && dict != null && raw.length in 2..(if (model.codec != null) 128 else 80) && (mixed || raw.all { it in 'a'..'z' })
        val graph = model.codec?.paths?.takeIf { v6Pinyin && long && joint }
        val budget = graph?.scoreLimit ?: JointInput.COUNT
        var query: FloatArray? = null
        val firstCost = if (joint && long && context.isNotBlank() && budget == JointInput.COUNT)
            model.initialCosts(context, checkActive) { query = it } else null
        val basePool = pool(context, raw, native, dict, long, correct, joint, correctionBonus, firstCost,
            model.codec != null, keyEvidence, graph, query, checkActive)
        val extra = if (joint && long) model.codec?.extra?.get(raw).orEmpty() else emptyMap()
        // Keep explicit correction and native slots. Only confirmed spelling hits may add a new path.
        val personal = recall.map { it.text }.filter { word ->
            word !in native && word !in extra && word !in basePool.paths &&
                basePool.recalled.none { it.text == word }
        }.distinct().take(8)
        val pool = if (extra.isEmpty() && personal.isEmpty()) basePool else basePool.copy(
            paths = (if (basePool.v6) personal.take(2) + extra.keys.take(2) + basePool.paths +
                personal.drop(2) + extra.keys.drop(2) else personal + extra.keys + basePool.paths).distinct().take(if (graph?.neural == true) 32 else 16),
            frequencies = basePool.frequencies + extra
        )
        val (paths, frequencies, repairs, recalled, choices) = pool
        val scoring = if (pool.v6) pool.shortlist(budget == 8).filter { it.length in 1..32 }.take(budget)
            else (choices + paths + recalled.map { it.text }).distinct()
        val scores = model.scores(context, scoring, checkActive)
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
            canPromote = dict != null && !protect && !mixed && (!pool.v6 || wholeCandidate && dict.isEnglish(raw).not()),
            complete = pool.complete, abbreviated = pool.abbreviated, grades = pool.grades, enhanced = pool.enhanced,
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

}
