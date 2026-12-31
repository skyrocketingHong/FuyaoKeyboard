// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.lm

import kotlin.math.ln1p
import kotlin.math.roundToInt

/** Deterministic minimum negative log-probability path. IDs 128..383 encode raw bytes. */
internal class HybridCodec(val tokens: List<String>, private val cost: List<Int>, syllables: List<String>,
                           val paths: PinyinPaths? = null) {
    private val ids = tokens.withIndex().drop(384).associate { it.value to it.index }
    var extra: Map<String,Map<String,Int>> = emptyMap()
    val sounds = syllables.withIndex().associate { it.value to it.index + 2 }

    val adapter by lazy { SpellingAdapter(sounds.keys, paths?.enhanced == true) }

    init {
        require(tokens.size == 16384 && tokens.toSet().size == tokens.size && cost.size == tokens.size)
        require(tokens.take(4) == listOf("<pad>", "<unk>", "<bos>", "<eos>"))
        require((0..255).all { tokens[128+it] == "<0x" + it.toString(16).uppercase().padStart(2,'0') + ">" })
        require(cost.all { it in 1..65535 } && tokens.drop(384).all {
            it.codePointCount(0,it.length) in 1..8 && it == it.encodeToByteArray().decodeToString() && it.none(Char::isISOControl)
        })
        require(sounds.size == syllables.size && sounds.size in 1..510 && sounds.keys.all {
            it.length in 1..6 && it.all { c -> c in 'a'..'z' }
        })
    }

    fun encode(text: String): IntArray {
        val cps = text.codePoints().toArray()
        val best = IntArray(cps.size+1) { Int.MAX_VALUE }
        val from = IntArray(best.size)
        val last = IntArray(best.size)
        best[0] = 0
        for (i in cps.indices) {
            for (n in 1..minOf(8,cps.size-i)) {
                val id = ids[String(cps, i, n)] ?: if (n == 1) -1 else continue
                val alt = best[i] + if (id < 0) 65536 else cost[id]
                if (alt < best[i+n]) {
                    best[i+n] = alt
                    from[i+n] = i
                    last[i+n] = id
                }
            }
        }
        var i = cps.size
        val reversed = ArrayList<Int>()
        while (i > 0) {
            val id = last[i]
            i = from[i]
            if (id >= 0) reversed.add(id)
            else Character.toString(cps[i]).encodeToByteArray().reversed().forEach { reversed.add(128+(it.toInt() and 255)) }
        }
        return reversed.asReversed().toIntArray()
    }

    fun letters(text: String) = text.codePoints().map { ids[Character.toString(it)] ?: 1 }.toArray()

    // A syllable covers one contiguous letter span. Unknown letters cost more
    // than a known syllable and never erase the rest of a malformed sequence.
    fun split(raw: String): List<String> {
        val cost = IntArray(raw.length+1) { Int.MAX_VALUE }
        val from = IntArray(cost.size)
        cost[0]=0
        for (i in raw.indices) for (end in i+1..minOf(raw.length,i+6)) {
            val penalty = if (raw.substring(i,end) in sounds) 1 else if (end==i+1) 8 else continue
            if (cost[i]+penalty < cost[end]) {
                cost[end]=cost[i]+penalty
                from[end]=i
            }
        }
        val parts=mutableListOf<String>()
        var i=raw.length
        while(i>0) {
            parts.add(raw.substring(from[i],i))
            i=from[i]
        }
        return parts.asReversed()
    }

    fun pack(context: String, raw: String, native: List<String>, pool: LocalCandidates.Pool,
             scores: Map<String,Float>): JointInput {
        require(raw.length in 1..128 && (raw.all { it in 'a'..'z' } ||
            paths?.enhanced == true && KnowledgeLexicon.mixed(raw)))
        // Formats 4–6 have only 32 key IDs. A literal occupies a full position
        // with the existing unknown-key mask, while its original candidate survives.
        val code = raw.lowercase().map { if (it in 'a'..'z') it else '?' }.joinToString("")
        val data = LongArray(WIDTH)
        data[0]=2
        encode(context).takeLast(63).forEachIndexed { i,id -> data[i+1]=id.toLong() }
        code.forEachIndexed { i,c -> data[64+i]=if (c == '?') 27L else (c-'a'+1).toLong() }
        val chunks=split(code)
        var offset=0
        chunks.forEachIndexed { i,part ->
            if (i<32) data[192+i]=(sounds[part] ?: 1).toLong()
            repeat(part.length) { data[224+offset++]=minOf(32,i+1).toLong() }
        }
        val first=native.firstOrNull()
        val words=mutableListOf<String>()
        for (word in pool.shortlist(paths?.scoreLimit == 8)) {
            val letters=letters(word)
            if (letters.size !in 1..32 || word !in scores) continue
            val off=352+words.size*48
            letters.forEachIndexed { i,id->data[off+i]=id.toLong() }
            val rank=native.indexOf(word)
            val edit=pool.recalled.firstOrNull { it.text==word }
            val pattern=edit?.pattern.orEmpty()
            val pos=pattern.substringBefore('>').takeIf { it.isNotEmpty() }?.let(code::indexOf) ?: -1
            val features=intArrayOf((scores.getValue(word).coerceIn(-32f,0f)*100).roundToInt(),
                rank+1,(ln1p((pool.frequencies[word] ?: 0).toDouble())*100).roundToInt(),
                if (word in pool.paths) 1 else 0, pattern.length, pos+1, letters.size, encode(word).size,
                if (word==first) 1 else 0, if (word in pool.frequencies) 1 else 0,
                if (word.any { it in 'a'..'z' || it in 'A'..'Z' }) 1 else 0,
                if (pattern.startsWith(">")) 1 else 0, if (pattern.endsWith(">")) 1 else 0,
                if (edit?.strongEdit==true) 1 else 0, chunks.size, if (word.length==first?.length) 1 else 0)
            features.forEachIndexed { i,value->data[off+32+i]=value.toLong() }
            words.add(word)
            if (words.size==16) break
        }
        return JointInput(words,data)
    }
    companion object { const val WIDTH = 1120 }
}
