// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.data.emoji

import java.io.ByteArrayOutputStream
import java.io.InputStream

/** A fully validated Unicode emoji-test release. Only complete keyboard forms enter the grid. */
internal class EmojiCatalog private constructor(
    val version: String,
    val groups: List<Array<String>>,
    val tones: Map<String, Map<String, String>>,
    val names: Map<String, String>,
) {
    val size = groups.sumOf { it.size }

    companion object {
        // The Gboard 18.8.3 grid has the same 1,923 base sequences as Unicode Emoji 18.0.
        const val BUILTIN_VERSION = "18.0"
        const val BYTE_LIMIT = 2 * 1024 * 1024
        private val groupNames = listOf(
            "Smileys & Emotion", "People & Body", "Animals & Nature", "Food & Drink",
            "Travel & Places", "Activities", "Objects", "Symbols", "Flags"
        )
        private val versionPattern = Regex("""[1-9][0-9]?\.[0-9]{1,2}""")
        private val scalar = Regex("[0-9A-F]{4,6}")
        private val toneRange = 0x1F3FB..0x1F3FF

        fun readBounded(source: InputStream, limit: Int = BYTE_LIMIT, checkDeadline: () -> Unit = {}): ByteArray {
            val output = ByteArrayOutputStream()
            val buffer = ByteArray(16 * 1024)
            while (true) {
                checkDeadline()
                val count = source.read(buffer)
                if (count < 0) break
                require(count > 0 && output.size() + count <= limit)
                output.write(buffer, 0, count)
            }
            return output.toByteArray()
        }

        private fun versionCode(version: String): Int {
            require(versionPattern.matches(version))
            return version.substringBefore('.').toInt() * 100 + version.substringAfter('.').toInt()
        }

        private fun key(value: String) = value.replace("\uFE0F", "")

        fun parse(bytes: ByteArray, builtIn: List<Array<String>>, minimum: String = BUILTIN_VERSION): EmojiCatalog {
            require(bytes.size in 1..BYTE_LIMIT && builtIn.size == groupNames.size)
            val source = bytes.decodeToString(throwOnInvalidSequence = true)
            require(source.startsWith("# emoji-test.txt") && source.trimEnd().endsWith("#EOF"))
            // Keep existing BMP symbols and joiners; new emoji are allocated in the symbol blocks.
            val baseline = builtIn.flatMapTo(hashSetOf()) { it.toList() }
            val allowed = baseline.flatMapTo(hashSetOf()) { it.codePoints().toArray().asIterable() }
            val groups = List(groupNames.size) { linkedSetOf<String>() }
            val all = hashSetOf<String>()
            val tones = mutableMapOf<String, MutableMap<String, String>>()
            val bases = mutableMapOf<String, String>()
            val names = mutableMapOf<String, String>()
            var version: String? = null
            var declared: Int? = null
            var group = -1
            val seenGroups = hashSetOf<String>()
            for (line in source.lineSequence()) {
                require(line.length <= 1024)
                when {
                    line.startsWith("# Version:") -> {
                        require(version == null)
                        version = line.substringAfter(':').trim()
                        require(versionCode(version) >= versionCode(minimum))
                    }
                    line.startsWith("# group:") -> {
                        val name = line.substringAfter(':').trim()
                        require(seenGroups.add(name))
                        group = groupNames.indexOf(name)
                        require(group >= 0 || name == "Component")
                    }
                    line.startsWith("# fully-qualified") -> {
                        require(declared == null)
                        declared = line.substringAfter(':').trim().toInt()
                    }
                    line.isBlank() || line.startsWith('#') -> continue
                    else -> {
                        val status = line.substringAfter(';').substringBefore('#').trim()
                        if (status in listOf("component", "minimally-qualified", "unqualified")) continue
                        require(status == "fully-qualified" && group >= 0 && declared == null)
                        val points = line.substringBefore(';').trim().split(' ')
                        require(points.size in 1..16)
                        val text = StringBuilder()
                        val unmodified = StringBuilder()
                        val modifiers = mutableSetOf<Int>()
                        for (token in points) {
                            require(scalar.matches(token))
                            val point = token.toInt(16)
                            require(point in allowed || point in 0x1F000..0x1FAFF)
                            text.appendCodePoint(point)
                            if (point in toneRange) modifiers.add(point) else unmodified.appendCodePoint(point)
                        }
                        val value = text.toString()
                        require(line.substringAfter('#').trimStart().substringBefore(' ') == value)
                        require(value.first().code >= 128 || (value.length == 3 && value.endsWith("\uFE0F\u20E3")))
                        require(value.first() != '\u200D' && value.last() != '\u200D')
                        require(value.first() != '\uFE0F' && value.first() != '\u20E3')
                        require(value.codePointAt(0) !in toneRange && value.codePointAt(0) < 0xE0000)
                        require(value.drop(1).none { it.code < 128 })
                        require(all.add(value) && all.size <= 10_000)
                        val baseKey = key(unmodified.toString())
                        if (modifiers.isEmpty()) {
                            groups[group].add(value)
                            bases[baseKey] = value
                            // New entries can be searched before the bundled aliases are refreshed.
                            val name = line.substringAfter('#').trimStart().substringAfter(' ', "").substringAfter(' ', "")
                            if (name.isNotBlank()) names[value] = name.lowercase()
                        } else if (modifiers.size == 1) {
                            // The five conventional long-press choices use one tone for all people.
                            val base = bases[baseKey] ?: continue
                            val tone = String(Character.toChars(modifiers.first()))
                            tones.getOrPut(base) { mutableMapOf() }[tone] = value
                        }
                    }
                }
            }
            require(declared == all.size && groups.all { it.isNotEmpty() })
            require(all.containsAll(baseline))
            // Retain the familiar Gboard ordering and append new sequences within each group.
            val ordered = groups.mapIndexed { index, released ->
                (builtIn[index].toList() + released.filter { it !in baseline }).toTypedArray()
            }
            return EmojiCatalog(requireNotNull(version), ordered, tones, names)
        }
    }
}
