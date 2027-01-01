/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 FuyaoKeyboard Contributors
 */
package ing.fuyaoskyrocket.keyboard.rime

enum class RimeSchemaLocation { USER, SHARED }

data class RimeSchemaInfo(
    val schemaId: String,
    val name: String,
    val version: String,
    val author: String,
    val description: String,
    val location: RimeSchemaLocation
) {
    /** Existing FuyaoRime releases inherited the upstream credit. Do not rewrite local YAML
     * or a custom author's value. New packages declare the distribution author directly. */
    internal val displayAuthor: String get() =
        if (schemaId == "fuyao_rime" && name.trim() == "Fuyao Rime" && author.trim() == "Dvel")
            "扶摇skyrocketing" else author

    companion object {
        /**
         * Builds an info from a native row
         * `[schemaId, name, version, author, description, location]`,
         * or null when the id is blank.
         */
        fun fromRow(row: Array<String?>): RimeSchemaInfo? {
            val id = row.getOrNull(0).orEmpty()
            if (id.isBlank()) {
                return null
            }
            return RimeSchemaInfo(
                schemaId = id,
                name = row.getOrNull(1).orEmpty(),
                version = row.getOrNull(2).orEmpty(),
                author = row.getOrNull(3).orEmpty(),
                description = row.getOrNull(4).orEmpty(),
                location = if (row.getOrNull(5) == "user") {
                    RimeSchemaLocation.USER
                } else {
                    RimeSchemaLocation.SHARED
                }
            )
        }
    }
}

data class RimeDirectories(val userDir: String, val sharedDir: String)

enum class RimeConfigValueType {
    BOOL, INT, DOUBLE, STRING, NULL;

    companion object {
        /** The type named by a native row. An unknown name reads as a null value. */
        fun fromName(name: String): RimeConfigValueType =
            entries.firstOrNull { it.name.equals(name, ignoreCase = true) } ?: NULL
    }
}

data class RimeConfigLeaf(val path: String, val type: RimeConfigValueType, val value: String) {
    companion object {
        /** Builds a leaf from a native row `[path, type, value]`. */
        fun fromRow(row: Array<String>): RimeConfigLeaf {
            val type = RimeConfigValueType.fromName(row.getOrNull(1).orEmpty())
            return RimeConfigLeaf(
                path = row.getOrNull(0).orEmpty(),
                type = type,
                value = if (type == RimeConfigValueType.NULL) "" else row.getOrNull(2).orEmpty()
            )
        }
    }
}

sealed class RimeConfigNode {
    data class Object(val entries: LinkedHashMap<String, RimeConfigNode>) : RimeConfigNode()
    data class Array(val items: List<RimeConfigNode>) : RimeConfigNode()
    data class Value(val type: RimeConfigValueType, val value: String) : RimeConfigNode()
}

data class NativeLogSummary(val errors: List<String>, val warnings: List<String>)

private val GLOG_LINE = Regex(
    """^(?<severity>[IWEF])(?:\d{8}|\d{4}) \d{2}:\d{2}:\d{2}\.\d{6} +\d+ +(?:\d+ +)?[^\]]+\] (?<message>.*)$"""
)

/**
 * Recognises glog headers with either date format and an optional process id.
 *
 * A line that does not match continues the entry before it, when there is one, and is
 * otherwise ignored. Each entry is the header's message followed by its continuation lines.
 * `E` and `F` are reported as errors, `W` as warnings and `I` is dropped.
 */
fun parseNativeLog(log: String): NativeLogSummary {
    val errors = mutableListOf<String>()
    val warnings = mutableListOf<String>()
    // severity of the entry that is still open, or null when there is none
    var severity: Char? = null
    val entry = StringBuilder()

    fun closeEntry() {
        when (severity) {
            'E', 'F' -> errors.add(entry.toString())
            'W' -> warnings.add(entry.toString())
        }
        severity = null
    }

    for (line in log.trimEnd('\r', '\n').lineSequence()) {
        val header = GLOG_LINE.find(line)
        if (header != null) {
            closeEntry()
            severity = header.groups["severity"]!!.value[0]
            entry.setLength(0)
            entry.append(header.groups["message"]!!.value)
        } else if (severity == 'W' || severity == 'E' || severity == 'F') {
            entry.append('\n').append(line)
        }
    }
    closeEntry()
    return NativeLogSummary(errors, warnings)
}

/**
 * Builds a tree from leaf paths: root `/`, map keys separated by `/`, list items `@N`.
 *
 * Containers are created in leaf order. The builder is lenient: the first leaf
 * wins when paths collide or disagree about a node's kind, a malformed path is
 * skipped, and a null value is always reported with an empty string.
 */
fun buildRimeConfigTree(leaves: List<RimeConfigLeaf>): RimeConfigNode.Object {
    val root = Builder.Object()
    for (leaf in leaves) {
        val segments = parseConfigPath(leaf.path) ?: continue
        var node: Builder = root
        var reachable = true
        for (i in 0 until segments.lastIndex) {
            val child = containerAt(node, segments[i], segments[i + 1] is Segment.Index)
            if (child == null) {
                reachable = false
                break
            }
            node = child
        }
        if (reachable) {
            putLeaf(node, segments.last(), leaf)
        }
    }
    return root.toNode() as RimeConfigNode.Object
}

private sealed class Segment {
    class Key(val value: String) : Segment()
    class Index(val value: Int) : Segment()
}

/** `/a/b/@0/c` identifies item 0 under key `b`. Null for a malformed path. */
private fun parseConfigPath(path: String): List<Segment>? {
    if (!path.startsWith("/")) {
        return null
    }
    val segments = path.substring(1).split('/').map { text ->
        when {
            text.isEmpty() || text == "." -> return null
            text.startsWith("@") -> {
                val digits = text.substring(1)
                if (digits.isEmpty() || digits.any { it !in '0'..'9' }) {
                    return null
                }
                Segment.Index(digits.toIntOrNull()?.takeIf { it < MAX_CONFIG_LIST_ITEMS } ?: return null)
            }
            else -> Segment.Key(text)
        }
    }
    return segments.takeIf { it.firstOrNull() is Segment.Key }
}

// Bound the number of placeholders when lists have missing entries.
private const val MAX_CONFIG_LIST_ITEMS = 100_000

private sealed class Builder {
    class Object : Builder() {
        val entries = LinkedHashMap<String, Builder>()
    }

    class Array : Builder() {
        // null marks an index that no leaf has been given for
        val items = ArrayList<Builder?>()
    }

    class Value(val type: RimeConfigValueType, val value: String) : Builder()
}

private fun newContainer(array: Boolean): Builder = if (array) Builder.Array() else Builder.Object()

private fun hasKind(node: Builder, array: Boolean) =
    if (array) node is Builder.Array else node is Builder.Object

private fun padWith(list: Builder.Array, index: Int) {
    while (list.items.size <= index) {
        list.items.add(null)
    }
}

/**
 * The child of `node` at `segment`, created as a container of the given kind when
 * absent. Null when the path conflicts with what is already there.
 */
private fun containerAt(node: Builder, segment: Segment, array: Boolean): Builder? {
    when (node) {
        is Builder.Object -> {
            if (segment !is Segment.Key) {
                return null
            }
            val existing = node.entries[segment.value]
            if (existing != null) {
                return if (hasKind(existing, array)) existing else null
            }
            return newContainer(array).also { node.entries[segment.value] = it }
        }
        is Builder.Array -> {
            if (segment !is Segment.Index) {
                return null
            }
            padWith(node, segment.value)
            val existing = node.items[segment.value]
            if (existing != null) {
                return if (hasKind(existing, array)) existing else null
            }
            return newContainer(array).also { node.items[segment.value] = it }
        }
        else -> return null
    }
}

/** Sets the leaf under `node`. Returns false when the place is taken or not addressable. */
private fun putLeaf(node: Builder, segment: Segment, leaf: RimeConfigLeaf): Boolean {
    val value = Builder.Value(leaf.type, leaf.value)
    when (node) {
        is Builder.Object -> {
            if (segment !is Segment.Key || segment.value in node.entries) {
                return false
            }
            node.entries[segment.value] = value
        }
        is Builder.Array -> {
            if (segment !is Segment.Index) {
                return false
            }
            padWith(node, segment.value)
            if (node.items[segment.value] != null) {
                return false
            }
            node.items[segment.value] = value
        }
        else -> return false
    }
    return true
}

private fun Builder.toNode(): RimeConfigNode = when (this) {
    is Builder.Object -> RimeConfigNode.Object(LinkedHashMap(entries.mapValues { it.value.toNode() }))
    is Builder.Array -> RimeConfigNode.Array(
        items.map { it?.toNode() ?: RimeConfigNode.Value(RimeConfigValueType.NULL, "") }
    )
    is Builder.Value ->
        RimeConfigNode.Value(type, if (type == RimeConfigValueType.NULL) "" else value)
}
