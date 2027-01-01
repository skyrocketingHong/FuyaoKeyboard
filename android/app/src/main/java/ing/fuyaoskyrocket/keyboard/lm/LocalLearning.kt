// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.lm

import ing.fuyaoskyrocket.keyboard.data.prefs.AppPrefs
import ing.fuyaoskyrocket.keyboard.KeyboardApplication
import kotlinx.coroutines.flow.MutableStateFlow
import java.io.File
import java.security.MessageDigest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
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
    val versions: List<PersonalModel>, val history: Int, val bytes: Long,
    val lastRun: Long, val pairs: Int, val hasCoverage: Boolean, val unchanged: Boolean, val lifetime: Long, val added: Int, val links: Int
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
    private var versions = emptyList<PersonalModel>()
    private var scores = PersonalScores(decisions)
    private var memory = PhraseMemory(decisions)
    private var historyRevision = 0L
    @Volatile private var loaded = false
    @Volatile private var transferring = false
    val ready get() = loaded && !transferring
    private val comparisons = hashSetOf<Stamp>()
    private var latestSelection: Triple<String, Stamp, Int>? = null
    @Volatile private var history = HistoryIndex.empty
    val revision = MutableStateFlow(0L)

    private fun codeId(dictionary: String, code: String) =
        if (dictionary.isBlank() || code.isEmpty()) "" else learningId("code:$dictionary:$code")

    private fun load() {
        if (loaded) return
        check(!app.isDirectBootMode)
        val stored = store.read()
        val epoch = stored.preferences.associationEpoch
        val data = if (epoch == Stamp()) stored else stored.withoutAssociations(epoch, legacyOnly = true)
        if (data != stored) store.edit(data, stored.receipts, null, emptyList())
        decisions = data.preferences
        receipts = ArrayDeque(data.receipts)
        terms.putAll(store.activeTerms(data.receipts.takeLast(2048)))
        versions = store.versions()
        rebuild()
        loaded = true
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
        if (app.isDirectBootMode || !ModelPolicy.learning()) return
        app.coroutineScope.launch(writer) {
            runCatching { synchronized(this@LocalLearning) { if (ModelPolicy.learning()) load() } }
                .onFailure { ModelLog.add(ModelEvent.Learning, code="LOAD_FAILED") }
        }
    }

    fun updateHistory(directory: File) {
        if (!ModelPolicy.learning() || !prefs.lmHistory.getValue()) return
        val expected = synchronized(this) { ++historyRevision }
        val index = HistoryIndex.read(directory.listFiles().orEmpty().filter {
            !it.name.startsWith('.') && it.name.endsWith(".userdb.txt")
        })
        synchronized(this) {
            if (expected != historyRevision || !ModelPolicy.learning() || !prefs.lmHistory.getValue()) return
            history = index
            changed()
            ModelLog.add(ModelEvent.Learning, code="HISTORY_${index.size}")
        }
    }

    @Synchronized fun releaseHistory() { historyRevision++; history = HistoryIndex.empty; changed() }

    @Synchronized fun memorySize() = memory.associations

    suspend fun clearAssociations() = withContext(writer) {
        synchronized(this@LocalLearning) {
            load()
            ModelPolicy.invalidate()
            val clean = Ledger(decisions, receipts.toList()).withoutAssociations(next())
            applyEdit(clean, null, emptyList())
        }
    }

    // A manual dictionary respects existing exclusions without loading learning events or training.
    suspend fun prepareHistoryFilter() = withContext(writer) {
        if (!loaded && File(app.noBackupFilesDir, "zh-Hans/personal-v1.db").exists()) {
            val saved = store.preferences()
            synchronized(this@LocalLearning) { if (!loaded) decisions = saved }
        }
    }

    fun allowHistory(text: String): Boolean {
        val id = learningId(text)
        val policy = decisions
        return !transferring && id !in policy.removed && !policy.blocks(id)
    }

    @Synchronized fun recall(schema: String, dictionary: String, raw: String, pinyin: String?): List<Recall> {
        if (!ModelPolicy.learning() || !prefs.lmRecall.getValue()) return emptyList()
        val personal = if (prefs.lmMemory.getValue()) {
            val keys = buildList {
                if (schema.isNotBlank() && dictionary.isNotBlank()) add(actualId(schema,dictionary,raw))
                if (!pinyin.isNullOrEmpty()) add(spellingId(pinyin))
            }
            val persistent = if (!loaded) emptyList() else store.index.lookup(keys,terms).filterNot { decisions.blocks(learningId(it.text)) }
            (persistent + memory.lookup(schema, dictionary, raw, pinyin))
                .filter { prefs.lmSpecial.getValue() || !technicalTerm(it.text) }
        } else emptyList()
        val synced = if (dictionary.isNotBlank() && prefs.lmHistory.getValue())
            history.lookup(if (schema == "native:pinyin") "fuyao_rime" else dictionary, raw, ::allowHistory) else emptyList()
        return (personal + synced.map { Recall(it, false, 1) }).distinctBy { it.text }.take(16)
    }

    @Synchronized fun continuations(context: String, dictionary: String): List<Recall> {
        if (!ModelPolicy.learning() || !prefs.lmRecall.getValue() || !ModelPolicy.associations) return emptyList()
        val personal = if (prefs.lmMemory.getValue()) memory.next(context) else emptyList()
        val synced = if (dictionary.isNotBlank() && prefs.lmHistory.getValue())
            history.next(context, dictionary, ::allowHistory) else emptyList()
        return (personal + synced.map { Recall(it, false, 1) }).distinctBy { it.text }.take(16)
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
        val prior = if (prefs.lmHistory.getValue() && id !in decisions.removed) history.count(dictionary,code,word) else 0
        val contextual = context.isNotEmpty() && ModelPolicy.associations
        val ctx = if (contextual) learningId(context.takeLast(2)) else ""
        val key = if (contextual && code.isEmpty()) predictionKey(context) else codeId(dictionary, code)
        return scores.bonus(id, ctx, prior, versions.firstOrNull(), key) + scores.code(id, key)
    }

    private fun next() = Stamp(store.clock + 1, store.source)

    fun record(context: String, word: String, feedback: LearnFeedback? = null) {
        val ticket = ModelPolicy.current
        if (!ModelPolicy.learning(ticket) || !acceptableCommit(word,feedback?.technical == true)) return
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
                    val id = learningId(word)
                    val choice = decisions.decisions[id]?.choice
                    if (choice == Choice.Ignore) return@launch
                    val first = feedback?.first.orEmpty()
                    val recoverable = choiceAllowed && (word.length <= 16 || ModelPolicy.sentences) && dictionaryTerm(word)
                    val text = word.takeIf { recoverable && id !in terms }
                    val association = ModelPolicy.associations
                    val evidence = if (recoverable) {
                        val parent = receipts.lastOrNull()?.takeIf {
                            it.key.source == store.source && it.memory != null && !it.undo &&
                                terms[it.word]?.let(context::endsWith) == true
                        }?.key
                        PhraseEvidence.learn(word, context, feedback, dictionary,
                            decisions.associationEpoch.takeIf { association }, parent)
                    } else null
                    val r = Receipt(next(), System.currentTimeMillis(), id,
                        context.takeIf { association && it.isNotEmpty() }?.takeLast(2)?.let(::learningId).orEmpty(),
                        first.takeIf { it != word && acceptableCommit(it,feedback?.technical == true) }?.let(::learningId).orEmpty(),
                        feedback?.position ?: 0, feedback?.offeredCorrection == true, feedback?.correction != null,
                        (feedback?.correction ?: feedback?.offeredPattern)?.let(::learningId).orEmpty(),
                        if (association) mixedLearningKey(context, word).orEmpty() else "",
                        feedback?.let { if (it.prediction) it.priorKey.takeIf { association } else codeId(it.dictionary, it.code) }.orEmpty(),
                        scores.count(id) > 0 || (feedback != null && prefs.lmHistory.getValue() &&
                            history.count(feedback.dictionary,feedback.code,word) > 0), memory = evidence, prediction = feedback?.prediction == true,
                        personalOffered = feedback?.personalOffered == true, personalPicked = feedback?.personalPicked == true)
                    if (!ModelPolicy.learning(ticket)) return@launch
                    append(r, text, if (choice == Choice.Delete) decisions.change(id,Choice.Normal,r.key) else null)
                    feedback?.committed = r.key
                    latestSelection = feedback?.let { Triple(it.eventId, r.key, word.length) }
                    ModelLog.add(ModelEvent.Learning, code="RECORDED")
                }
            } catch (_: Exception) { ModelLog.add(ModelEvent.Learning, code="WRITE_FAILED") }
        }
    }

    private fun append(r: Receipt, text: String?, prefs: Preferences?) {
        val evict = receipts.firstOrNull()?.takeIf { receipts.size >= Ledger.LIMIT }
        store.append(r, text, evict, prefs, receipts.lastOrNull()?.takeIf { it.key == r.undoOf })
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
                    if (spans.indices.any { active[owners[it]]?.word != learningId(spans[it].text) }) return@launch
                    for (compound in compounds(spans,dictionary)) {
                        val word = compound.word
                        val id = learningId(word)
                        if (decisions.blocks(id) || id in decisions.removed || !ModelPolicy.learning(ticket)) continue
                        val source = compound.owner.feedback
                        val choice = LearnFeedback(source.schema,source.dictionary,compound.code,0,"")
                        val evidence = PhraseEvidence.learn(word,"",choice,dictionary,decisions.associationEpoch,null)
                        val code = codeId(source.dictionary,compound.code)
                        append(Receipt(next(),System.currentTimeMillis(),id,code=code,memory=evidence,
                            prediction=false,derived=true),word.takeUnless { id in terms },null)
                    }
                    spans.forEach { it.combined = true }
                    if (sent) for (owner in owners) {
                        val original = active.getValue(owner)
                        if (!ModelPolicy.learning(ticket) || receipts.takeLast(128).any { it.retained == owner }) continue
                        append(Receipt(next(),System.currentTimeMillis(),original.word,retained=owner),null,null)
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

    suspend fun forget(word: String, ticket: Long) = withContext(writer) {
        synchronized(this@LocalLearning) {
            if (ModelPolicy.learning(ticket)) choose(learningId(word),Choice.Delete)
        }
    }

    @Synchronized fun choose(id: String, choice: Choice) {
        load()
        val updated = decisions.change(id,choice,next())
        val erase = choice == Choice.Ignore || choice == Choice.Delete
        if (!erase) {
            store.saveDecision(updated)
            decisions = updated
            scores.preferences = updated
            memory.preferences = updated
            changed()
            return
        }
        val rows = receipts.filterNot { it.word == id || it.rival == id }
        val data = Ledger(updated, rows)
        val keep = if (versions.isEmpty()) emptyList() else {
            val pairs = personalPairs(rows)
            val saved = personalPairs(store.evidence().filterNot { it.word == id || it.rival == id })
            versions.filter { it.hasEvidence(pairs) || it.hasEvidence(saved) }
        }
        applyEdit(data, id.takeIf { choice == Choice.Delete }, keep)
    }

    private fun applyEdit(data: Ledger, deleted: String?, keep: List<PersonalModel>) {
        val invalidate = versions.size != keep.size
        store.edit(data, receipts.toList(), deleted, keep)
        if (deleted != null) terms.remove(deleted)
        decisions = data.preferences
        receipts = ArrayDeque(data.receipts)
        versions = keep
        latestSelection = null
        rebuild()
        changed()
        PersonalTraining.reset()
        if (invalidate && comparisons.size >= MIN_PAIRS) PersonalTraining.schedule()
    }

    private fun replace(
        data: Ledger, words: Map<String,String>, transaction: String? = null,
        restored: List<PersonalModel> = emptyList(), evidence: List<Receipt> = emptyList(), uses: List<WordUse> = emptyList()
    ) {
        store.replace(data, words, transaction, restored, evidence, uses)
        decisions = data.preferences
        terms.clear()
        terms.putAll(store.activeTerms(data.receipts.takeLast(2048)))
        receipts = ArrayDeque(data.receipts)
        versions = restored
        rebuild()
        changed()
    }

    suspend fun clear() = withContext(writer) {
        synchronized(this@LocalLearning) {
            load()
            PersonalTraining.reset()
            ModelPolicy.invalidate()
            replace(Ledger(Preferences(cleared=next())), emptyMap())
            releaseHistory()
        }
        if (prefs.lmHistory.getValue()) prefs.lmHistory.setValue(false)
    }

    fun page(after: String) = store.page(after)

    fun view(): LearningView {
        val (snapshot, evidence) = synchronized(this) {
            load()
            LearningView(receipts.toList(), store.termCount(), decisions.decisions,
                versions, history.size, File(app.noBackupFilesDir,"zh-Hans/personal-v1.db").length(),
                store.lastTraining, comparisons.size, hasCoverage = false, unchanged = false,
                store.lifetime, store.newTerms(), memory.associations) to store.lastEvidence
        }
        // Ranking reads this cache synchronously. Sort and hash the immutable snapshot outside its lock.
        if (snapshot.pairs < MIN_PAIRS) return snapshot
        val pairs = personalPairs(snapshot.receipts)
        return snapshot.copy(pairs = pairs.size, hasCoverage = hasTrainingCoverage(pairs),
            unchanged = evidence == evidenceHash(pairs))
    }

    @Synchronized fun eventSource() = store.source

    @Synchronized fun finishTraining(expected: Long, ticket: Long, rollback: Boolean, hash: String) {
        check(revision.value == expected && ModelPolicy.learning(ticket))
        if (rollback) {
            store.rollback()
            versions = store.versions()
            changed()
        }
        store.ranTraining(hash)
        changed()
    }

    @Synchronized fun selectVersion(version: Long) {
        load()
        PersonalTraining.reset()
        store.select(version)
        versions = store.versions()
        changed()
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
        PersonalTraining.reset()
        store.rollback()
        versions = store.versions()
        changed()
    }

    @Synchronized fun activate(model: PersonalModel, expected: Long, ticket: Long) {
        check(revision.value == expected && ModelPolicy.learning(ticket))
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
            return PersonalBackup(2,ledger,words, if (history) versions else versions.take(1),
                "zh-Hans",activeVersion = versions.firstOrNull()?.version,
                uses = if (vocabulary) store.index.snapshot() else emptyList())
        } finally { transferring = false }
    }


    suspend fun <T> withSnapshot(vocabulary: Boolean = true, links: Boolean = false, block: (PersonalBackup) -> T): T = withContext(writer) {
        block(snapshot(vocabulary = vocabulary,links = links))
    }

    // A standalone model can be exported again without turning validation examples into user history.
    @Synchronized fun modelEvidence(data: PersonalBackup): PersonalBackup {
        val standard = data.modelSnapshot()
        if (standard.compatibleVersions(standard.ledger).size == standard.versions.size) return standard
        val saved = store.evidence()
        if (saved.isEmpty()) return standard
        val prior = standard.copy(ledger = Ledger(data.ledger.preferences, saved))
        return if (prior.compatibleVersions(prior.ledger).size > standard.compatibleVersions(standard.ledger).size)
            prior else standard
    }

    @Synchronized fun restoreParts(
        learning: PersonalBackup?, dictionary: PersonalBackup?, models: PersonalBackup?, transaction: String,
        associations: PersonalBackup? = null
    ): Boolean {
        val local = snapshot()
        val linked = if (associations == null) local else local.combine(associations, associations, null)
        val restored = linked.combine(learning, dictionary, models)
        PersonalTraining.reset()
        val evidence = when {
            restored.versions.isEmpty() -> emptyList()
            models != null && restored.ledger.receipts.isEmpty() && restored.versions.any { candidate ->
                models.versions.any { it.version == candidate.version }
            } -> models.ledger.receipts
            restored.versions == local.versions -> store.evidence()
            else -> emptyList()
        }
        replace(restored.ledger, restored.terms, transaction, restored.versions, evidence, restored.uses)
        return models == null || restored.versions.map { it.version } == models.versions.map { it.version }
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
        require(data.format == 2 && data.language == "zh-Hans")
        load()
        val local = Ledger(decisions, receipts.toList())
        val merged = local.merge(data.ledger)
        val existing = snapshot()
        val words = data.mergedTerms(local, existing.terms, merged)
        val uses = existing.mergeUses(data, merged.preferences, words.keys)
        if (merged == local && words == existing.terms && uses == existing.uses && versions.isNotEmpty()) {
            store.acknowledge(transactionId)
            return
        }
        val restored = existing.retainedVersions(merged).ifEmpty { data.compatibleVersions(merged) }
        if (merged == local && words == existing.terms && uses == existing.uses && restored.isEmpty()) store.acknowledge(transactionId)
        else {
            PersonalTraining.reset()
            val evidence = if (restored.isNotEmpty() && restored == versions) store.evidence() else emptyList()
            replace(merged, words, transactionId, restored, evidence, uses)
            if (comparisons.size >= MIN_PAIRS) PersonalTraining.schedule(trainingDelay(store.lastTraining,System.currentTimeMillis()))
        }
    }

    @Synchronized fun committed(transactionId: String) = store.committed(transactionId) ||
        (File(app.noBackupFilesDir, "personal-v1.db").isFile && legacy.committed(transactionId))
}
