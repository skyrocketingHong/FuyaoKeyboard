// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.lm

import ing.fuyaoskyrocket.keyboard.core.CandidateWord
import java.io.File
import java.nio.file.Files
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
private data class Row(
    val context: String, val pinyin: String, val target: String, val input: String = pinyin,
    val preedit: String = "", val cursor_bytes: Int = 0, val candidates: List<String> = emptyList(),
    val comments: List<String> = emptyList(), val count: Int = 1, val first: String = "",
    val typo: String? = null, val kind: String = "", val source_id: String = "",
    val teacher: List<String> = emptyList(), val adapter: String = "fuyao_rime"
)
@Serializable
private data class PackedRow(
    val index: Int, val words: List<String>, val native: List<String>,
    val paths: List<String>, val repairs: List<String>,
    val grades: List<Int>, val code: String, val frequencies: List<Int>, val path: List<Int>,
    val comments: List<String>, val allow: Boolean, val enhanced: Boolean
)

@Serializable
private data class DecisionRow(
    val context: String, val raw: String, val native: List<String>, val comments: List<String> = emptyList(),
    val words: List<String>, val lm: List<Float>, val scores: List<Float>, val reject: Float,
    val grades: List<Int>, val frequencies: List<Int>, val path: List<Int>, val allow: Boolean,
    val enhanced: Boolean, val boundary: List<Float> = emptyList()
)

@Serializable
private data class DecisionReceipt(val words: List<String>, val promoted: Boolean)

private fun decide(r: DecisionRow): DecisionReceipt {
    val n = r.words.size
    require(n in 1..16 && r.words.distinct().size == n && r.native.size <= 16 &&
        listOf(r.lm.size, r.scores.size, r.path.size, r.frequencies.size, r.grades.size).all { it == n })
    require(r.grades.all { it in 0..4 } && r.path.all { it in 0..1 } && r.lm.all { it.isFinite() } &&
        r.scores.all { it.isFinite() } && r.reject.isFinite())
    require(r.boundary.isEmpty() || r.boundary.size == n && r.boundary.all { it.isFinite() })
    val base = r.native.mapIndexed { i, text -> CandidateWord("", text, r.comments.getOrNull(i).orEmpty()) }.toTypedArray()
    val lm = r.words.zip(r.lm).toMap()
    val grades = r.words.zip(r.grades).toMap()
    val frequencies = r.words.zip(r.frequencies).toMap().filterValues { it > 0 }
    val paths = r.words.filterIndexed { i, _ -> r.path[i] == 1 }
    val aligned = paths.filter { grades[it] == 0 }.toSet()
    val short = paths.filter { grades[it] != 0 }.associateWith { frequencies[it] ?: 0 }
    val output = FloatArray(48)
    for (i in 0 until n) {
        output[3*i] = r.scores[i] - r.lm[i]
        output[3*i+1] = r.reject
        output[3*i+2] = r.boundary.getOrNull(i) ?: 0f
    }
    val decision = JointDecision(JointInput(r.words, LongArray(HybridCodec.WIDTH)), output, lm)
    val result = rankCandidates(base, r.context, lm, frequencies, paths, emptyList(),
        r.allow && !KnowledgeLexicon.mixed(r.raw), decision = decision, complete = aligned,
        abbreviated = short, grades = if (r.enhanced) grades else emptyMap(), enhanced = r.enhanced) { 0.0 }
    val words = result?.items?.map { it.word.text } ?: r.native
    return DecisionReceipt(words, words.firstOrNull() != r.native.firstOrNull())
}

@Serializable
private data class Golden(val features: List<String>, val paths: List<List<String>>, val grades: List<List<Int>>)

private fun golden(tokens: File, shared: File, sounds: File, dir: File): Golden {
    val zero = dir.resolve("search.bin").apply { writeBytes(ByteArray(PinyinPaths.SEARCH_BYTES)) }
    val graph = PinyinPaths.read(shared.resolve("GateTerms.tsv"), zero, experiment = true)
    val codec = HybridCodec(json.decodeFromString(tokens.resolve("vocabulary.json").readText()),
        json.decodeFromString(tokens.resolve("costs.json").readText()), json.decodeFromString(sounds.readText()), graph)
    val expected = shared.resolve("GateCases.tsv").readLines().map { line ->
        val (raw, words, levels) = line.split('\t')
        val found = graph.search(raw).take(words.split(',').size)
        check(found.map { it.text } == words.split(',') && found.map { it.grade } == levels.split(',').map { it.toInt() }) {
            "mismatch $raw $found"
        }
        found
    }
    val features = shared.resolve("GateFeatures.tsv").readLines().map { line ->
        val (raw, first, word) = line.split('\t')
        val native = listOf(first)
        val pool = LocalCandidates.Pool(listOf(word), mapOf(word to 2000), null, emptyList(), native, v6 = true)
        val packed = codec.pack("", raw, native, pool, mapOf(first to -3.25f, word to -1.25f))
        check(packed.words == listOf(first,word))
        val bytes = ByteBuffer.allocate(1120 * 2).order(ByteOrder.LITTLE_ENDIAN)
        packed.values.forEach { bytes.putShort(it.toShort()) }
        MessageDigest.getInstance("SHA-256").digest(bytes.array()).toHexString()
    }
    return Golden(features, expected.map { group -> group.map { it.text } }, expected.map { group -> group.map { it.grade } })
}

private fun Row.adapt(codec: HybridCodec?, dict: PinyinLexicon): String? {
    if (input.length !in 2..128 || preedit.isEmpty() || cursor_bytes != preedit.encodeToByteArray().size)
        return null
    if (adapter == "fuyao_rime" && codec?.paths?.enhanced == true && KnowledgeLexicon.mixed(input))
        return input.takeIf { preedit.all { KnowledgeLexicon.literal(it) || it == ' ' || it == '\'' } }
    if (adapter == "fuyao_rime") return input.takeIf {
        input.all { it in 'a'..'z' } && preedit.all { it in 'a'..'z' || it == ' ' || it == '\'' }
    }
    require(SpellingAdapter.supported(adapter))
    return codec?.adapter?.resolve(adapter, input, dict, candidates)
}
private val json = Json { ignoreUnknownKeys = true }
private const val DICTIONARY = "fuyao_rime"
private fun key(code: String) = learningId("code:$DICTIONARY:$code")
private fun prior(text: String) = if (text.isEmpty()) "" else learningId(text.takeLast(2))

/** Never use a held-out candidate, answer or context to construct the synthetic learner. */
private class Learner(history: File, folder: File) {
    private val scores = PersonalScores(Preferences())
    private val index: HistoryIndex
    val trained: PersonalModel?

    init {
        val rows = history.readLines().map { json.decodeFromString<Row>(it) }
        val snapshot = folder.resolve("$DICTIONARY.userdb.txt")
        snapshot.bufferedWriter().use { out ->
            out.write("#@/db_name\tfuyao_rime\n#@/db_type\tuserdb\n#@/tick\t1234\n")
            for (row in rows) {
                require(row.count in 1..1000 && row.pinyin.matches(Regex("[a-z]+")) &&
                    row.target.isNotBlank() && row.target.none(Char::isISOControl))
                out.write("${row.pinyin} \t${row.target}\tc=${row.count} d=1 t=1234\n")
            }
        }
        index = HistoryIndex.read(listOf(snapshot))
        val receipts = mutableListOf<Receipt>()
        val source = newSource()
        val now = System.currentTimeMillis() - rows.sumOf { it.count }
        // Interleave independent successful choices, including a chronological holdout.
        for (i in 0 until rows.maxOf { it.count }) for (row in rows) {
            val first = row.candidates.firstOrNull() ?: row.first
            if (i >= row.count || first.isBlank()) continue
            val position = row.candidates.indexOf(row.target) + 1
            if (position == 0) continue
            val n = receipts.size + 1L
            val receipt = Receipt(Stamp(n, source), now + n, learningId(row.target), prior(row.context),
                if (first == row.target) "" else learningId(first), position, code = key(row.pinyin))
            receipt.validate()
            scores.add(receipt)
            receipts.add(receipt)
        }
        trained = fitPersonal(receipts, null) {}?.takeIf { it.passed }
        requireNotNull(trained) { "History did not yield a validated personal model" }
        println(json.encodeToString(mapOf("samples" to trained.samples.toDouble(), "before" to trained.before,
            "after" to trained.after, "validation" to trained.validation.toDouble(), "history" to index.size.toDouble())))
    }

    fun bonus(row: Row, choice: String, trainedMode: Boolean): Double {
        val id = learningId(choice)
        val count = if (trainedMode) index.count(DICTIONARY, row.input, choice) else 0
        return scores.bonus(id, prior(row.context), count, if (trainedMode) trained else null) + scores.code(id, key(row.input))
    }
}

private fun replay(args: Array<String>, dir: File) = runBlocking {
    val (python, archive, root, cases, mode) = args
    val legacy = mode == "C"
    val learner = args[5].takeIf { it.isNotEmpty() }?.let { Learner(File(it), dir) }
    val file = File(archive)
    val start = System.nanoTime()
    if (mode == "decide") {
        File(cases).forEachLine { line -> println(json.encodeToString(decide(json.decodeFromString<DecisionRow>(line)))) }
        return@runBlocking
    }
    if (mode == "golden") {
        println(json.encodeToString(golden(file, File(root), File(cases), dir)))
        return@runBlocking
    }
    if (mode == "features4") {
        val dict = PinyinLexicon.load(File(root))
        require(args.size in 8..13)
        // Hold the expanded graph fixed while varying just the symbol resource or search policy.
        val ablation = args.getOrNull(12)
        require(ablation == null || ablation == "no-knowledge" || ablation == "legacy-search")
        val experiment = args.size >= 11
        val knowledge = args.getOrNull(10)?.takeUnless { ablation == "no-knowledge" }?.let { KnowledgeLexicon.open(File(it)) }
        val vectors = args.getOrNull(11)?.takeUnless { ablation == "legacy-search" }?.let { file ->
            val data = File(file)
            require(data.length() <= 64L * 1_000_000 && data.length() % 64L == 0L)
            ByteBuffer.wrap(data.readBytes()).order(ByteOrder.LITTLE_ENDIAN)
        }
        val details = args.getOrNull(9)?.let { File(it).toPath() }
        val paths = args.getOrNull(8)?.let {
            val source = File(it)
            PinyinPaths.read(source, details?.let { source.resolveSibling(PinyinPaths.SEARCH) }, knowledge,
                experiment = experiment, enhancedSearch = experiment && ablation != "legacy-search")
        }
        val codec = HybridCodec(json.decodeFromString(file.resolve("vocabulary.json").readText()),
            json.decodeFromString(file.resolve("costs.json").readText()), json.decodeFromString(File(args[6]).readText()), paths)
        val table = java.io.DataInputStream(File(args[7]).inputStream().buffered())
        details?.let { Files.newBufferedWriter(it, java.nio.file.StandardOpenOption.CREATE_NEW) }.use { report ->
            java.io.DataOutputStream(System.out.buffered()).use { out ->
                var index = -1
                File(cases).forEachLine { line ->
                    index++
                    val row = json.decodeFromString<Row>(line)
                    val costs = mutableMapOf<Int,Float>()
                    repeat(64) { costs[table.readUnsignedShort()] = table.readFloat() }
                    val query = vectors?.let { data -> FloatArray(16) { data.float.also { require(it in -8f..8f) } } }
                    val raw = row.adapt(codec, dict) ?: return@forEachLine
                    val native = row.candidates.take(16)
                    val first: ((String) -> Double)? = if (row.context.isBlank()) null else { word ->
                        costs[word.codePointAt(0)]?.toDouble() ?: 12.0
                    }
                    val pool = LocalCandidates.pool(row.context, raw, native, dict, true, true, true, { 0.0 }, first, true, graph = paths, query = query) {}
                    val items = pool.shortlist().filter { codec.encode(it).size in 1..128 }.associateWith { 0f }
                    val input = codec.pack(row.context,raw,native,pool,items)
                    if (input.words.isEmpty()) return@forEachLine
                    if (report != null) {
                        report.write(json.encodeToString(PackedRow(index, input.words, native,
                            pool.paths, pool.recalled.map { it.text }, input.words.map { word ->
                                pool.grades[word] ?: when {
                                    word in pool.abbreviated -> 1
                                    pool.recalled.any { it.text == word } && word !in native -> 3
                                    else -> 0
                                }
                            }, raw, input.words.map { pool.frequencies[it] ?: 0 },
                            input.words.map { if (it in pool.paths) 1 else 0 },
                            row.comments.take(16), !dict.isEnglish(raw) && !KnowledgeLexicon.mixed(raw), pool.enhanced)))
                        report.newLine()
                    }
                    input.values.forEach { out.writeShort(it.toInt()) }
                    out.writeShort(input.words.indexOf(row.target))
                    out.writeShort(if (row.typo!=null) 1 else 0)
                    repeat(16) { i ->
                        val word = input.words.getOrNull(i).orEmpty()
                        val ids = codec.encode(word)
                        out.writeShort(if (word.isNotEmpty() && dict.commonPhrase(word)) 1 else 0)
                        repeat(128) { out.writeShort(ids.getOrNull(it) ?: 0) }
                    }
                    // Teacher labels are looked up only after the deployed candidate pool is frozen.
                    if (paths != null) {
                        out.writeShort(input.words.indexOf(row.first))
                        repeat(JointInput.COUNT) { index ->
                            val word = input.words.getOrNull(index)
                            val rank = if (word.isNullOrEmpty()) 0 else row.teacher.indexOf(word) + 1
                            require(rank <= Short.MAX_VALUE)
                            out.writeShort(rank)
                        }
                    }
                }
                check(table.read()==-1 && vectors?.hasRemaining() != true)
            }
        }
        table.close()
        return@runBlocking
    }
    extractModel(file, dir, allowDebug = true)
    val pack = ModelPackage.read(dir, allowDebug = true)
    if (mode == "features") {
        // Use the shipped dictionary and pool filters. The answer is read only after packing.
        val dict = PinyinLexicon.load(File(root))
        val model = CharacterModel(pack.tokens, pack.length) { _, _, _ -> error("unexpected forward") }
        java.io.DataOutputStream(System.out.buffered()).use { out ->
            File(cases).forEachLine { line ->
                val row = json.decodeFromString<Row>(line)
                val raw = row.input
                if (raw.length !in 2..80 || raw.any { it !in 'a'..'z' } || row.preedit.isEmpty() ||
                    row.cursor_bytes != row.preedit.length || row.preedit.any { it !in 'a'..'z' && it != ' ' && it != '\'' })
                    return@forEachLine
                val native = row.candidates.take(16)
                val pool = LocalCandidates.pool(row.context, raw, native, dict, true, true, true, { 0.0 }) {}
                val input = JointInput.pack(model::encode, row.context, raw, pool.shortlist(), native,
                    pool.frequencies, pool.paths, pool.recalled, emptyMap())
                if (input.words.isEmpty()) return@forEachLine
                input.values.forEach { out.writeShort(it.toInt()) }
                out.writeShort(input.words.indexOf(row.target))
                out.writeShort(if (row.typo != null) 1 else 0)
                out.writeShort(if (row.source_id.startsWith("crosswoz-")) 1 else 0)
                for (i in 0 until JointInput.COUNT) {
                    out.writeShort(if (i < input.words.size && dict.commonPhrase(input.words[i])) 1 else 0)
                }
            }
        }
        return@runBlocking
    }
    val child = ProcessBuilder(python, "-m", "fuyao_keyboard_lm.evaluation.serve", file.absolutePath)
        .redirectError(ProcessBuilder.Redirect.INHERIT).start()
    try {
        val reader = child.inputStream.bufferedReader()
        val writer = child.outputStream.bufferedWriter()
        val calls = linkedMapOf<String,FloatArray>()
        val joint: ((LongArray) -> FloatArray)? = if (pack.joint == null) null else { packed ->
            writer.write("""{"packed":[${packed.joinToString()}]}""")
            writer.newLine()
            writer.flush()
            json.decodeFromString<FloatArray>(checkNotNull(reader.readLine()) { "ranker stopped" })
        }
        val draft: (() -> FloatArray)? = if (pack.codec == null) null else {
            { writer.write("""{"draft":true}"""); writer.newLine(); writer.flush()
              json.decodeFromString<FloatArray>(checkNotNull(reader.readLine())) }
        }
        val model = CharacterModel(pack.tokens, pack.length, joint, pack.codec, draft) { ids, rows, targets ->
            val request = """{"input":[${ids.joinToString()}],"batch":$rows,"targets":[${targets.joinToString()}]}"""
            calls.getOrPut(request) {
                writer.write(request)
                writer.newLine()
                writer.flush()
                json.decodeFromString<FloatArray>(checkNotNull(reader.readLine()) { "ORT worker stopped" })
            }
        }
        model.scores("", listOf(pack.tokens[4]))
        val cold = System.nanoTime() - start
        val dict = PinyinLexicon.load(File(root))
        val previous = if (legacy) LegacyLexicon.load(File(root)) else null
        println(json.encodeToString(mapOf("cold_ns" to cold, "worker" to child.pid())))
        if (mode == "boundary") {
            // Feed only the prefix to the production decoder. Answers stay in the evaluator.
            File(cases).forEachLine { line ->
                val row = json.decodeFromString<Row>(line)
                require(row.context.isNotEmpty() && row.target.isNotEmpty())
                calls.clear()
                val started = System.nanoTime()
                val words = model.predict(row.context, true, dict::commonPhrase)
                val elapsed = System.nanoTime() - started
                val logits = calls.values.first()
                require(logits.size == pack.tokens.size)
                val raw = logits.indices.sortedByDescending { logits[it] }.take(8).map { pack.tokens[it] }
                val marks = listOf("。", "！", "？")
                val end = row.target in marks
                fun rank(options: List<String>) = options.indexOfFirst { it.startsWith(row.target.first()) } + 1
                val mixed = words.any { it in marks } && words.any { it !in marks }
                println(json.encodeToString(mapOf(
                    "group" to row.kind, "ns" to elapsed.toString(), "end" to end.toString(),
                    "raw" to rank(raw).toString(), "visible" to rank(words).toString(),
                    "mixed" to mixed.toString(), "mark" to (words.firstOrNull() in marks).toString(),
                    "stopped" to (words.size == 1 && words.first() in marks).toString(),
                    "calls" to calls.size.toString()
                )))
            }
            writer.close()
            check(child.waitFor() == 0)
            return@runBlocking
        }
        val phrases = linkedMapOf<String, Pair<String, String>>()
        fun phrase(context: String, target: String, kind: String) {
            if (target.length in 2..5 && target.all { it in '㐀'..'鿿' } &&
                canPredictAfter(context) && context.any { it in '㐀'..'鿿' }) {
                phrases.putIfAbsent(context.takeLast(64), target to kind)
            }
        }
        File(cases).forEachLine { line ->
            val row = json.decodeFromString<Row>(line)
            if (row.typo == null) phrase(row.context, row.target, "replay")
            val adapted = row.adapt(pack.codec, dict)
            val raw = adapted ?: row.input
            val base = row.candidates.take(16).mapIndexed { i, text ->
                CandidateWord("", text, row.comments.getOrNull(i).orEmpty())
            }.toTypedArray()
            val eligible = raw.length in 2..(if (pack.codec == null) 80 else 128) && row.preedit.isNotEmpty()
            val generate = eligible && adapted != null
            val frequencies = if (generate) dict.frequencies(raw) else emptyMap()
            val repairs = if (generate && row.typo != null && !legacy) dict.repairs(raw) else null
            calls.clear()
            for (group in if (learner == null) listOf(mode) else listOf("D", "E", "F")) {
                val t = System.nanoTime()
                val order = when {
                    !eligible -> null
                    previous != null -> if (generate) legacyRank(model, row.context, raw, base, previous) else null
                    else -> LocalCandidates.rankWith(model, row.context, raw, base, dict.takeIf { generate }, generate,
                        generate, { if (learner == null || group == "D") 0.0 else learner.bonus(row, it, group == "F") },
                        { 0.0 }, v6Pinyin = row.adapter == "fuyao_rime" || pack.codec?.paths?.neural == true)
                }
                val elapsed = System.nanoTime() - t
                order?.let { menu ->
                    check(menu.items.mapNotNull { it.engineIndex }.sorted() == base.indices.toList())
                    check(menu.items.all { it.engineIndex == null || it.word.text == base[it.engineIndex].text })
                }
                val words = order?.items?.map { it.word.text } ?: base.map { it.text }
                val first = words.firstOrNull()
                val result = mapOf("group" to group, "rank" to (words.indexOf(row.target) + 1).toString(),
                    "rare" to ((frequencies[first] ?: 100) < 100 && first != row.target).toString(),
                    "corrected" to (order?.items?.take(8)?.any { it.correction } == true).toString(),
                    "recalled" to (row.target in row.candidates || repairs?.recalled?.any { it.text == row.target } == true).toString(),
                    "spelling" to (repairs?.spelling?.name ?: "unknown"),
                    "ns" to elapsed.toString())
                if (mode == "native") {
                    // Preserve native partial-candidate spans through reranking.
                    val indices = order?.items?.map { it.engineIndex ?: -1 } ?: base.indices.toList()
                    println(json.encodeToString(result + mapOf(
                        "candidates" to json.encodeToString(words.take(16)),
                        "indices" to json.encodeToString(indices.take(16))
                    )))
                } else println(json.encodeToString(result))
            }
        }
        if (args.size > 6) {
            val boundary = Regex("[，。！？；、,!?;]")
            File(args[6]).forEachLine { line ->
                val clauses = line.split(boundary).map { it.trim() }
                for ((context, target) in clauses.zipWithNext()) {
                    if (context.length >= 2) phrase(context, target, "crosswoz")
                }
            }
        }
        for ((context, answer) in phrases) {
            val (target, kind) = answer
            calls.clear()
            val startPrediction = System.nanoTime()
            val words = model.predict(context, true, previous?.let { it::commonPhrase } ?: dict::commonPhrase)
            val elapsed = System.nanoTime() - startPrediction
            println(json.encodeToString(mapOf("group" to "phrases", "source" to kind,
                "partial" to words.any { it.length >= 2 && target.startsWith(it) }.toString(),
                "exact" to (target in words).toString(), "ns" to elapsed.toString())))
        }
        writer.close()
        check(child.waitFor() == 0)
    } finally {
        child.destroyForcibly()
    }
}

fun main(args: Array<String>) {
    val dir = Files.createTempDirectory("keyboard-replay").toFile()
    try {
        replay(args, dir)
    } finally {
        dir.deleteRecursively()
    }
}
