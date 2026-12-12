/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 FuyaoKeyboard Contributors
 */
package org.fcitx.fcitx5.android.rime

import android.content.Context
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.core.Action

/** Read schema switches only when the status panel opens, never on the keystroke path. */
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
        run: (() -> Unit)? = null
    ): Action {
        val id = nextId++
        if (run != null) handlers[id] = run
        return Action(id, false, checked != null, checked == true, name, "rime", label, label, menu)
    }

    fun build(schema: String, title: String, ascii: Boolean): Array<Action> {
        clear()
        val choices = buildList {
            add(action("ascii_mode", context.getString(R.string.rime_ascii_mode), ascii) {
                RimeNative.setOption("ascii_mode", !ascii)
            })
            for ((id, label) in RimeNative.getEnabledSchemas().orEmpty()) {
                add(action(id, label, id == schema && !ascii) {
                    if (RimeNative.switchSchema(id)) RimeNative.setOption("ascii_mode", false)
                })
            }
            add(action("fcitx-rime-deploy", context.getString(R.string.rime_deploy)))
            add(action("fcitx-rime-sync", context.getString(R.string.rime_sync)))
        }
        val switches = RimeNative.getSwitches(schema).orEmpty().map { RimeConfigLeaf.fromRow(it) }
        return buildList {
            add(action("schema", title, menu = choices.toTypedArray()))
            val nodes = buildRimeConfigTree(switches).entries["switches"] as? RimeConfigNode.Array
            for (node in nodes?.items.orEmpty()) {
                val entries = (node as? RimeConfigNode.Object)?.entries ?: continue
                val labels = entries["states"].labels()
                if (labels.size < 2) continue
                val name = (entries["name"] as? RimeConfigNode.Value)?.value
                if (name != null) {
                    if (name == "ascii_mode" || labels.size != 2) continue
                    val enabled = RimeNative.getOption(name)
                    add(action(name, labels[if (enabled) 1 else 0], enabled) {
                        RimeNative.setOption(name, !enabled)
                    })
                } else {
                    val names = entries["options"].labels()
                    if (names.size != labels.size) continue
                    val current = names.indexOfFirst(RimeNative::getOption)
                    val items = names.mapIndexed { i, option ->
                        action(option, labels[i], i == current) {
                            names.forEach { RimeNative.setOption(it, it == option) }
                        }
                    }
                    add(action(names.first(), labels[current.coerceAtLeast(0)], menu = items.toTypedArray()))
                }
            }
        }.toTypedArray()
    }

    private fun RimeConfigNode?.labels() =
        (this as? RimeConfigNode.Array)?.items.orEmpty().mapNotNull { (it as? RimeConfigNode.Value)?.value }
}
