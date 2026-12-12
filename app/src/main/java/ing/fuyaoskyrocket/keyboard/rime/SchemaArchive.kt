// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.rime

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS

/** A user schema is a single source file. Never walk dictionaries, generated builds or sync directories. */
internal class SchemaArchive(private val live: RimeFiles, private val workspace: File) {
    private val state = RimeFiles(workspace)
    private val archive = RimeFiles(workspace.resolve("removed"))
    private val journal = "pending.json"

    @Serializable
    private data class Change(
        val root: String,
        val previousBundled: Set<String>,
        val userIds: Set<String>,
        val restoring: Boolean,
        val originalSettings: Map<String, Boolean>
    )

    fun archivedIds(): Set<String> = archive.rootDir.listFiles().orEmpty().mapNotNullTo(mutableSetOf()) { file ->
        val id = file.name.removeSuffix(SUFFIX)
        if (file.name.endsWith(SUFFIX) && validId(id) && Files.isRegularFile(file.toPath(), NOFOLLOW_LINKS)) id else null
    }

    /**
     * Protect user overrides, linked sources and references in other installed configurations.
     * The shared base Pinyin and Stroke sources stay installed even when hidden by BundledSchemas.
     */
    fun removable(available: List<RimeSchemaInfo>, packaged: Set<String>): Set<String> {
        val bundled = available.filter { it.location == RimeSchemaLocation.SHARED && it.schemaId in packaged }
            .mapTo(mutableSetOf()) { it.schemaId }
        val users = available.filter { it.location == RimeSchemaLocation.USER && validId(it.schemaId) }
            .mapTo(mutableSetOf()) { it.schemaId } - packaged - archivedIds()
        val independent = mutableSetOf<String>()
        val referenced = mutableSetOf<String>()
        val configs = live.rootDir.listFiles() ?: return emptySet()
        for (file in configs) {
            val name = file.name
            // recipe.yaml is a package manifest listing every source, not a runtime dependency.
            if (!name.endsWith(".yaml") || name.endsWith(".dict.yaml") || name == "recipe.yaml" ||
                name == "user.yaml" || name == "installation.yaml") continue
            if (!Files.isRegularFile(file.toPath(), NOFOLLOW_LINKS) || !live.isTextFile(name)) {
                return bundled.intersect(BundledSchemas.REVERSE_LOOKUP_SOURCES)
            }
            val text = live.read(name)
            val owner = name.removeSuffix(SUFFIX).removeSuffix(".custom.yaml")
            if (name.endsWith(SUFFIX) && owner in users && DECLARED_ID.find(text)?.groupValues?.get(1) == owner) {
                independent += owner
            }
            // schema_list is the selection being rewritten, not a compiler dependency.
            val defaults = name == "default.yaml" || name == "default.custom.yaml"
            for (line in text.lineSequence()) {
                if (line.trimStart().startsWith('#')) continue
                if (defaults && SELECTION_ENTRY.containsMatchIn(line)) continue
                for (match in TOKEN.findAll(line.substringBefore(" #"))) {
                    val id = match.value
                    if (id != owner && (id in users || id in bundled)) referenced += id
                }
            }
        }
        return (bundled + independent) - (referenced - BundledSchemas.REVERSE_LOOKUP_SOURCES.intersect(bundled))
    }

    /** Call only while the repository has exclusive access to the workspace. */
    suspend fun change(
        previousBundled: Set<String>,
        userIds: Set<String>,
        restoring: Boolean,
        changeSelection: Boolean,
        setRemoved: (Set<String>) -> Unit,
        apply: suspend () -> Unit,
        reloadAfterFailure: suspend () -> Unit
    ) {
        check(!state.exists(journal)) { "Unfinished Rime schema recovery" }
        require(userIds.all(::validId))
        val source = if (restoring) archive else live
        val destination = if (restoring) live else archive
        for (id in userIds) {
            val name = id + SUFFIX
            check(source.hasRegular(name) && !destination.hasRegular(name)) { "Cannot move $name" }
        }
        val settings = if (changeSelection) SETTINGS.associateWith { name ->
            live.hasRegular(name).also { existed -> if (existed) state.write(name, live.read(name)) }
        } else emptyMap()
        val change = Change(live.rootDir.canonicalPath, previousBundled, userIds, restoring, settings)
        state.write(journal, Json.encodeToString(change))
        try {
            for (id in userIds) transfer(id + SUFFIX, source, destination)
            apply()
            Files.delete(workspace.resolve(journal).toPath())
            clearSettingsBackup()
        } catch (failure: Throwable) {
            runCatching {
                recover(setRemoved)
                reloadAfterFailure()
            }.exceptionOrNull()?.let(failure::addSuppressed)
            throw failure
        }
    }

    /** Idempotent after a crash between copying a file and removing the source. */
    fun recover(setRemoved: (Set<String>) -> Unit): Boolean {
        if (!state.hasRegular(journal)) return false
        val change = Json.decodeFromString<Change>(state.read(journal))
        check(change.root == live.rootDir.canonicalPath && change.userIds.all(::validId))
        check(SETTINGS.containsAll(change.originalSettings.keys))
        val from = if (change.restoring) live else archive
        val to = if (change.restoring) archive else live
        for (id in change.userIds) {
            val name = id + SUFFIX
            if (from.hasRegular(name)) transfer(name, from, to)
            else check(to.hasRegular(name)) { "Missing schema backup $name" }
        }
        setRemoved(change.previousBundled)
        for ((name, existed) in change.originalSettings) {
            val current = live.hasRegular(name)
            if (existed) live.write(name, state.read(name))
            else if (current) Files.delete(live.rootDir.resolve(name).toPath())
        }
        Files.delete(workspace.resolve(journal).toPath())
        clearSettingsBackup()
        return true
    }

    private fun clearSettingsBackup() {
        SETTINGS.forEach { workspace.resolve(it).delete() }
    }

    private fun RimeFiles.hasRegular(name: String): Boolean {
        val path = rootDir.resolve(name).toPath()
        if (Files.notExists(path, NOFOLLOW_LINKS)) return false
        if (!Files.isRegularFile(path, NOFOLLOW_LINKS)) throw IOException("Unsafe schema path $name")
        return true
    }

    private fun transfer(name: String, source: RimeFiles, destination: RimeFiles) {
        val text = source.read(name)
        if (!destination.hasRegular(name)) destination.write(name, text)
        check(destination.read(name) == text && source.read(name) == text) { "Schema conflict $name" }
        Files.delete(source.rootDir.resolve(name).toPath())
    }

    private companion object {
        const val SUFFIX = ".schema.yaml"
        val SETTINGS = listOf("default.custom.yaml", "user.yaml")
        val TOKEN = Regex("""[\p{L}\p{N}_+-]+""")
        val SELECTION_ENTRY = Regex("""^\s*-\s*schema\s*:""")
        val DECLARED_ID = Regex("""(?m)^\s*schema_id\s*:\s*['"]?([\p{L}\p{N}_+-]+)['"]?\s*(?:#.*)?$""")
        fun validId(id: String) = id.length in 1..128 && TOKEN.matches(id)
    }
}

/** Select every removable schema while leaving an available, enabled one in place. */
internal fun RimeSchemaState.Ready.selectAllRemovable(): Set<String> {
    val enabled = selected.filter { id -> available.any { it.schemaId == id } }
    if (enabled.isEmpty()) return emptySet()
    if (enabled.any { it !in removable }) return removable
    return removable - (current?.takeIf { it in enabled } ?: enabled.first())
}
