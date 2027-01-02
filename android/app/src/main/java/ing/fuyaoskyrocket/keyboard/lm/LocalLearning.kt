// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.lm

import android.os.CancellationSignal
import ing.fuyaoskyrocket.keyboard.data.BackupTransfer
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.currentCoroutineContext
import ing.fuyaoskyrocket.keyboard.data.prefs.AppPrefs
import ing.fuyaoskyrocket.keyboard.KeyboardApplication
import ing.fuyaoskyrocket.keyboard.profiles.Profiles
import ing.fuyaoskyrocket.keyboard.nativeime.PersonalSource
import ing.fuyaoskyrocket.keyboard.nativeime.PersonalEdge
import kotlinx.coroutines.flow.MutableStateFlow
import java.io.File
import java.security.MessageDigest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

internal fun learningId(text: String) =
    MessageDigest.getInstance("SHA-256").digest(text.encodeToByteArray()).toHexString().take(24)

// Keep dictionary completions separate from ordinary ranking counts. The
// persisted key contains two digests, never the spelling or the editor text.
private fun englishContext(text: String): String? {
    val end = text.takeLast(2)
    if (end.length != 2 || !end.all { it in '㐀'..'鿿' }) return null
    return learningId("en\u0000$end")
}

internal fun mixedLearningKey(context: String, word: String): String? {
    val tail = context.takeLast(2) + word.takeLast(22)
    val ending = tail.takeLastWhile { it in 'a'..'z' || it in 'A'..'Z' }
    if (ending.length !in 3..20) return null
    val pair = englishContext(tail.dropLast(ending.length)) ?: return null
    return learningId(ending.lowercase()) + pair
}

internal fun learnedEndings(context: String, counts: Map<String, Int>): List<String> {
    val pair = englishContext(context) ?: return emptyList()
    return counts.entries.filter { it.value > 0 && it.key.length == 48 && it.key.endsWith(pair) }
        .sortedByDescending { it.value }.map { it.key.take(24) }
}

// Use only committed text for training. Never fetch additional editor context.
internal fun predictionKey(prior: String) =
    if (prior.isBlank()) "" else learningId("next:" + prior.takeLast(8))

data class LearnFeedback(
    val schema: String, val dictionary: String, val code: String, val position: Int, val first: String,
    val correction: String? = null, val offeredCorrection: Boolean = false, val offeredPattern: String? = null,
    val prediction: Boolean = false, var priorKey: String = ""
) {
    internal var reading: String? = null
    internal var assembled = false
    internal var inDictionary: Boolean? = null
    internal var personalOffered = false
    internal var personalPicked = false
    internal var committed: Stamp? = null
    internal var technical = false
    internal var eventId = ""
    internal var keyUpdate: KeyUpdate? = null
    override fun toString() = "LearnFeedback(position=$position)"
}

/** Only text accepted by this input connection contributes. Never query the editor for training data. */
internal fun acceptableCommit(text: String, technical: Boolean = false) =
    text.isNotBlank() && text.length <= 128 && safeContent(text) &&
        (text.none(Char::isDigit) || technical && technicalTerm(text))

internal class CommitLearning(private val record: (String, String, LearnFeedback?) -> Unit) {
    constructor(record: (String, String) -> Unit) : this({ prior, word, _ -> record(prior, word) })
    private var previous = ""

    var lastId: String? = null
        private set

    private var pendingDeletion: Pair<Int, String>? = null

    fun reset() {
        previous = ""
        lastId = null
        pendingDeletion = null
    }

    fun waitForDeletion(cursor: Int, id: String) {
        if (cursor > 0) pendingDeletion = cursor to id
    }

    fun confirmedDeletion(oldStart: Int, oldEnd: Int, start: Int, end: Int): String? {
        val (cursor, word) = pendingDeletion ?: return null
        pendingDeletion = null
        return word.takeIf { oldStart == cursor && oldEnd == cursor && start == cursor - 1 && start == end }
    }

    fun delivered(text: String, accepted: Boolean, enabled: Boolean, access: ModelAccess, feedback: LearnFeedback? = null) {
        if (!accepted || !enabled || !access.personalized || !acceptableCommit(text,access == ModelAccess.Context && feedback?.technical == true)) {
            reset()
            return
        }
        pendingDeletion = null
        lastId = if (access == ModelAccess.Context && feedback != null) {
            newSource().also { feedback.eventId = it }
        } else null
        val event = if (access == ModelAccess.Context && feedback?.prediction == true)
            feedback.also { it.priorKey = predictionKey(previous) } else feedback
        val limit = if (access == ModelAccess.Context) 32 else 2
        record(previous.takeLast(limit), text, event)
        previous = (previous + text.takeLast(limit)).takeLast(limit)
    }
}

internal data class LearningView(
    val receipts: List<Receipt>, val termCount: Int, val decisions: Map<String, Decision>,
    val versions: List<PersonalModel>, val bytes: Long,
    val lastRun: Long, val pairs: Int, val hasCoverage: Boolean, val unchanged: Boolean, val lifetime: Long, val added: Int, val links: Int,
    val frequencies: Map<String,Int> = emptyMap()
)

/** SQLite is only accessed on a background dispatcher. Ranking reads the in-memory snapshot. */
internal object LocalLearning {
    private val writer = Dispatchers.IO.limitedParallelism(1)
    private val app get() = KeyboardApplication.getInstance()
    private val prefs get() = AppPrefs.getInstance().keyboard
    private val store by lazy { LearningStore() }
    private val legacy by lazy { LearningStore(legacy = true) }
    @Volatile private var decisions = Preferences()
    private var receipts = ArrayDeque<Receipt>()
    private val terms = object : LinkedHashMap<String,String>(256, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String,String>?) = size > 2048
    }
    private val manual = hashSetOf<String>()
    private var previousUse = 0L
    private var versions = emptyList<PersonalModel>()
    private var scores = PersonalScores(decisions)
    private var memory = PhraseMemory(decisions)
    @Volatile private var loaded = false
    @Volatile private var transferring = false
    @Volatile private var importing = false
    val ready get() = loaded && !transferring && !importing
    private val comparisons = hashSetOf<Stamp>()
    private var latestSelection: Triple<String, Stamp, Int>? = null
    val revision = MutableStateFlow(0L)
    val vocabularyRevision = MutableStateFlow(0L)

    private fun codeId(dictionary: String, code: String) =
        if (dictionary.isBlank() || code.isEmpty()) "" else learningId("code:$dictionary:$code")

    private fun load() {
        if (loaded) return
        check(!app.isDirectBootMode)
        val stored = store.read()
        val epoch = stored.preferences.associationEpoch
        val data = if (epoch == Stamp()) stored else stored.withoutAssociations(epoch, legacyOnly = true)
        if (data != stored) store.edit(data, stored.receipts, emptySet(), emptyList())
        decisions = data.preferences
        receipts = ArrayDeque(data.receipts)
        terms.putAll(store.activeTerms(data.receipts.takeLast(2048)))
        versions = store.versions()
        manual.addAll(store.manualIds())
        rebuild()
        loaded = true
        vocabularyRevision.value++
        if (comparisons.size >= MIN_PAIRS && store.lastEvidence != evidenceHash(personalPairs(receipts.toList())))
            PersonalTraining.schedule(trainingDelay(store.lastTraining,System.currentTimeMillis()))
    }

    private fun rebuild() {
        comparisons.clear()
        personalPairs(receipts.toList()).mapTo(comparisons) { it.key }
        scores = PersonalScores(decisions)
        memory = PhraseMemory(decisions)
        for (row in receipts) {
            scores.add(row)
            memory.add(row, terms)
        }
    }

    private fun changed() { revision.value++ }

    fun prepare() {
        if (app.isDirectBootMode || ModelPolicy.restoring || loaded) return
        // Manual terms remain available with automatic learning disabled.
        if (!ModelPolicy.learning() && !File(app.noBackupFilesDir, "zh-Hans/personal-v1.db").isFile) return
        app.coroutineScope.launch(writer) {
            runCatching { synchronized(this@LocalLearning) { if (!ModelPolicy.restoring) load() } }
                .onFailure { ModelLog.add(ModelEvent.Learning, code="LOAD_FAILED") }
        }
    }

    suspend fun clearAssociations() = withContext(writer) {
        synchronized(this@LocalLearning) {
            load()
            ModelPolicy.invalidate()
            val clean = Ledger(decisions, receipts.toList()).withoutAssociations(next())
            applyEdit(clean, emptySet(), emptyList())
        }
    }

    suspend fun importCommitted(marker: String) = withContext(writer) { store.importCommitted(marker) }

    /** The same writer orders imports, selections and edits. Never hold the ranking monitor
     * across a bulk transaction: while it runs the IME can still decode the base dictionary. */
    suspend fun importWords(batch: ImportedHistory, marker: String?, enabled: Boolean,
                            progress: (ImportProgress) -> Unit) = withContext(writer) {
        val policy = synchronized(this@LocalLearning) {
            check(!ModelPolicy.restoring && !app.isDirectBootMode)
            load()
            importing = true
            decisions
        }
        try {
            val result = store.importWords(batch,marker,enabled,policy) { step ->
                ensureActive()
                check(!ModelPolicy.restoring)
                progress(step)
            }
            if (result.added + result.updated > 0 || marker != null) {
                val explicit = store.manualIds()
                synchronized(this@LocalLearning) {
                    manual.clear()
                    manual.addAll(explicit)
                    changed()
                }
                if (marker == null) PersonalTraining.nativeChanged(emptySet()) else PersonalTraining.vocabularyMigrated()
                PersonalTraining.schedule()
            }
            result
        } finally {
            importing = false
            vocabularyRevision.value++
        }
    }

    suspend fun count(language: String) = withContext(Dispatchers.IO) {
        check(!app.isDirectBootMode && !ModelPolicy.restoring)
        store.termCount(language)
    }

    fun pinned(word: String) = ready && decisions.decisions[learningId(word)]?.choice == Choice.Pin

    fun frequency(language: String, word: String): Double {
        if (!ready || decisions.blocks(wordId(language,word))) return 0.0
        return PersonalTraining.weight(wordDictionary(language),word,decisions)
    }

    private var checkedAliases = -1L
    private var hasAliases = false

    @Synchronized fun sentenceSource(method: String): PersonalSource? {
        if (!ready || ModelPolicy.restoring) return null
        val version = revision.value
        if (checkedAliases != version) {
            hasAliases = store.index.hasAliases()
            checkedAliases = version
        }
        if (!hasAliases) return null
        return PersonalSource(version) { prefix, starts -> sentenceWords(method, prefix, starts, version) }
    }

    @Synchronized private fun sentenceWords(
        method: String, prefix: String, starts: List<Int>, version: Long
    ): List<PersonalEdge> {
        if (!ready || ModelPolicy.restoring || version != revision.value) return emptyList()
        val keys = starts.mapTo(hashSetOf()) { alias(method, prefix.substring(it).replace("'", "")) }
        return store.index.aliases(keys, "pinyin", terms).flatMap { match ->
            val hit = match.hit
            val id = learningId(hit.text)
            if (decisions.blocks(id) || !hit.manual && !prefs.lmSpecial.getValue() && technicalTerm(hit.text))
                return@flatMap emptyList()
            match.detail?.sentenceEdges(hit, method, prefix, starts).orEmpty()
        }
    }

    @Synchronized fun recall(schema: String, dictionary: String, raw: String, pinyin: String?): List<Recall> {
        if (!ready || ModelPolicy.restoring || !schema.startsWith("native:")) return emptyList()
        val method = schema.removePrefix("native:")
        val language = wordLanguage(method)
        if (dictionary != wordDictionary(language)) return emptyList()
        val automatic = ModelPolicy.learning() && prefs.lmRecall.getValue() && prefs.lmMemory.getValue()
        val keys = buildSet {
            addAll(queryAliases(method,raw))
            add(actualId(schema, dictionary, raw))
            if (raw != raw.lowercase()) add(actualId(schema, dictionary, raw.lowercase()))
            if (!pinyin.isNullOrEmpty()) add(spellingId(pinyin))
        }
        val explicit = store.index.aliases(keys, language, terms).mapNotNull { match ->
            val detail = match.detail ?: return@mapNotNull match.hit
            detail.alignedRecall(match.hit, method, raw)
        }
        val learned = if (automatic) {
            val direct = store.index.lookup(keys.toList(),language,terms)
            if (language == "pinyin") direct + memory.lookup(schema,dictionary,raw,pinyin)
                .filterNot { learningId(it.text) in manual } else direct
        } else emptyList()
        return (explicit + learned).asSequence().filter {
            !decisions.blocks(wordId(language,it.text)) && (it.manual || prefs.lmSpecial.getValue() || !technicalTerm(it.text))
        }.distinctBy { it.text }.sortedWith(compareByDescending<Recall> { it.pinned }
            .thenByDescending { it.manual }.thenByDescending { it.count }.thenByDescending { it.used }).take(16).toList()
    }

    @Synchronized fun continuations(context: String, dictionary: String): List<Recall> {
        if (!ModelPolicy.learning() || !prefs.lmRecall.getValue() || !ModelPolicy.associations ||
            dictionary != wordDictionary("pinyin")) return emptyList()
        return memory.next(context)
    }

    @Synchronized fun endings(context: String) = englishContext(context)?.let {
        learnedEndings(context, scores.endings(it))
    }.orEmpty()
    @Synchronized fun english(context: String): String? {
        if (!prefs.lmSpecial.getValue() || !prefs.lmRecall.getValue() || !ModelPolicy.associations) return null
        val prefix = englishContext(context) ?: return null
        val keys = scores.endings(prefix).filterValues { it >= 2 }
        if (keys.isEmpty()) return null
        for ((id,word) in terms.entries.toList().asReversed()) {
            val suffix = word.takeLastWhile { it in 'a'..'z' || it in 'A'..'Z' }
            if (suffix.length !in 3..16 || !safeContent(suffix) || decisions.blocks(id) ||
                decisions.blocks(learningId(suffix))) continue
            if (learningId(suffix.lowercase()) + prefix in keys) return suffix
        }
        return null
    }
    @Synchronized fun correctionBonus(pattern: String) = scores.correction(pattern)
    @Synchronized fun bonus(context: String, word: String, dictionary: String = "", code: String = ""): Double {
        val id = learningId(word)
        if (technicalTerm(word) && !prefs.lmSpecial.getValue()) return 0.0
        if (decisions.blocks(id)) return 0.0
        val trained = PersonalTraining.weight(dictionary.ifEmpty { wordDictionary("pinyin") }, word,decisions)
        val contextual = context.isNotEmpty() && ModelPolicy.associations
        val ctx = if (contextual) learningId(context.takeLast(2)) else ""
        val key = if (contextual && code.isEmpty()) predictionKey(context) else codeId(dictionary, code)
        return scores.bonus(id, ctx, 0, versions.firstOrNull(), key, trained) + scores.code(id, key)
    }

    private fun next() = Stamp(store.clock + 1, store.source)

    fun record(context: String, word: String, feedback: LearnFeedback? = null) {
        val ticket = ModelPolicy.current
        if (!ModelPolicy.learning(ticket) || !acceptableCommit(word,feedback?.technical == true)) return
        val active = Profiles.current()?.takeIf { it.native } ?: return
        val language = wordLanguage(active.method)
        if (feedback != null && feedback.dictionary != wordDictionary(language)) return
        app.coroutineScope.launch(writer) {
            try {
                if (!ModelPolicy.learning(ticket)) return@launch
                if (word.any(Char::isDigit) && !prefs.lmSpecial.getValue()) return@launch
                val choiceAllowed = feedback != null && feedback.position > 0 && prefs.lmMemory.getValue()
                // Do not hold the score cache lock while reading packaged lexical tables.
                val dictionary = if (choiceAllowed && isPhrase(word) && !feedback.schema.startsWith("native:"))
                    runCatching { LocalCandidates.dictionary() }.getOrNull() else null
                synchronized(this@LocalLearning) {
                    if (!ModelPolicy.learning(ticket)) return@launch
                    load()
                    val id = wordId(language, word)
                    val choice = decisions.decisions[id]?.choice
                    if (choice == Choice.Ignore) return@launch
                    val first = feedback?.first.orEmpty()
                    val recoverable = choiceAllowed && (word.length <= 16 || ModelPolicy.sentences) && wordAllowed(language,word)
                    val text = word.takeIf { recoverable }
                    val association = language == "pinyin" && ModelPolicy.associations
                    val evidence = if (recoverable) {
                        val parent = receipts.lastOrNull()?.takeIf {
                            it.language == language && it.key.source == store.source && it.memory != null && !it.undo &&
                                terms[it.word]?.let(context::endsWith) == true
                        }?.key
                        PhraseEvidence.learn(word, context, feedback, dictionary,
                            decisions.associationEpoch.takeIf { association }, parent)
                    } else null
                    val stamp = next()
                    val now = System.currentTimeMillis()
                    val detail = if (recoverable) WordDetail.learned(language,feedback.reading,
                        feedback.assembled && prefs.lmAutoWords.getValue(),now,stamp, feedback.inDictionary) else null
                    val aliases = detail?.aliases(word).orEmpty()
                    val r = Receipt(stamp, now, id,
                        context.takeIf { association && it.isNotEmpty() }?.takeLast(2)?.let(::learningId).orEmpty(),
                        first.takeIf { it != word && acceptableCommit(it,feedback?.technical == true) }?.let { wordId(language,it) }.orEmpty(),
                        feedback?.position ?: 0, feedback?.offeredCorrection == true, feedback?.correction != null,
                        (feedback?.correction ?: feedback?.offeredPattern)?.let(::learningId).orEmpty(),
                        if (association) mixedLearningKey(context, word).orEmpty() else "",
                        feedback?.let { if (it.prediction) it.priorKey.takeIf { association } else codeId(it.dictionary, it.code) }.orEmpty(),
                        scores.count(id) > 0, language = language, memory = evidence?.copy(aliases = aliases), prediction = feedback?.prediction == true,
                        personalOffered = feedback?.personalOffered == true, personalPicked = feedback?.personalPicked == true)
                    if (!ModelPolicy.learning(ticket)) return@launch
                    append(r, text, if (choice == Choice.Delete && recoverable) decisions.change(id,Choice.Normal,r.key,language) else null, detail)
                    feedback?.committed = r.key
                    latestSelection = feedback?.let { Triple(it.eventId, r.key, word.length) }
                    ModelLog.add(ModelEvent.Learning, code="RECORDED")
                }
            } catch (_: Exception) { ModelLog.add(ModelEvent.Learning, code="WRITE_FAILED") }
        }
    }

    private fun append(r: Receipt, text: String?, prefs: Preferences?, detail: WordDetail? = null) {
        val evict = receipts.firstOrNull()?.takeIf { receipts.size >= Ledger.LIMIT }
        if (!r.undo && r.memory != null && !r.derived) previousUse = store.index.lastUse(r.word,r.key.source)
        store.append(r, text, evict, prefs, receipts.lastOrNull()?.takeIf { it.key == r.undoOf }, detail, previousUse)
        if (evict != null) receipts.removeFirst()
        if (text != null) terms[r.word] = text
        receipts.addLast(r)
        if (prefs != null) {
            decisions = prefs
            scores.preferences = prefs
            memory.preferences = prefs
        }
        if (evict != null) {
            scores.remove(evict)
            memory.remove(evict.key)
        }
        val removed = evict != null && comparisons.remove(evict.key)
        val withdrew = r.undoOf?.let(comparisons::remove) == true
        val learned = r.comparison() && comparisons.add(r.key)
        if ((removed || withdrew || learned) && comparisons.size >= MIN_PAIRS)
            PersonalTraining.schedule(trainingDelay(store.lastTraining,System.currentTimeMillis()))
        scores.add(r)
        memory.add(r, terms)
        changed()
    }

    fun finish(ticket: Long, spans: List<SelectedSpan>, sent: Boolean) {
        if (spans.isEmpty() || !ModelPolicy.learning(ticket) || !ModelPolicy.sentences) return
        app.coroutineScope.launch(writer) {
            runCatching {
                if (!ModelPolicy.learning(ticket) || !ModelPolicy.sentences) return@launch
                val dictionary = if (spans.first().feedback.schema.startsWith("native:")) null
                    else runCatching { LocalCandidates.dictionary() }.getOrNull()
                synchronized(this@LocalLearning) {
                    if (!ModelPolicy.learning(ticket) || !ModelPolicy.sentences) return@launch
                    val owners = spans.map { it.feedback.committed ?: return@launch }
                    val active = effectiveReceipts(receipts.takeLast(128)).associateBy { it.key }
                    val language = active[owners.first()]?.language ?: return@launch
                    if (spans.indices.any { active[owners[it]]?.word != wordId(language,spans[it].text) }) return@launch
                    val combinations = if (prefs.lmAutoWords.getValue()) compounds(spans,dictionary) else emptyList()
                    for (compound in combinations) {
                        val word = compound.word
                        val id = wordId(language,word)
                        if (decisions.blocks(id) || id in decisions.removed || !ModelPolicy.learning(ticket)) continue
                        val source = compound.owner.feedback
                        val choice = LearnFeedback(source.schema,source.dictionary,compound.code,0,"")
                        val evidence = PhraseEvidence.learn(word,"",choice,dictionary,decisions.associationEpoch,null)
                        val code = codeId(source.dictionary,compound.code)
                        append(Receipt(next(),System.currentTimeMillis(),id,code=code,memory=evidence,
                            prediction=false,derived=true, language=language),word.takeUnless { id in terms },null)
                    }
                    spans.forEach { it.combined = true }
                    if (sent) for (owner in owners) {
                        val original = active.getValue(owner)
                        if (!ModelPolicy.learning(ticket) || receipts.takeLast(128).any { it.retained == owner }) continue
                        append(Receipt(next(),System.currentTimeMillis(),original.word,retained=owner,language=language),null,null)
                    }
                }
            }.onFailure { ModelLog.add(ModelEvent.Learning,code="FINISH_FAILED") }
        }
    }

    fun undo(ticket: Long, id: String) {
        app.coroutineScope.launch(writer) {
            runCatching {
                synchronized(this@LocalLearning) {
                    if (!ModelPolicy.learning(ticket)) return@launch
                    val last = receipts.lastOrNull() ?: return@launch
                    val selected = latestSelection ?: return@launch
                    if (!last.undo && selected.first == id && selected.second == last.key && last.key.source == store.source &&
                        System.currentTimeMillis() - last.time in 0..2500L) {
                        val partial = selected.third > 1
                        append(last.copy(key=next(), undo=true, undoOf=last.key, memory=null, partial=partial), null,null)
                        latestSelection = null
                    }
                }
            }.onFailure { ModelLog.add(ModelEvent.Learning,code="UNDO_FAILED") }
        }
    }

    private suspend fun <T> editWords(action: () -> T): T = withContext(writer) {
        synchronized(this@LocalLearning) {
            check(!ModelPolicy.restoring && !app.isDirectBootMode)
            load()
            action()
        }
    }

    suspend fun words(language: String) = withContext(Dispatchers.IO) {
        val prefs = synchronized(this@LocalLearning) {
            check(!ModelPolicy.restoring && !app.isDirectBootMode)
            load()
            decisions
        }
        store.personalWords(language,prefs) { ensureActive() }
    }

    suspend fun historyPages(language: String, text: String, recent: Boolean, version: Long): HistoryPages {
        val snapshot = withContext(Dispatchers.IO) {
            synchronized(this@LocalLearning) {
                check(!ModelPolicy.restoring && !app.isDirectBootMode)
                load()
                decisions
            }
        }
        fun verify() {
            check(!ModelPolicy.restoring && !app.isDirectBootMode && version == revision.value)
        }
        val query = text.trim().takeIf(String::isNotEmpty)?.let(::PersonalWordQuery)
        return HistoryPages(text, window = { offset, limit ->
            verify()
            suspendCancellableCoroutine { continuation ->
                val signal = CancellationSignal()
                continuation.invokeOnCancellation { signal.cancel() }
                continuation.resumeWith(runCatching {
                    store.historyWindow(language, snapshot, recent, query, offset, limit, signal)
                })
            }
        }, load = { ids, search ->
            val job = currentCoroutineContext()
            verify()
            store.personalWords(language, snapshot, ids, search) {
                job.ensureActive()
                verify()
            }
        })
    }

    suspend fun candidateChoice(language: String, word: String): Choice? = editWords {
        val id = wordId(language,word)
        if (!store.contains(id)) null else decisions.decisions[id]?.choice ?: Choice.Normal
    }

    suspend fun candidateIsManual(language: String, word: String): Boolean = editWords {
        store.detail(wordId(language,word))?.manual == true
    }

    suspend fun saveWord(language: String, text: String, readings: List<String>, previous: String?,
                         mode: Choice? = null, ticket: Long? = null) = editWords {
        require(language in wordLanguages && wordAllowed(language,text))
        if (ticket != null) check(ticket == ModelPolicy.current)
        val id = wordId(language,text)
        val stamp = next()
        if (previous != null) require(store.contains(previous) && (store.detail(previous)?.language ?: "pinyin") == language)
        val old = store.detail(id)
        if (mode != Choice.Ignore && previous != id && language != "english") require(readings.isNotEmpty())
        val base = old ?: WordDetail(language,emptyList(),false,false,System.currentTimeMillis(),stamp)
        val keys = if (base.manual) emptySet() else store.index.codes(id)
        val detail = when (mode) {
            Choice.Ignore, Choice.Pin -> base.copy(readings = readings,stamp = stamp)
            else -> base.withReadings(readings,previous == id,keys,stamp)
        }
        detail.validate()
        val changes = mutableMapOf(id to (text to detail))
        val rename = mutableSetOf<String>()
        if (previous != null && previous != id) {
            val prior = checkNotNull(store.detail(previous))
            check(prior.preserved)
            if (prior.hasHistory(previous)) changes[previous] = store.text(previous) to prior.withoutPersonal(stamp)
            else rename.add(previous)
        }
        var updated = if (rename.isEmpty()) decisions else decisions.change(previous!!,Choice.Delete,stamp,language)
        val choice = mode ?: decisions.decisions[id]?.choice?.takeIf { it == Choice.Pin } ?: Choice.Normal
        updated = updated.change(id,choice,stamp,language)
        val reset = if (choice == Choice.Ignore) rename + id else rename
        commitWords(updated,rename,reset,changes)
    }

    private fun WordDetail.hasHistory(id: String) = rime != null || derived || store.hasUsage(id)

    suspend fun changeWords(ids: Set<String>, choice: Choice, ticket: Long? = null, history: Boolean? = null) = editWords {
        require(ids.isNotEmpty())
        if (ticket != null) check(ticket == ModelPolicy.current)
        val scopes = decisions.languages.toMutableMap()
        val rules = decisions.decisions.toMutableMap()
        val removed = decisions.removed.toMutableMap()
        val reset = mutableSetOf<String>()
        val deleted = mutableSetOf<String>()
        val changes = mutableMapOf<String,Pair<String,WordDetail>>()
        val stamp = next()
        for (id in ids) {
            check(store.contains(id))
            val detail = store.detail(id)
            val language = detail?.language ?: "pinyin"
            if (language != "pinyin") scopes[id] = language
            val removeHistory = history ?: (detail?.preserved != true)
            val prior = rules[id]?.choice ?: Choice.Normal
            if (choice == Choice.Delete && !removeHistory) {
                check(detail != null && detail.preserved)
                if (detail.hasHistory(id)) {
                    changes[id] = store.text(id) to detail.withoutPersonal(stamp)
                    continue
                }
            }
            val keep = choice == Choice.Delete && removeHistory && detail?.preserved == true
            if (keep) changes[id] = store.text(id) to checkNotNull(detail).withoutHistory(stamp)
            else if (choice == Choice.Delete) deleted.add(id)
            rules[id] = Decision(stamp,if (keep) prior else choice)
            if (choice == Choice.Ignore || choice == Choice.Delete) {
                removed[id] = stamp
                reset.add(id)
            }
        }
        val next = decisions.copy(decisions = rules, removed = removed, languages = scopes,
            legacy = decisions.legacy.filterKeys { it.take(24) !in reset })
        commitWords(next,deleted,reset,changes)
    }

    suspend fun clearWords(language: String?, mode: WordClear) = editWords {
        val languages = if (language == null) wordLanguages else setOf(language.also { require(it in wordLanguages) })
        val selected = store.wordScopes(languages)
        val deleted = selected.filterNot { (id,scope) -> scope.keep(mode,decisions.decisions[id]?.choice) }.keys
        if (mode == WordClear.Automatic) {
            val stamp = next()
            val rules = decisions.decisions + deleted.associateWith { Decision(stamp, Choice.Delete) }
            val removed = decisions.removed + deleted.associateWith { stamp }
            val scopes = decisions.languages + deleted.mapNotNull { id ->
                selected.getValue(id).language.takeIf { it != "pinyin" }?.let { id to it }
            }
            commitWords(decisions.copy(decisions = rules, removed = removed, languages = scopes,
                legacy = decisions.legacy.filterKeys { it.take(24) !in deleted }), deleted, deleted)
        } else {
            val stamp = next()
            val keep = selected.keys - deleted
            val updated = decisions.resetLanguages(languages,stamp)
            val rules = decisions.decisions.filter { (id, rule) -> id in keep && rule.choice != Choice.Normal }
                .mapValues { (_,rule) -> Decision(stamp,rule.choice) }
            val scope = decisions.languages.filterKeys { it in rules }
            val rows = receipts.filterNot { it.language in languages }
            val changes = mutableMapOf<String,Pair<String,WordDetail>>()
            if (mode == WordClear.All) for (id in keep) {
                val info = selected.getValue(id)
                if (info.history) {
                    val detail = store.detail(id) ?: continue
                    changes[id] = store.text(id) to detail.withoutHistory(stamp)
                }
            }
            applyEdit(Ledger(updated.copy(decisions = updated.decisions + rules,
                languages = updated.languages + scope),rows),deleted,
                if ("pinyin" in languages) emptyList() else versions,changes,reset = keep)
        }
    }

    private fun commitWords(updated: Preferences, deleted: Set<String>, reset: Set<String>,
                            changes: Map<String,Pair<String,WordDetail>> = emptyMap()) {
        val rows = receipts.filterNot { it.word in reset || it.rival in reset }
        val keep = if (versions.isEmpty() || reset.isEmpty()) versions else {
            val pairs = personalPairs(rows)
            val saved = personalPairs(store.evidence().filterNot { it.word in reset || it.rival in reset })
            versions.filter { it.hasEvidence(pairs) || it.hasEvidence(saved) }
        }
        applyEdit(Ledger(updated,rows),deleted,keep,changes,reset)
    }

    private fun applyEdit(data: Ledger, deleted: Set<String>, keep: List<PersonalModel>,
                          changes: Map<String,Pair<String,WordDetail>> = emptyMap(), reset: Set<String> = emptySet()) {
        data.preferences.validate()
        val invalidate = versions.size != keep.size
        val cleared = wordLanguages.filter { decisions.reset(it) != data.preferences.reset(it) }
        val removed = (reset + deleted).toMutableSet()
        if (cleared.isNotEmpty()) receipts.filter { it.language in cleared }.mapTo(removed) { it.word }
        val removeHistory = removed.isNotEmpty() || cleared.isNotEmpty()
        store.edit(data, receipts.toList(), deleted, keep, changes, reset)
        manual.removeAll(deleted)
        for (id in deleted) terms.remove(id)
        for ((id, change) in changes) {
            terms[id] = change.first
            if (change.second.manual) manual.add(id) else manual.remove(id)
        }
        decisions = data.preferences
        receipts = ArrayDeque(data.receipts)
        versions = keep
        latestSelection = null
        rebuild()
        changed()
        vocabularyRevision.value++
        if (removeHistory) PersonalTraining.nativeChanged(removed.takeUnless { cleared.size == wordLanguages.size })
        else PersonalTraining.stop()
        if (removeHistory || invalidate && comparisons.size >= MIN_PAIRS) PersonalTraining.schedule()
    }

    private fun replace(
        data: Ledger, words: Map<String,String>, transaction: String? = null,
        restored: List<PersonalModel> = emptyList(), evidence: List<Receipt> = emptyList(), uses: List<WordUse> = emptyList(),
        details: Map<String,WordDetail> = emptyMap()
    ) {
        store.replace(data, words, transaction, restored, evidence, uses, details)
        vocabularyRevision.value++
        decisions = data.preferences
        terms.clear()
        manual.clear()
        manual.addAll(store.manualIds())
        terms.putAll(store.activeTerms(data.receipts.takeLast(2048)))
        receipts = ArrayDeque(data.receipts)
        versions = restored
        rebuild()
        changed()
    }

    fun view(training: Boolean = false): LearningView {
        val (snapshot, evidence) = synchronized(this) {
            load()
            LearningView(receipts.toList(), store.termCount(), decisions.decisions,
                versions, File(app.noBackupFilesDir,"zh-Hans/personal-v1.db").length(),
                store.lastTraining, comparisons.size, hasCoverage = false, unchanged = false,
                store.lifetime, store.newTerms(), memory.associations,
                if (training) store.frequencies() else emptyMap()) to store.lastEvidence
        }
        // Ranking reads this cache synchronously. Sort and hash the immutable snapshot outside its lock.
        if (snapshot.pairs < MIN_PAIRS) return snapshot
        val pairs = personalPairs(snapshot.receipts)
        return snapshot.copy(pairs = pairs.size, hasCoverage = hasTrainingCoverage(pairs),
            unchanged = evidence == evidenceHash(pairs))
    }

    @Synchronized fun eventSource() = store.source

    @Synchronized fun finishTraining(expected: Long, ticket: Long, rollback: Boolean, hash: String) {
        check(revision.value == expected && ModelPolicy.training(ticket))
        if (rollback) {
            store.rollback()
            versions = store.versions()
            changed()
        }
        store.ranTraining(hash)
        changed()
    }

    /** Opening version management does not read user terms or training examples. */
    @Synchronized fun modelVersions(): List<PersonalModel> {
        check(!ModelPolicy.restoring && !app.isDirectBootMode)
        return if (loaded) versions else store.versions()
    }

    fun selectVersion(version: Long, expected: Long) = editVersion(version, expected, delete = false)
    fun deleteVersion(version: Long, expected: Long) = editVersion(version, expected, delete = true)

    @Synchronized private fun editVersion(version: Long, expected: Long, delete: Boolean) {
        check(BackupTransfer.gate.tryLock())
        try {
            check(revision.value == expected && !ModelPolicy.restoring && !app.isDirectBootMode)
            val saved = modelVersions()
            val kept = editedVersions(saved, version, delete)
            PersonalTraining.editVersions {
                if (delete) store.deleteVersion(version) else store.select(version)
                if (loaded) versions = kept
                changed()
                if (!delete) vocabularyRevision.value++
            }
        } finally { BackupTransfer.gate.unlock() }
    }

    @Synchronized fun editFrequencyVersion(version: Long, expected: Long, delete: Boolean) {
        check(BackupTransfer.gate.tryLock())
        try {
            check(!app.isDirectBootMode && !ModelPolicy.restoring && !importing)
            PersonalTraining.editFrequencyVersion(version,expected,delete)
            if (!delete) vocabularyRevision.value++
        } finally { BackupTransfer.gate.unlock() }
    }

    @Synchronized fun resetModels() {
        load()
        PersonalTraining.reset()
        store.resetModels()
        versions = emptyList()
        changed()
    }

    @Synchronized fun rollback() {
        load()
        PersonalTraining.stop()
        store.rollback()
        versions = store.versions()
        changed()
    }

    @Synchronized fun activate(model: PersonalModel, expected: Long, ticket: Long) {
        check(revision.value == expected && ModelPolicy.training(ticket))
        store.activate(model)
        versions = store.versions()
        changed()
    }

    // Only the background catalog scan may initialize the index. The settings row only reads its size.
    @Synchronized fun backupEstimates() = run {
        load()
        store.backupEstimates()
    }

    @Synchronized fun snapshot(history: Boolean = true, vocabulary: Boolean = true, links: Boolean = false): PersonalBackup {
        load()
        transferring = true
        try {
            val ledger = Ledger(decisions,receipts.toList())
            val words = when {
                vocabulary -> store.terms()
                links -> store.activeTerms(ledger.receipts)
                else -> emptyMap()
            }
            return PersonalBackup(3,ledger,words, if (history) versions else versions.take(1),
                details = if (words.isEmpty()) emptyMap() else store.details().filterKeys { it in words },
                activeVersion = versions.firstOrNull()?.version,
                uses = if (vocabulary) store.index.snapshot() else emptyList())
        } finally { transferring = false }
    }


    suspend fun <T> withSnapshot(vocabulary: Boolean = true, links: Boolean = false, block: (PersonalBackup) -> T): T = withContext(writer) {
        block(snapshot(vocabulary = vocabulary,links = links))
    }

    // A standalone model can be exported again without turning validation examples into user history.
    @Synchronized fun modelEvidence(data: PersonalBackup): PersonalBackup {
        val standard = data.modelSnapshot()
        val verified = standard.compatibleVersions(standard.ledger).size
        if (verified == standard.versions.size) return standard
        val saved = store.evidence()
        if (saved.isEmpty()) return standard
        val prior = standard.copy(ledger = standard.ledger.copy(receipts = saved)).modelSnapshot()
        return if (prior.compatibleVersions(prior.ledger).size > verified) prior else standard
    }

    @Synchronized fun restoreParts(
        learning: PersonalBackup?, dictionary: PersonalBackup?, models: PersonalBackup?, transaction: String,
        associations: PersonalBackup? = null, imported: ImportedHistory? = null
    ): Boolean {
        val local = snapshot()
        val linked = if (associations == null) local else local.combine(associations, associations, null)
        val words = dictionary?.let { it.upgradeUses(learning?.ledger?.receipts ?: it.ledger.receipts) }
        val combined = linked.combine(learning, words, models)
        val origin = (dictionary ?: learning ?: associations)?.ledger?.preferences ?: Preferences()
        val restored = if (imported == null) combined else combined.absorb(imported,next(),System.currentTimeMillis(),origin)
        if (learning != null || dictionary != null || associations != null || imported != null) {
            PersonalTraining.nativeChanged(local.invalidatedWords(restored.ledger, restored.terms.keys, restored.uses))
        } else PersonalTraining.stop()
        val evidence = when {
            restored.versions.isEmpty() -> emptyList()
            models != null && restored.ledger.receipts.none { it.language == "pinyin" } &&
                restored.versions.all { candidate -> models.versions.any { it === candidate } } ->
                models.modelSnapshot().ledger.receipts
            restored.versions == local.versions -> store.evidence()
            else -> emptyList()
        }
        replace(restored.ledger, restored.terms, transaction, restored.versions, evidence, restored.uses, restored.details)
        return models == null || restored.versions == models.versions
    }

    @Synchronized fun merge(data: PersonalBackup, transactionId: String) {
        if (data.format == 1) {
            // Unidentified historical receipts are recoverable by a legacy client.
            val local = legacy.read()
            val merged = local.merge(data.ledger)
            legacy.replace(merged, data.mergedTerms(local,legacy.terms(),merged),transactionId,
                data.compatibleVersions(merged))
            return
        }
        require(data.format == 2 && data.language == "zh-Hans" || data.format == 3 && data.language == null)
        load()
        val local = Ledger(decisions, receipts.toList())
        val merged = local.merge(data.ledger)
        val existing = snapshot()
        val words = data.mergedTerms(local, existing.terms, merged, existing.details)
        val details = existing.mergeDetails(data,merged.preferences,words.keys)
        val uses = existing.mergeUses(data.upgradeUses(), merged.preferences, words.keys, merged.receipts)
        if (merged == local && words == existing.terms && uses == existing.uses && details == existing.details && versions.isNotEmpty()) {
            store.acknowledge(transactionId)
            return
        }
        val restored = existing.retainedVersions(merged).ifEmpty { data.compatibleVersions(merged) }
        if (merged == local && words == existing.terms && uses == existing.uses && details == existing.details && restored.isEmpty()) store.acknowledge(transactionId)
        else {
            PersonalTraining.nativeChanged(existing.invalidatedWords(merged, words.keys, uses))
            val evidence = if (restored.isNotEmpty() && restored == versions) store.evidence() else emptyList()
            replace(merged, words, transactionId, restored, evidence, uses, details)
            if (comparisons.size >= MIN_PAIRS) PersonalTraining.schedule(trainingDelay(store.lastTraining,System.currentTimeMillis()))
        }
    }

    @Synchronized fun committed(transactionId: String) = store.committed(transactionId) ||
        (File(app.noBackupFilesDir, "personal-v1.db").isFile && legacy.committed(transactionId))
}
