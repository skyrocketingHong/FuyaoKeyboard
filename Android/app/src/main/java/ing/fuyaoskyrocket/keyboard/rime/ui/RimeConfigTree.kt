/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 FuyaoKeyboard Contributors
 */

package ing.fuyaoskyrocket.keyboard.rime.ui

import ing.fuyaoskyrocket.ui.component.FuyaoText
import ing.fuyaoskyrocket.ui.AppUiTheme
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.vectorResource
import ing.fuyaoskyrocket.ui.component.FuyaoIcon
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import ing.fuyaoskyrocket.keyboard.R
import ing.fuyaoskyrocket.keyboard.rime.RimeConfigNode
import ing.fuyaoskyrocket.keyboard.rime.RimeConfigValueType

/** One node of the configuration as it is shown. */
internal class ConfigRow(
    val path: String,
    val key: String,
    val depth: Int,
    val value: RimeConfigNode.Value?,
    val expandable: Boolean,
    val expanded: Boolean,
)

/** The effective configuration of a schema, expanded, collapsed and filtered by the user. */
internal class RimeConfigTree(
    tree: RimeConfigNode.Object,
    query: String,
    private val expanded: Set<String>,
    private val onExpandedChange: (Set<String>) -> Unit,
) {
    /** Whether [query] filters the nodes; the branches that match are all expanded then. */
    val filtering = query.isNotBlank()

    /** The visible nodes, each one before its children. */
    val rows = buildRows(tree, query, expanded, filtering)

    /** Expands or collapses the container at [path]; nothing happens while filtering. */
    fun toggle(path: String) {
        if (filtering) return
        onExpandedChange(if (path in expanded) expanded - path else expanded + path)
    }
}

private val ExpandedPathsSaver = listSaver<Set<String>, String>(
    save = { it.toList() },
    restore = { it.toSet() },
)

/**
 * The tree of [tree] with its expansion state, which survives recreation. A new tree starts with
 * its first level expanded.
 */
@Composable
internal fun rememberRimeConfigTree(tree: RimeConfigNode.Object?, query: String): RimeConfigTree? {
    var expanded by rememberSaveable(tree, stateSaver = ExpandedPathsSaver) {
        mutableStateOf(tree?.entries?.keys?.map { "/$it" }?.toSet() ?: emptySet())
    }
    return remember(tree, query, expanded) {
        tree?.let { RimeConfigTree(it, query, expanded) { expanded = it } }
    }
}

/** Adds the rows of [tree] to a lazy list; tapping a container row expands or collapses it. */
internal fun LazyListScope.configTreeItems(tree: RimeConfigTree) {
    items(tree.rows, key = { it.path }) { row ->
        Box(Modifier.padding(horizontal = 12.dp).background(AppUiTheme.palette.secondarySurface)) {
            ConfigTreeRow(row, filtering = tree.filtering, onToggle = tree::toggle)
        }
    }
}

/**
 * The nodes of [tree] in display order. Without a filter only the children of expanded containers
 * show; with one, every node whose path contains the query shows together with its ancestors.
 */
private fun buildRows(
    tree: RimeConfigNode.Object,
    query: String,
    expanded: Set<String>,
    filtering: Boolean,
): List<ConfigRow> {
    val needle = query.trim()
    val rows = ArrayList<ConfigRow>()

    /** Adds the node and its visible children; returns whether the node is shown. */
    fun visit(node: RimeConfigNode, path: String, key: String, depth: Int): Boolean {
        val start = rows.size
        val children: List<Pair<String, RimeConfigNode>> = when (node) {
            is RimeConfigNode.Object -> node.entries.map { (name, child) -> name to child }
            is RimeConfigNode.Array -> node.items.mapIndexed { index, child -> "@$index" to child }
            is RimeConfigNode.Value -> emptyList()
        }
        val expandable = children.isNotEmpty()
        val open = expandable && (filtering || path in expanded)
        var shown = !filtering || path.contains(needle, ignoreCase = true)
        for ((childKey, child) in children) {
            // every child is visited so that its own rows are added or dropped
            if (open) shown = visit(child, "$path/$childKey", childKey, depth + 1) || shown
        }
        if (shown) {
            rows.add(start, ConfigRow(path, key, depth, node as? RimeConfigNode.Value, expandable, open))
        }
        return shown
    }

    // the root itself has no row; its children start at the top level
    tree.entries.forEach { (key, child) -> visit(child, "/$key", key, 0) }
    return rows
}

@Composable
private fun ConfigTreeRow(row: ConfigRow, filtering: Boolean, onToggle: (String) -> Unit) {
    val value = row.value?.displayValue()
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(
                enabled = row.expandable && !filtering,
                onClickLabel = stringResource(
                    if (row.expanded) R.string.rime_collapse else R.string.rime_expand
                ),
                onClick = { onToggle(row.path) }
            )
            .padding(start = 16.dp + 12.dp * row.depth.coerceAtMost(6), end = 16.dp)
            .heightIn(min = 40.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (row.expandable) {
            // the arrow points right at a collapsed container and down at an expanded one
            val collapsed = if (LocalLayoutDirection.current == LayoutDirection.Rtl) 90f else -90f
            val angle = animateFloatAsState(if (row.expanded) 0f else collapsed)
            FuyaoIcon(
                imageVector = ImageVector.vectorResource(R.drawable.ic_ms_expand_more),
                contentDescription = null,
                modifier = Modifier.graphicsLayer {
                    rotationZ = angle.value
                },
                tint = AppUiTheme.palette.muted
            )
        } else {
            Spacer(modifier = Modifier.width(24.dp))
        }
        FuyaoText(
            text = row.key,
            modifier = Modifier.weight(2f),
            style = AppUiTheme.textStyles.body
        )
        if (value != null) {
            FuyaoText(
                text = value,
                modifier = Modifier.weight(3f),
                style = AppUiTheme.textStyles.metadata.copy(fontFamily = FontFamily.Monospace),
                color = AppUiTheme.palette.muted,
                textAlign = TextAlign.End
            )
        }
    }
}

/** The value as shown: `null` for a null node and nothing for an empty string. */
private fun RimeConfigNode.Value.displayValue(): String? = when {
    type == RimeConfigValueType.NULL -> "null"
    value.isEmpty() -> null
    else -> value
}
