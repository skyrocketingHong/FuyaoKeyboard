// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.lm

import ing.fuyaoskyrocket.keyboard.profiles.supportsMandarinModel
import ing.fuyaoskyrocket.keyboard.KeyboardApplication
import ing.fuyaoskyrocket.keyboard.data.prefs.AppPrefs
import ing.fuyaoskyrocket.keyboard.rime.RimeConfigLeaf
import ing.fuyaoskyrocket.keyboard.profiles.Profiles
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Tickets never become valid again, even after an immediate off/on toggle. */
internal class ModelGate {
    private val revision = AtomicLong()
    val current get() = revision.get()
    fun invalidate() { revision.incrementAndGet() }
    fun accepts(ticket: Long, mode: InputModel) = mode.local && ticket == current
}

internal object ModelPolicy {
    private val gate = ModelGate()
    private val prefs get() = AppPrefs.getInstance().keyboard
    val current get() = gate.current
    // Verification and benchmarking also open a model. Only an eligible editor can mark it active.
    val active = MutableStateFlow(false)
    fun invalidate() {
        gate.invalidate()
        active.value = false
    }
    fun ready(ticket: Long, editor: ModelEditor) {
        if (editor.valid && editor.bound && enabled(ticket)) active.value = true
    }
    private val restoreState = MutableStateFlow(false)
    val restoration = restoreState.asStateFlow()
    var restoring: Boolean
        get() = restoreState.value
        set(value) {
            if (restoreState.value == value) return
            restoreState.value = value
            trainingChanged()
            invalidate()
        }
    fun enabled(ticket: Long = current) = ticket == current && Profiles.current()?.let {
        it.model && it.supportsMandarinModel && (it.rank || it.predict)
    } == true

    // Starting librime for a snapshot can rebind an editor. Training never depends on that editor.
    private val trainingGate = ModelGate()
    val trainingTicket get() = trainingGate.current
    fun trainingChanged() = trainingGate.invalidate()
    fun training(ticket: Long = trainingTicket) = ticket == trainingTicket && !restoring &&
        !KeyboardApplication.getInstance().isDirectBootMode && prefs.lmLearning.getValue()

    // Recording a commit still requires a native profile with its own learning permission.
    fun learning(ticket: Long = current) = ticket == current && training() &&
        Profiles.current()?.let { it.native && it.learn } == true
    val associations get() = prefs.lmMemory.getValue() && prefs.lmAssociation.getValue()
    val sentences get() = associations && prefs.lmSentenceLearning.getValue()
    fun keyLearning(ticket: Long = current) = learning(ticket) && Profiles.current()?.method == "pinyin" &&
        prefs.lmKeyLearning.getValue()
}

/** The schema, not the alphabet on the physical keyboard, defines what a code means.
 * Text ranking never tries to expand codes. Only known full Pinyin tables may add words. */
internal enum class SchemaSupport {
    Native, Text, FullPinyin;

    companion object {
        private val full = setOf("fuyao_rime", "rime_ice", "wanxiang")
        private val dictionaries = setOf("fuyao_rime", "fuyao_rime.custom", "rime_ice", "wanxiang")

        fun detect(id: String, leaves: List<RimeConfigLeaf>?): SchemaSupport {
            if (id.isBlank() || leaves.isNullOrEmpty()) return Native
            val config = leaves.associate { it.path.trimStart('/') to it.value }
            if (config["schema/schema_id"] != id || config["translator/dictionary"].isNullOrBlank()) return Native
            val translators = config.filterKeys { it.startsWith("engine/translators/") }.values
            if (translators.none { it == "script_translator" || it == "table_translator" }) return Native
            if (id !in full || config["translator/dictionary"] !in dictionaries ||
                "script_translator" !in translators || config["translator/prism"]?.let { it !in full } == true) return Text
            if (config.any { (path, value) ->
                    path.startsWith("key_binder/") && path.endsWith("/accept") &&
                        (value.equals("space", true) || value == " ")
                }) return Text
            val alphabet = config["speller/alphabet"] ?: "abcdefghijklmnopqrstuvwxyz"
            if (('a'..'z').any { it !in alphabet } || alphabet.any(Char::isDigit)) return Text
            val rules = config.filterKeys { it.startsWith("speller/algebra/") }.values
            // A replacement/transliteration can turn a nominal Pinyin schema into Shuangpin.
            if (rules.any { rule -> rule.takeWhile(Char::isLetter) !in setOf("derive", "abbrev", "fuzz", "erase") }) return Text
            return FullPinyin
        }
    }
}
