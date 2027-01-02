// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.nativeime

import ing.fuyaoskyrocket.keyboard.core.NativeComposition
import java.io.File
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.add

/** Host-only worker for native_replay.py. The decoder receives keys, never the expected text. */
fun main(args: Array<String>): Unit = runBlocking {
    val index = File(args[1]).absoluteFile
    when (args[0]) {
        "build" -> {
            require(!index.exists())
            val compiler = DictionaryCompiler(requireNotNull(index.parentFile), "pinyin")
            RimeDictionaryReader.read(File(args[2]), "pinyin", { null }, emit = compiler::add)
            compiler.build(index)
            Dictionary.open(index, validate = true)
        }
        "run" -> {
            val decoder = NativeDecoder(Dictionary.open(index))
            val composition = NativeComposition()
            println("""{"ready":true}""")
            System.`in`.bufferedReader().forEachLine { raw ->
                require(raw.length in 1..128 && raw.all { it in 'a'..'z' || it == '\'' || it in 'A'..'Z' })
                composition.clear()
                for (key in raw) {
                    check(composition.insert(key))
                    val menu = decoder.decode("pinyin", composition.raw, emptySet(), abbreviate = true,
                        correct = true, limit = 256, mixed = composition.raw.any(Char::isUpperCase),
                        session = composition.session)
                    composition.replace(menu, pinyin = true)
                }
                val head = composition.words.take(16)
                println(buildJsonObject {
                    put("input", composition.code)
                    put("preedit", composition.preedit)
                    put("consumed", true)
                    put("whole", head.firstOrNull()?.let { it.consumed == raw.length && !it.correction } == true)
                    putJsonArray("candidates") { for (word in head) add(word.text) }
                    putJsonArray("comments") {
                        for (word in head) add(when {
                            word.correction -> "↺"
                            word.consumed < raw.length -> word.reading
                            else -> ""
                        })
                    }
                    putJsonArray("spans") { for (word in head) add(word.consumed) }
                })
            }
        }
        else -> error("Expected build or run")
    }
}
