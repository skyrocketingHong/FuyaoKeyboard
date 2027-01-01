/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 FuyaoKeyboard Contributors
 */
package ing.fuyaoskyrocket.keyboard.rime.update

import kotlinx.serialization.json.Json
import timber.log.Timber
import java.io.File
import java.io.IOException
import java.nio.file.DirectoryNotEmptyException
import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption
import java.nio.file.attribute.BasicFileAttributes
import java.nio.file.attribute.FileTime
import java.util.Properties

/** Outcome of [RimeConfigInstaller.install]. */
data class InstallResult(
    val target: RimeReleaseVersion,
    val isDiff: Boolean,
    /** Files copied from the package into the Rime directory. */
    val copiedFiles: Int,
    /** Paths removed because the package no longer carries them (diff packages only). */
    val deletedPaths: Int
)

/**
 * Installs Rime config packages into the Rime user directory.
 *
 * The package decides the mode. With an `INCREMENTAL-README.txt` it is a diff, whose `适用版本` line has to
 * match the version marker in the Rime directory and the target version. Without one it is a full package: each
 * top-level entry replaces the same-named entry wholesale, which also drops files removed between releases.
 * Protected paths (see [isProtectedPath]) are never written, deleted or overwritten.
 *
 * A diff that would write below a symlink is refused: symlinks inside the Rime directory are never followed.
 */
class RimeConfigInstaller {

    internal class PreparedInstallation(
        val result: InstallResult,
        val grammarEnabled: Boolean?,
        val addOn: Boolean,
        private val workspace: Path,
        val recordVersion: () -> Unit,
        private val restore: () -> Unit
    ) {
        fun commit() = retireWorkspace(workspace)

        fun rollback(failure: Throwable): Boolean {
            try {
                restore()
                commit()
            } catch (error: Exception) {
                failure.addSuppressed(IOException("Rime rollback was incomplete. Backup: $workspace", error))
                Timber.e(error, "Rime rollback was incomplete. Backup: %s", workspace)
                return false
            }
            return true
        }
    }

    /**
     * Installs [zip] into [rimeDir] as version [target]. Blocking; call on an IO dispatcher.
     *
     * [workDir] holds temporary staging and backup files. Every
     * path the install removes or overwrites is copied to the backup first, and when any step fails the Rime
     * directory gets its previous content back before the exception is rethrown. Symlinks inside [rimeDir] are
     * never followed: they count as files, a file of the package replaces a same-named symlink, and nothing is
     * ever written through one.
     *
     * @throws InvalidPackageException when the package is rejected or does not apply; [rimeDir] is not touched
     */
    fun install(zip: File, rimeDir: File, workDir: File, target: RimeReleaseVersion): InstallResult =
        prepare(zip, rimeDir, workDir, target).let { installation ->
            try {
                installation.recordVersion()
                installation.commit()
                installation.result
            } catch (error: Throwable) {
                installation.rollback(error)
                throw error
            }
        }

    /** Retains the backup until the caller confirms deployment. */
    internal fun prepare(
        zip: File?,
        rimeDir: File,
        workDir: File,
        target: RimeReleaseVersion,
        writeFuyaoMarker: Boolean = true,
        modelZip: File? = null,
        useWanxiang: Boolean = true,
        modelChange: WanxiangReceipt? = null,
        localImport: Boolean = false,
    ): PreparedInstallation {
        require((zip == null) == (modelChange != null))
        val root = rimeDir.canonicalFile.toPath()
        if (pendingWorkspace(workDir) != null) throw IOException("An earlier Rime update still needs recovery")
        val workspace = Files.createTempDirectory(Files.createDirectories(workDir.toPath()), "transaction-")
        val stagingDir = workspace.resolve(STAGING_DIR_NAME)
        val backupDir = workspace.resolve(BACKUP_DIR_NAME)
        var installation: PreparedInstallation? = null
        try {
            // The package is unpacked and checked in staging; rimeDir stays untouched until all of that has passed.
            val staging = stagingDir.toFile()
            if (modelChange != null && modelChange != WanxiangReceipt.read(rimeDir)) {
                throw InvalidPackageException("The active FuyaoRime package changed")
            }
            val contents = if (zip != null) extractPackage(zip, staging) else {
                Files.createDirectory(stagingDir)
                ExtractedPackage(emptyList(), emptyList(), null)
            }
            val addition = if (localImport && zip != null) JyutpingPackage.stage(zip, contents, rimeDir, staging) else null
            if (addition != null && (writeFuyaoMarker || modelZip != null)) {
                throw InvalidPackageException("A Jyutping add-on cannot replace a release or install a model")
            }
            val keyboard = if (modelChange != null) modelChange.keyboard else KeyboardPackage.read(staging)
            if (keyboard != null && keyboard.version != target.toString()) {
                throw InvalidPackageException("Unexpected keyboard package version")
            }
            if (modelZip != null && keyboard == null) {
                throw InvalidPackageException("A separate Wanxiang model requires a keyboard package manifest")
            }
            val manifest = if (keyboard != null && modelChange == null) {
                Files.readAllBytes(stagingDir.resolve(KeyboardPackage.MANIFEST))
            } else null
            val readme = contents.incrementalReadme
            if (readme != null) {
                val local = if (keyboard != null) readKeyboardVersion(rimeDir) else readLocalVersion(rimeDir)
                if (!readme.appliesTo(local, target)) {
                    throw InvalidPackageException(
                        "Diff package applies to ${readme.from} -> ${readme.to}, " +
                            "but the installed version is ${local ?: "unknown"} and the target is $target"
                    )
                }
            }
            var extracted = addition ?: keyboard?.prepareModel(rimeDir, staging, modelZip, contents, useWanxiang) ?: contents
            // An unversioned local full ZIP still carries the same editable patch names.
            // Detect its layout independently of whether it can establish a release baseline.
            val fuyaoLayout = "fuyao_rime.schema.yaml" in contents.fileEntries &&
                "fuyao_rime.custom.dict.yaml" in contents.fileEntries
            val managed = modelChange != null || writeFuyaoMarker || keyboard != null || fuyaoLayout
            val preserved = if (managed) {
                preserveUserPatches(root, stagingDir, extracted, keyboard != null).toMutableSet()
            } else mutableSetOf()
            val patch = WanxiangReceipt.PATCH
            val patchSource = if (patch in preserved || patch !in extracted.fileEntries) rimeDir else staging
            val changed = managed && WanxiangReceipt.stagePatch(patchSource, staging, useWanxiang)
            if (changed) {
                preserved.remove(patch)
                extracted = extracted.withFiles(listOf(patch))
                if (keyboard == null && useWanxiang) {
                    val model = (if (KeyboardPackage.MODEL in extracted.fileEntries) staging else rimeDir)
                        .resolve(KeyboardPackage.MODEL)
                    if (!Files.isRegularFile(model.toPath(), LinkOption.NOFOLLOW_LINKS) || model.length() == 0L) {
                        throw InvalidPackageException("The FuyaoRime full package is missing its Wanxiang model")
                    }
                }
            } else if (modelChange != null || keyboard?.modelOptional == true) {
                throw InvalidPackageException("The FuyaoRime grammar setting is missing or customized")
            }
            val keepBaseline = modelChange != null || addition != null
            val merge = readme != null || keepBaseline
            val plan = Plan(
                isDiff = merge,
                replacedTopLevel = if (!merge) extracted.topLevelEntries - preserved else emptyList(),
                overwrittenFiles = if (!merge) emptyList() else extracted.fileEntries - preserved,
                deletedPaths = readme?.deletions.orEmpty().filterNot {
                    isProtectedPath(it) || it in preserved || it.equals(WanxiangReceipt.LOCAL, ignoreCase = true)
                }
            )
            if (!rimeDir.isDirectory && !rimeDir.mkdirs()) throw IOException("Cannot create $rimeDir")
            // a diff merges into the directories below rimeDir, so nothing on the way may be a file or a symlink
            plan.overwrittenFiles.firstOrNull { hasLeafAncestor(root, it) }?.let {
                throw IOException("Cannot install '$it': a directory on the way to it is a file or a symbolic link")
            }
            val snapshot = Snapshot.take(root)
            snapshot.backupTo(root, backupDir, plan.affectedPaths(snapshot))
            writeJournal(workspace, root, snapshot, plan)
            val result = InstallResult(target, plan.isDiff && addition == null, extracted.fileEntries.size, plan.deletedPaths.size)
            installation = PreparedInstallation(
                result, useWanxiang.takeIf { changed }, addition != null, workspace,
                recordVersion = {
                    if (keepBaseline) {
                        // Additions and grammar changes retain the installed edition and its update baseline.
                    } else if (writeFuyaoMarker && manifest != null) {
                        Files.write(root.resolve(KeyboardPackage.MANIFEST), manifest, StandardOpenOption.CREATE_NEW)
                    } else if (writeFuyaoMarker) {
                        Files.writeString(
                            root.resolve(VERSION_MARKER_FILE), target.toString(), StandardOpenOption.CREATE_NEW
                        )
                    } else if (!merge && (keyboard != null || fuyaoLayout)) {
                        val receipt = WanxiangReceipt(target.toString(), keyboard)
                        Files.writeString(root.resolve(WanxiangReceipt.LOCAL), Json.encodeToString(receipt),
                            StandardOpenOption.CREATE_NEW)
                    }
                },
                restore = { rollback(root, snapshot, backupDir, plan) }
            )
            apply(root, stagingDir, plan, keepBaseline)
            touchDefaultCustom(root)
            Timber.i(
                "Installed Rime config $target (${if (plan.isDiff) "diff" else "full"} package): " +
                    "${extracted.fileEntries.size} files copied, ${plan.deletedPaths.size} paths deleted"
            )
            runCatching { deleteTree(stagingDir) }
            return installation
        } catch (t: Throwable) {
            if (installation == null) runCatching { deleteTree(workspace) }
            else installation.rollback(t)
            throw t
        }
    }

    /** Restores an update interrupted by process termination, before the engine reads its files. */
    internal fun recover(rimeDir: File, workDir: File, beforeRestore: () -> Unit = {}): Boolean {
        val workspace = pendingWorkspace(workDir) ?: return false
        val root = rimeDir.canonicalFile.toPath()
        val journal = Properties().apply {
            Files.newInputStream(workspace.resolve(JOURNAL_FILE_NAME)).use { load(it) }
        }
        if (journal.getProperty("format") != "1" || journal.getProperty("root") != root.toString()) {
            throw IOException("Rime recovery directory does not match the current data directory")
        }
        val keys = journal.stringPropertyNames()
        fun paths(prefix: String): List<String> = keys.asSequence().filter { it.startsWith(prefix) }
            .map { key ->
                key.removePrefix(prefix).also { path ->
                    val relative = Path.of(path)
                    if (path.isEmpty() || relative.isAbsolute || relative.normalize() != relative ||
                        relative.startsWith("..")) {
                        throw IOException("Invalid path in the Rime recovery journal")
                    }
                }
            }.sorted().toList()

        val backedUp = paths("backup:")
        val backupDir = workspace.resolve(BACKUP_DIR_NAME)
        val directories = mutableSetOf<String>()
        val symlinks = mutableSetOf<String>()
        for (path in backedUp) {
            val saved = backupDir.resolve(path)
            val attributes = Files.readAttributes(saved, BasicFileAttributes::class.java, LinkOption.NOFOLLOW_LINKS)
            if (attributes.isDirectory) directories += path
            if (attributes.isSymbolicLink) symlinks += path
        }
        val snapshot = Snapshot(paths("previous:").toSet(), directories, symlinks, backedUp)
        val plan = Plan(false, paths("replace:"), paths("write:"), emptyList())
        beforeRestore()
        Files.createDirectories(root)
        rollback(root, snapshot, backupDir, plan)
        // A completed native deploy may already have generated caches for the interrupted config.
        Files.newDirectoryStream(root, "*.yaml").use { configs ->
            val config = configs.firstOrNull { Files.isRegularFile(it, LinkOption.NOFOLLOW_LINKS) }
            if (config != null) Files.setLastModifiedTime(config, FileTime.fromMillis(System.currentTimeMillis()))
        }
        retireWorkspace(workspace)
        return true
    }

    private fun writeJournal(workspace: Path, root: Path, snapshot: Snapshot, plan: Plan) {
        val journal = Properties().apply {
            setProperty("format", "1")
            setProperty("root", root.toString())
            snapshot.paths.filter(plan::mayCreate).forEach { setProperty("previous:$it", "") }
            snapshot.backedUp.forEach { setProperty("backup:$it", "") }
            plan.replacedTopLevel.forEach { setProperty("replace:$it", "") }
            plan.overwrittenFiles.forEach { setProperty("write:$it", "") }
        }
        val temporary = workspace.resolve("journal.tmp")
        Files.newOutputStream(temporary).use { journal.store(it, null) }
        Files.move(temporary, workspace.resolve(JOURNAL_FILE_NAME), StandardCopyOption.ATOMIC_MOVE)
    }

    private fun pendingWorkspace(workDir: File): Path? {
        if (!workDir.exists()) return null
        return Files.newDirectoryStream(workDir.toPath(), "transaction-*").use { entries ->
            val pending = entries.filter {
                Files.isDirectory(it, LinkOption.NOFOLLOW_LINKS) &&
                    Files.isRegularFile(it.resolve(JOURNAL_FILE_NAME), LinkOption.NOFOLLOW_LINKS)
            }
            if (pending.size > 1) throw IOException("Multiple interrupted Rime updates need recovery")
            pending.singleOrNull()
        }
    }

    companion object {
        /** Name of the file that holds the installed version in the Rime directory. */
        const val VERSION_MARKER_FILE = "fuyaorime-version.txt"
        private const val DEFAULT_CUSTOM_YAML = "default.custom.yaml"
        private const val STAGING_DIR_NAME = "staging"
        private const val BACKUP_DIR_NAME = "backup"
        private const val JOURNAL_FILE_NAME = "rollback.properties"

        private fun retireWorkspace(workspace: Path) {
            // Removing the journal commits or completes rollback. Scratch cleanup can be retried later.
            Files.delete(workspace.resolve(JOURNAL_FILE_NAME))
            runCatching { deleteTree(workspace) }
                .onFailure { Timber.w(it, "Cannot remove the Rime install workspace") }
        }

        /** An external standard updater may have replaced the edition and left its old manifest behind. */
        fun readKeyboardVersion(rimeDir: File): RimeReleaseVersion? = runCatching {
            if (readLocalVersion(rimeDir) != null) null
            else KeyboardPackage.read(rimeDir)?.version?.let(RimeReleaseVersion::parse)
        }.getOrNull()

        /** The version in the marker of [rimeDir], or null when the marker is missing, unreadable or malformed. */
        fun readLocalVersion(rimeDir: File): RimeReleaseVersion? = runCatching {
            File(rimeDir, VERSION_MARKER_FILE).takeIf {
                Files.isRegularFile(it.toPath(), LinkOption.NOFOLLOW_LINKS)
            }?.readText()
                ?.let(RimeReleaseVersion::parse)
        }.getOrNull()
    }

    /** What the install changes in the Rime directory. */
    private class Plan(
        val isDiff: Boolean,
        /** Full package: top-level entries that replace the same-named entries wholesale. */
        val replacedTopLevel: List<String>,
        /** Diff package: files copied over the Rime directory. */
        val overwrittenFiles: List<String>,
        /** Diff package: paths the README lists as deleted, protected ones already left out. */
        val deletedPaths: List<String>
    ) {
        /** The paths that already exist and the install removes or overwrites. */
        fun affectedPaths(snapshot: Snapshot): Set<String> = buildSet {
            (replacedTopLevel + deletedPaths).forEach { addAll(snapshot.atOrUnder(it)) }
            overwrittenFiles.forEach { addAll(snapshot.atOrUnder(it)) }
            addAll(snapshot.atOrUnder(VERSION_MARKER_FILE))
            if (!isDiff) {
                addAll(snapshot.atOrUnder(KeyboardPackage.MANIFEST))
                addAll(snapshot.atOrUnder(WanxiangReceipt.LOCAL))
            }
            if (DEFAULT_CUSTOM_YAML in snapshot.paths) add(DEFAULT_CUSTOM_YAML)
        }

        fun mayCreate(path: String): Boolean = path == VERSION_MARKER_FILE || path == WanxiangReceipt.LOCAL ||
            replacedTopLevel.any { root -> path == root || path.startsWith("$root/") } ||
            overwrittenFiles.any { file -> path == file || file.startsWith("$path/") }
    }

    /** The paths below the Rime directory as they were before the install. */
    private class Snapshot(
        val paths: Set<String>,
        val directories: Set<String>,
        val symlinks: Set<String>,
        backedUp: List<String> = emptyList()
    ) {
        /** Backed-up paths, parents first. */
        var backedUp: List<String> = backedUp
            private set

        /** Recorded paths equal to [path] or below it. */
        fun atOrUnder(path: String): List<String> = paths.filter { it == path || it.startsWith("$path/") }

        /** Copies [affected] from [root] into [backupDir]. Protected paths are never touched, so they get no copy. */
        fun backupTo(root: Path, backupDir: Path, affected: Collection<String>) {
            // [backedUp] grows as copies complete, so a failed copy never counts as restorable
            val copied = ArrayList<String>()
            backedUp = copied
            for (relative in affected.filterNot(::isProtectedPath).sorted()) {
                val copy = backupDir.resolve(relative)
                try {
                    when (relative) {
                        in symlinks -> {
                            copy.parent?.let { Files.createDirectories(it) }
                            Files.createSymbolicLink(copy, Files.readSymbolicLink(root.resolve(relative)))
                        }
                        in directories -> Files.createDirectories(copy)
                        else -> {
                            copy.parent?.let { Files.createDirectories(it) }
                            Files.copy(root.resolve(relative), copy, StandardCopyOption.COPY_ATTRIBUTES)
                        }
                    }
                    copied += relative
                } catch (e: IOException) {
                    // an interrupted copy may have left an incomplete file behind
                    if (relative !in directories) Files.deleteIfExists(copy)
                    throw e
                }
            }
        }

        companion object {
            /** Lists everything below [root] without following symlinks, so a symlink is recorded as a leaf. */
            fun take(root: Path): Snapshot {
                val paths = sortedSetOf<String>()
                val directories = sortedSetOf<String>()
                val symlinks = sortedSetOf<String>()
                walk(root) { path, attributes ->
                    val relative = relativePath(root, path)
                    paths += relative
                    if (attributes.isDirectory) directories += relative
                    if (attributes.isSymbolicLink) symlinks += relative
                }
                return Snapshot(paths, directories, symlinks)
            }
        }
    }

    private fun apply(root: Path, staging: Path, plan: Plan, keepBaseline: Boolean) {
        // An interrupted update must not leave a version marker claiming its prior or intended version.
        if (!keepBaseline) deleteExisting(root, VERSION_MARKER_FILE)
        if (!plan.isDiff) {
            deleteExisting(root, KeyboardPackage.MANIFEST)
            deleteExisting(root, WanxiangReceipt.LOCAL)
        }
        if (plan.isDiff) {
            // every file is removed first, so the copy that follows can never go through an existing symlink
            for (path in plan.overwrittenFiles) deleteExisting(root, path)
            for (path in plan.overwrittenFiles) {
                if (path != KeyboardPackage.MANIFEST) copyTree(staging.resolve(path), root.resolve(path))
            }
            for (path in plan.deletedPaths) deleteExisting(root, path)
        } else {
            for (name in plan.replacedTopLevel) {
                deleteExisting(root, name)
                if (name != KeyboardPackage.MANIFEST) copyTree(staging.resolve(name), root.resolve(name))
            }
        }
    }

    /**
     * FuyaoRime ships defaults under user-editable names. Keep existing overrides and enabled
     * schema order. Only the package-owned smart filter follows an edition switch.
     */
    private fun preserveUserPatches(
        root: Path, staging: Path, extracted: ExtractedPackage, keyboard: Boolean
    ): Set<String> = buildSet {
        val paths = extracted.fileEntries + extracted.incrementalReadme?.deletions.orEmpty()
        for (name in paths) {
            if ('/' in name || !Files.isRegularFile(root.resolve(name), LinkOption.NOFOLLOW_LINKS)) continue
            if (name == "custom_phrase.txt" || name == "user.yaml") {
                add(name)
                continue
            }
            if (!name.endsWith(".custom.yaml")) continue
            val old = root.resolve(name)
            val incoming = staging.resolve(name)
            if (!Files.isRegularFile(incoming, LinkOption.NOFOLLOW_LINKS) ||
                Files.size(old) > 1024 * 1024 || Files.size(incoming) > 1024 * 1024) {
                add(name)
                continue
            }
            val previous = Files.readString(old)
            val next = Files.readString(incoming)
            val filter = "lua_filter@*fuyao_smart"
            if (keyboard && filter in previous) {
                val cleaned = stripSmartFilter(previous)
                if (filter in cleaned) throw InvalidPackageException("Unrecognized smart filter in a personal patch")
                Files.writeString(incoming, cleaned)
            } else if (filter !in next || filter in previous ||
                stripSmartFilter(next).trim() != previous.trim()) {
                add(name)
            }
        }
    }

    private fun stripSmartFilter(text: String): String {
        val lines = text.lines().toMutableList()
        val index = lines.indexOfFirst { it.substringBefore('#').trim() == "- lua_filter@*fuyao_smart" }
        if (index < 0) return text
        lines.removeAt(index)
        if (index > 0 && lines[index - 1].substringBefore('#').trim().removeSuffix(":").trim('"') ==
            "engine/filters/+" && lines.getOrNull(index)?.trimStart()?.startsWith("- ") != true) {
            lines.removeAt(index - 1)
        }
        return if (lines.none { it.substringBefore('#').trim().let { key -> key.isNotEmpty() && key != "patch:" } }) {
            "patch: {}\n"
        } else lines.joinToString("\n")
    }

    private fun touchDefaultCustom(root: Path) {
        // Rime notices changed configs from this file's modification time, so it moves at least a second ahead
        val custom = root.resolve(DEFAULT_CUSTOM_YAML)
        if (Files.isRegularFile(custom, LinkOption.NOFOLLOW_LINKS)) {
            val previous = Files.getLastModifiedTime(custom, LinkOption.NOFOLLOW_LINKS).toMillis()
            val time = maxOf(System.currentTimeMillis(), previous + 1000)
            Files.setLastModifiedTime(custom, FileTime.fromMillis(time))
        }
    }

    /**
     * Undoes a failed install: paths that were not there before are deleted, backed-up paths are copied back,
     * and the marker is back to its previous content, or gone when there was none.
     */
    private fun rollback(root: Path, snapshot: Snapshot, backupDir: Path, plan: Plan) {
        var firstError: IOException? = null
        fun attempt(action: () -> Unit) {
            try {
                action()
            } catch (e: IOException) {
                if (firstError == null) firstError = e
            }
        }
        walkBottomUp(
            root,
            onFile = { path ->
                val relative = relativePath(root, path)
                if (relative !in snapshot.paths && !isProtectedPath(relative) && plan.mayCreate(relative)) {
                    attempt { Files.deleteIfExists(path) }
                }
            },
            onDirectory = { path ->
                val relative = relativePath(root, path)
                if (relative in snapshot.paths || isProtectedPath(relative) || !plan.mayCreate(relative)) {
                    return@walkBottomUp
                }
                try {
                    Files.deleteIfExists(path)
                } catch (e: DirectoryNotEmptyException) {
                    // still holds content that was there before
                } catch (e: IOException) {
                    if (firstError == null) firstError = e
                }
            }
        )
        for (relative in snapshot.backedUp) {
            attempt { restore(backupDir.resolve(relative), root, relative, snapshot) }
        }
        if (VERSION_MARKER_FILE !in snapshot.backedUp) {
            attempt { Files.deleteIfExists(root.resolve(VERSION_MARKER_FILE)) }
        }
        firstError?.let { throw it }
    }

    private fun restore(backup: Path, root: Path, relative: String, snapshot: Snapshot) {
        if (!Files.exists(backup, LinkOption.NOFOLLOW_LINKS)) return
        val target = root.resolve(relative)
        when (relative) {
            in snapshot.directories -> {
                if (Files.exists(target, LinkOption.NOFOLLOW_LINKS) &&
                    !Files.isDirectory(target, LinkOption.NOFOLLOW_LINKS)
                ) {
                    deleteTree(target)
                }
                Files.createDirectories(target)
            }
            in snapshot.symlinks -> {
                deleteExisting(root, relative)
                target.parent?.let { Files.createDirectories(it) }
                Files.createSymbolicLink(target, Files.readSymbolicLink(backup))
            }
            else -> {
                deleteExisting(root, relative)
                target.parent?.let { Files.createDirectories(it) }
                Files.copy(backup, target, StandardCopyOption.COPY_ATTRIBUTES)
            }
        }
    }
}

/** The ancestors of a relative path, outermost first: `a`, `a/b` for `a/b/c`. */
private fun ancestors(path: String): List<String> {
    val result = ArrayList<String>()
    var separator = path.indexOf('/')
    while (separator >= 0) {
        result += path.substring(0, separator)
        separator = path.indexOf('/', separator + 1)
    }
    return result
}

/**
 * Whether a directory on the way to [relative] is a file or a symlink, in which case [relative] can only be
 * reached by following a link.
 */
private fun hasLeafAncestor(root: Path, relative: String): Boolean = ancestors(relative).any {
    val ancestor = root.resolve(it)
    Files.exists(ancestor, LinkOption.NOFOLLOW_LINKS) && !Files.isDirectory(ancestor, LinkOption.NOFOLLOW_LINKS)
}

/** `a/b` for the [path] `root/a/b`. */
private fun relativePath(root: Path, path: Path): String = root.relativize(path).joinToString("/")

/** Deletes [path] and, for a directory, its content. Symlinks are deleted, never followed. */
private fun deleteTree(path: Path) {
    if (!Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS)) {
        Files.deleteIfExists(path)
        return
    }
    walkBottomUp(
        path,
        onFile = { Files.deleteIfExists(it) },
        onDirectory = { Files.deleteIfExists(it) }
    )
    Files.deleteIfExists(path)
}

/**
 * Deletes the entry [relative] of the Rime directory, as a whole tree when it is a directory. Protected paths
 * inside that tree stay where they are, and nothing is reached through a symlink: when a directory on the way
 * to [relative] is a file or a symlink, the entry does not exist for the install.
 */
private fun deleteExisting(root: Path, relative: String) {
    if (isProtectedPath(relative) || hasLeafAncestor(root, relative)) return
    val target = root.resolve(relative)
    if (!Files.exists(target, LinkOption.NOFOLLOW_LINKS)) return
    if (!Files.isDirectory(target, LinkOption.NOFOLLOW_LINKS)) {
        Files.delete(target)
        return
    }
    Files.walkFileTree(target, object : SimpleFileVisitor<Path>() {
        override fun preVisitDirectory(dir: Path, attrs: BasicFileAttributes): FileVisitResult =
            if (dir == target || !isProtectedPath(relativePath(root, dir))) FileVisitResult.CONTINUE
            else FileVisitResult.SKIP_SUBTREE

        override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult {
            if (!isProtectedPath(relativePath(root, file))) Files.delete(file)
            return FileVisitResult.CONTINUE
        }

        override fun postVisitDirectory(dir: Path, exc: IOException?): FileVisitResult {
            if (exc != null) throw exc
            if (isProtectedPath(relativePath(root, dir))) return FileVisitResult.CONTINUE
            try {
                Files.delete(dir)
            } catch (e: DirectoryNotEmptyException) {
                // still holds protected entries, which were never the install's to remove
            }
            return FileVisitResult.CONTINUE
        }
    })
}

/** Copies a file, or a directory tree of plain files and directories from staging. */
private fun copyTree(source: Path, target: Path) {
    if (Files.isDirectory(source)) {
        Files.createDirectories(target)
        Files.newDirectoryStream(source).use { entries ->
            entries.forEach { copyTree(it, target.resolve(it.fileName)) }
        }
    } else {
        target.parent?.let { Files.createDirectories(it) }
        Files.copy(source, target)
    }
}

/** Lists everything below [root] without following symlinks; a symlink is passed to [visit] as a file. */
private fun walk(root: Path, visit: (Path, BasicFileAttributes) -> Unit) {
    Files.walkFileTree(root, object : SimpleFileVisitor<Path>() {
        override fun preVisitDirectory(dir: Path, attrs: BasicFileAttributes): FileVisitResult {
            if (dir != root) visit(dir, attrs)
            return FileVisitResult.CONTINUE
        }

        override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult {
            visit(file, attrs)
            return FileVisitResult.CONTINUE
        }
    })
}

/**
 * Visits the content of [root] bottom-up without following symlinks: files and symlinks through [onFile],
 * each directory after its content through [onDirectory]. [root] itself is not passed to either.
 */
private fun walkBottomUp(root: Path, onFile: (Path) -> Unit, onDirectory: (Path) -> Unit) {
    Files.walkFileTree(root, object : SimpleFileVisitor<Path>() {
        override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult {
            onFile(file)
            return FileVisitResult.CONTINUE
        }

        override fun postVisitDirectory(dir: Path, exc: IOException?): FileVisitResult {
            if (exc != null) throw exc
            if (dir != root) onDirectory(dir)
            return FileVisitResult.CONTINUE
        }
    })
}
