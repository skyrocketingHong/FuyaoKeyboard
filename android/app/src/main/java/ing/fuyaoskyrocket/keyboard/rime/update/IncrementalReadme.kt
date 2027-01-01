/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 FuyaoKeyboard Contributors
 */
package ing.fuyaoskyrocket.keyboard.rime.update

/**
 * The `INCREMENTAL-README.txt` at the root of a diff package.
 *
 * A line `适用版本: <from> -> <to>` names the versions the package applies to. The deletion list starts at the
 * first line that mentions `已从配置包移除`; the `  - <path>` items that follow it are files to delete, and the
 * list ends at the first line that is not such an item. Earlier sections list changed files in the same way,
 * so items before that header are never deletions.
 */
class IncrementalReadme(
    val from: RimeReleaseVersion,
    val to: RimeReleaseVersion,
    /** Paths to delete from the Rime directory, as clean relative paths. */
    val deletions: List<String>
) {

    /** Whether the package applies to an installed [from] on its way to [to]. */
    fun appliesTo(from: RimeReleaseVersion?, to: RimeReleaseVersion): Boolean =
        from == this.from && to == this.to

    companion object {
        const val FILE_NAME = "INCREMENTAL-README.txt"

        private const val DELETIONS_HEADER = "已从配置包移除"
        private val APPLIES_TO = Regex("""\s*适用版本\s*[:：]\s*(\S+)\s*->\s*(\S+)\s*""")
        private val LIST_ITEM = Regex("""  - (.+)""")

        /**
         * The README in [text] (LF or CRLF line endings), with deletion paths as clean relative paths, or null
         * when it is unusable: the `适用版本` line is missing or malformed, or a deletion path is not safe.
         */
        fun parse(text: String): IncrementalReadme? {
            val lines = text.split("\r\n", "\n", "\r")
            for (line in lines) {
                val match = APPLIES_TO.matchEntire(line) ?: continue
                val from = RimeReleaseVersion.parse(match.groupValues[1]) ?: return null
                val to = RimeReleaseVersion.parse(match.groupValues[2]) ?: return null
                val header = lines.indexOfFirst { DELETIONS_HEADER in it }
                if (header < 0) return IncrementalReadme(from, to, emptyList())
                val deletions = ArrayList<String>()
                for (lineAfterHeader in lines.subList(header + 1, lines.size)) {
                    val matchItem = LIST_ITEM.matchEntire(lineAfterHeader) ?: break
                    val path = canonicalRelativePath(matchItem.groupValues[1]) ?: return null
                    if (path.isEmpty()) return null
                    deletions += path
                }
                return IncrementalReadme(from, to, deletions)
            }
            return null
        }
    }
}
