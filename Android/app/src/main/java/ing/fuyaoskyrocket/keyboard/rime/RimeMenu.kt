/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 FuyaoKeyboard Contributors
 */
package ing.fuyaoskyrocket.keyboard.rime

import android.content.Context
import ing.fuyaoskyrocket.keyboard.R
import ing.fuyaoskyrocket.keyboard.core.Action

/** An empty options list denotes a binary switch. Indexes align with states and optional abbrev. */
data class RimeMenuSwitch(
    val name: String,
    val options: List<String>,
    val states: List<String>,
    val index: Int,
    val icon: String
) {
    val label: String get() = states[index]
}

internal fun readMenuSwitches(
    leaves: List<RimeConfigLeaf>,
    getOption: (String) -> Boolean
): List<RimeMenuSwitch> {
    // config_next returns switches/@N/... and the JNI reader adds the leading slash.
    val switches = buildRimeConfigTree(leaves).entries["switches"] as? RimeConfigNode.Array
    fun values(node: RimeConfigNode?) = (node as? RimeConfigNode.Array)?.items.orEmpty().map {
        (it as? RimeConfigNode.Value)?.value.orEmpty()
    }
    return switches?.items.orEmpty().mapNotNull { node ->
        val entries = (node as? RimeConfigNode.Object)?.entries ?: return@mapNotNull null
        val states = values(entries["states"])
        if (states.size < 2 || states.any(String::isBlank)) return@mapNotNull null
        val options = values(entries["options"])
        val name = (entries["name"] as? RimeConfigNode.Value)?.value
        val index = if (options.isEmpty()) {
            if (name.isNullOrBlank() || states.size != 2) return@mapNotNull null
            if (getOption(name)) 1 else 0
        } else {
            if (options.size != states.size || options.any(String::isBlank)) return@mapNotNull null
            options.indexOfFirst(getOption).coerceAtLeast(0)
        }
        val icon = values(entries["abbrev"]).getOrNull(index)?.takeIf(String::isNotBlank) ?: states[index]
        RimeMenuSwitch(name ?: options.first(), options, states, index, icon)
    }
}

/** The settings list and pinned labels never invalidate the active menu callbacks. */
internal fun schemaSwitches(schema: String, ascii: Boolean): List<RimeMenuSwitch> {
    if (schema.isBlank()) return emptyList()
    val leaves = RimeNative.getSwitches(schema).orEmpty().map { RimeConfigLeaf.fromRow(it) }
    return readMenuSwitches(leaves) { name ->
        if (name == "ascii_mode") ascii else RimeNative.getOption(name)
    }
}

/** Read the action tree on demand, never on the keystroke path. */
internal class RimeMenu(private val context: Context) {
    private val handlers = mutableMapOf<Int, () -> Unit>()
    private var nextId = 1

    fun clear() = handlers.clear()

    fun activate(id: Int) = handlers[id]?.invoke()

    private fun action(
        name: String,
        label: String,
        checked: Boolean? = null,
        menu: Array<Action>? = null,
        icon: String = "",
        run: (() -> Unit)? = null
    ): Action {
        val id = nextId++
        if (run != null) handlers[id] = run
        return Action(id, false, checked != null, checked == true, name, icon, label, label, menu)
    }

    fun build(schema: String, title: String, ascii: Boolean): Array<Action> {
        clear()
        val switches = schemaSwitches(schema, ascii)
        val choices = buildList {
            if (switches.none { it.name == "ascii_mode" }) {
                add(action("ascii_mode", context.getString(R.string.rime_ascii_mode), ascii) {
                    RimeNative.setOption("ascii_mode", !ascii)
                })
            }
            for ((id, label) in RimeNative.getEnabledSchemas().orEmpty()) {
                add(action(id, label, id == schema && !ascii) {
                    if (RimeNative.switchSchema(id)) RimeNative.setOption("ascii_mode", false)
                })
            }
            add(action("rime-deploy", context.getString(R.string.rime_deploy)))
            add(action("rime-sync", context.getString(R.string.rime_sync)))
        }
        return buildList {
            add(action("schema", title, menu = choices.toTypedArray(), icon = "rime"))
            for (switch in switches) {
                if (switch.options.isEmpty()) {
                    val enabled = switch.index == 1
                    add(action(switch.name, switch.label, enabled, icon = switch.icon) {
                        RimeNative.setOption(switch.name, !enabled)
                    })
                } else {
                    val choices = switch.options.mapIndexed { i, option ->
                        action(option, switch.states[i], i == switch.index) {
                            switch.options.forEach { RimeNative.setOption(it, it == option) }
                        }
                    }
                    add(action(switch.name, switch.label, menu = choices.toTypedArray(), icon = switch.icon))
                }
            }
        }.toTypedArray()
    }
}
