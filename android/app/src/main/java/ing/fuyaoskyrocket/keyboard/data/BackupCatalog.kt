// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.data

import ing.fuyaoskyrocket.keyboard.KeyboardApplication
import ing.fuyaoskyrocket.keyboard.data.BackupPart.*
import ing.fuyaoskyrocket.keyboard.data.clipboard.ClipboardManager
import ing.fuyaoskyrocket.keyboard.data.clipboard.SavedPhrases
import ing.fuyaoskyrocket.keyboard.input.voice.*
import ing.fuyaoskyrocket.keyboard.lm.HistoryImports
import ing.fuyaoskyrocket.keyboard.lm.LocalLearning
import ing.fuyaoskyrocket.keyboard.lm.KnowledgeStore
import ing.fuyaoskyrocket.keyboard.lm.KeyLearning
import ing.fuyaoskyrocket.keyboard.lm.TextModels
import ing.fuyaoskyrocket.keyboard.rime.RimeRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS

internal enum class BackupGroup(vararg members: BackupPart) {
    Appearance(Settings, Themes),
    Rime(Schemas, Dictionaries, Removed),
    Native(NativeBase, Dynamic),
    Personal(PersonalMandarin, PersonalCantonese, PersonalJapanese, PersonalEnglish, Learning, Vocabulary, Associations, Imported),
    Input(TextModel, PersonalModels, KeyCalibration),
    Voice(Speech, Npu),
    History(Clipboard, Phrases),
    Fonts(Font, Emoji);

    val parts = members.toSet()
}

internal enum class Availability { Ready, Empty, Bundled, MissingArchive, Invalid, TooLarge }

internal data class PartEstimate(
    val count: Int = 0, val bytes: Long = 0,
    val status: Availability = if (count == 0 && bytes == 0L) Availability.Empty else Availability.Ready
)

internal data class BackupCatalog(val rows: Map<BackupPart, PartEstimate>, val free: Long) {
    val available = (rows - BackupPart.restoreOnly).filterValues { it.status == Availability.Ready }.keys
    fun bytes(selected: Set<BackupPart>) = selected.sumOf { rows[it]?.bytes ?: 0L }
    // Allow for mutable snapshots plus the archive and its encrypted copy.
    fun required(selected: Set<BackupPart>) = bytes(selected) * 2 +
        bytes(selected intersect (BackupPart.rime + Settings + Themes)) + (1L shl 20)
}

internal fun <T> Set<T>.toggleGroup(parts: Set<T>): Set<T> =
    if (containsAll(parts)) this - parts else this + parts

internal class BackupSourceError(val part: BackupPart, cause: Exception) : java.io.IOException(cause)

/** Complete any legacy migration before previewing word counts. Live export rechecks the sources. */
internal class BackupSources {
    private val app = KeyboardApplication.getInstance()
    val privateDir = app.noBackupFilesDir
    val themes get() = checkNotNull(app.getExternalFilesDir(null)).resolve("theme")
    val removed = privateDir.resolve("rime-schemas/removed")
    val base = privateDir.resolve("native-base.fydict")
    val knowledge = privateDir.resolve("keyboard-knowledge")
    val models = privateDir.resolve("keyboard-lm")
    val prefs = app.dataDir.resolve("shared_prefs")
    val speech get() = VoiceRuntime.files
    val preferences = mapOf("keyboard.xml" to "${app.packageName}_preferences.xml",
        "app_theme.xml" to "app_theme.xml", "emoji.xml" to "emoji.xml",
        "picker_recently_used.xml" to "picker_recently_used.xml", "rime_update.xml" to "rime_update.xml")
    val speechAssets get() = mapOf(speech.tokens to tokenAsset, speech.vad to vadAsset, speech.cpu to cpuAsset)

    suspend fun scan(): BackupCatalog {
        val info = mutableMapOf<BackupPart, PartEstimate>()
        for (part in BackupPart.entries) {
            currentCoroutineContext().ensureActive()
            if (part in info) continue
            try {
                when (part) {
                    in BackupPart.restoreOnly -> continue
                    in BackupPart.personal -> {
                        val migrated = try {
                            HistoryImports.migrate()
                            true
                        } catch (cancel: CancellationException) {
                            throw cancel
                        } catch (_: Exception) {
                            false
                        }
                        info.putAll(LocalLearning.backupEstimates().filterKeys { it in BackupPart.personal })
                        // A broken legacy attachment must not prevent other languages from being backed up.
                        if (!migrated) info[PersonalMandarin] = PartEstimate(status = Availability.Invalid)
                    }
                    KeyCalibration -> {
                        val bytes = KeyLearning.calibrationFile().length()
                        info[part] = if (bytes > 0) PartEstimate(1, bytes) else PartEstimate()
                    }
                    Clipboard -> info[part] = ClipboardManager.backupEstimate()
                    Phrases -> info[part] = SavedPhrases.backupEstimate()
                    Dictionaries -> info[part] = dictionaryEstimate(RimeRepository.rimeDir)
                    else -> {
                        val files = PortableArchive {}
                        collect(part, files)
                        info[part] = when {
                            part == Npu && speech.universal -> PartEstimate(status = Availability.Bundled)
                            part == Npu && speech.cache.current() != null && !speech.official.exists() ->
                                PartEstimate(status = Availability.MissingArchive)
                            else -> files.estimate()
                        }
                    }
                }
            } catch (failure: Exception) {
                if (failure is CancellationException) throw failure
                val invalid = if (part in BackupPart.personal) BackupPart.personal else setOf(part)
                for (failed in invalid) info[failed] = PartEstimate(status = Availability.Invalid)
            }
        }
        return BackupCatalog(info, app.cacheDir.usableSpace)
    }

    fun collect(part: BackupPart, files: PortableArchive) {
        when (part) {
            Settings -> for ((name, actual) in preferences) {
                val file = prefs.resolve(actual)
                if (file.exists()) files.add(part, file, name)
            }
            Themes -> files.tree(part, themes)
            Schemas -> files.tree(part, RimeRepository.rimeDir, ::schemaSource)
            Removed -> files.tree(part, removed)
            NativeBase -> if (Files.exists(base.toPath(), NOFOLLOW_LINKS)) files.add(part, base)
            Dynamic -> for (file in KnowledgeStore(knowledge).files()) {
                files.add(part, file, file.relativeTo(knowledge).invariantSeparatorsPath)
            }
            TextModel -> {
                val dirs = TextModels.modelFiles(models)
                if (dirs.isNotEmpty()) files.add(part, models.resolve("active"))
                for (dir in dirs) {
                    dir.listFiles()!!.filter { modelAsset(it.name) }.forEach {
                        files.add(part, it, "${dir.name}/${it.name}")
                    }
                }
            }
            Speech, Npu -> {
                if (part == Npu) {
                    if (speech.universal || !speech.official.exists()) return
                    val asset = requireNotNull(speech.contextModel)
                    require(speech.official.length() == asset.bytes)
                    files.add(part, speech.official, asset.sha + ".tar.bz2")
                }
                for ((file, asset) in speechAssets) {
                    if (part == Npu && file == speech.cpu) continue
                    if (part == Speech && !file.exists()) continue
                    require(file.length() == asset.bytes)
                    files.add(part, file)
                }
            }
            Font -> privateDir.resolve("keyboard-fallback.font").takeIf { it.isFile }?.let { files.add(part, it) }
            Emoji -> files.tree(part, privateDir.resolve("emoji-resources")) {
                "download" !in it.split('/') && !it.endsWith(".tmp")
            }
            else -> error("Needs a store snapshot")
        }
    }
}

/** A native-only installation has no Rime directory. Never create one just to count words. */
internal fun dictionaryEstimate(root: File): PartEstimate {
    if (Files.notExists(root.toPath(), NOFOLLOW_LINKS)) return PartEstimate()
    require(Files.isDirectory(root.toPath(), NOFOLLOW_LINKS))
    val databases = checkNotNull(root.listFiles()).filter { it.name.endsWith(".userdb") }
    return PartEstimate(databases.size, databases.sumOf { directory ->
        require(Files.isDirectory(directory.toPath(), NOFOLLOW_LINKS))
        checkNotNull(directory.listFiles()).sumOf { file ->
            if (Files.isRegularFile(file.toPath(), NOFOLLOW_LINKS)) file.length() else 0L
        }
    })
}

internal fun schemaSource(path: String): Boolean {
    if (path.substringBefore('/') in setOf("installation.yaml", "build", "sync", "userdb")) return false
    return path.split('/').none { it.endsWith(".userdb") || it.endsWith(".userdb.txt") }
}

internal fun modelAsset(name: String) = name in setOf("manifest.json", "vocabulary.json", "model.onnx",
    "model.int8.onnx", "model.cpu.onnx", "model.gpu.fp16", "model.npu.int8", "joint.onnx",
    "terms.zip", "future.onnx", "costs.json", "syllables.json", "paths.tsv", "search.bin", "overlay") ||
    name.matches(Regex("terms-[a-f0-9]{64}\\.zip"))
