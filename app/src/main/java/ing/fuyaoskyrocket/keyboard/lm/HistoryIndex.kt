// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.lm

import ing.fuyaoskyrocket.keyboard.rime.backup.RimeSyncArchive
import java.io.File

/** Rebuilt from the local, already merged sync export. No timestamp is inferred from Rime ticks. */
internal class HistoryIndex private constructor(
    private val counts: Map<String, Int>,
    private val codes: Map<String, Int>
) {
    val size get() = counts.size
    fun count(dictionary: String, code: String, word: String): Int {
        if (dictionary.isBlank()) return 0
        val key = learningId(dictionary) + learningId(word)
        return codes[key + learningId(normalize(code))] ?: counts[key] ?: 0
    }

    companion object {
        val empty = HistoryIndex(emptyMap(), emptyMap())
        private fun normalize(code: String) = code.filterNot { it.isWhitespace() || it == '\'' }
        private val frequency = Regex("""(?:^|\s)c=(-?\d+)(?:\s|$)""")
        fun read(snapshots: List<File>): HistoryIndex {
            val counts = HashMap<String, Int>()
            val codes = HashMap<String, Int>()
            snapshots.forEach { file ->
                val dictionary = learningId(RimeSyncArchive.validateLocalSnapshot(file))
                file.useLines { lines ->
                    for (line in lines) {
                        if (line.startsWith('#') || line.length !in 5..1024) continue
                        val fields = line.split('\t', limit = 3)
                        if (fields.size != 3 || fields[1].isBlank()) continue
                        val code = normalize(fields[0])
                        if (code.isEmpty()) continue
                        val count = frequency.find(fields[2])?.groupValues?.get(1)?.toIntOrNull() ?: continue
                        if (count <= 0) continue
                        val key = dictionary + learningId(fields[1])
                        val encoded = key + learningId(code)
                        if (counts.size >= 100_000 && key !in counts || codes.size >= 200_000) continue
                        counts[key] = maxOf(counts[key] ?: 0, count)
                        codes[encoded] = maxOf(codes[encoded] ?: 0, count)
                    }
                }
            }
            return HistoryIndex(counts, codes)
        }
    }
}
