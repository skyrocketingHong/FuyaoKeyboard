// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.lm

import java.io.File

/** A profile pins immutable content, never a mutable slot or a user-supplied path. */
internal data class ModelChoice(
    val id: String, val version: String, val debug: Boolean, val step: Int, val preview: Boolean = false
)

/** Keep the pre-existing two-slot pointer format independently in each directory. */
internal class ModelSlots(
    val regular: List<File>, val debug: List<File>,
    private val describe: (File) -> ModelChoice?
) {
    val choices get() = (regular + debug).mapNotNull(describe).distinctBy { it.id }

    fun selected(id: String): List<File> {
        if (id.isEmpty()) return regular.ifEmpty { debug }
        val pinned = (regular + debug).firstOrNull { describe(it)?.id == id }
        // A pinned version cannot silently follow a rollback, update or removal.
        return listOfNotNull(pinned)
    }

    fun installing(directory: File, choice: ModelChoice): List<File> {
        val lane = if (choice.debug) debug else regular
        val older = lane.mapNotNull { dir -> describe(dir)?.takeIf { it.id != choice.id }?.let { dir to it } }
        // When swapping previews, keep a known stable package in the rollback slot.
        val stable = if (choice.preview) older.firstOrNull { '-' !in it.second.version.substringBefore('+') } else null
        return listOfNotNull(directory, (stable ?: older.firstOrNull())?.first)
    }
}
