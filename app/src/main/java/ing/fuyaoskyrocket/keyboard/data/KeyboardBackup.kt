// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.data

import ing.fuyaoskyrocket.keyboard.KeyboardApplication
import ing.fuyaoskyrocket.keyboard.daemon.RimeDaemon
import ing.fuyaoskyrocket.keyboard.data.BackupPart.*
import ing.fuyaoskyrocket.keyboard.data.clipboard.ClipboardManager
import ing.fuyaoskyrocket.keyboard.data.clipboard.SavedPhrases
import ing.fuyaoskyrocket.keyboard.data.clipboard.db.ClipboardEntry
import ing.fuyaoskyrocket.keyboard.data.emoji.EmojiResource
import ing.fuyaoskyrocket.keyboard.data.emoji.EmojiStore
import ing.fuyaoskyrocket.keyboard.data.theme.ThemeFilesManager
import ing.fuyaoskyrocket.keyboard.input.KeyboardFallback
import ing.fuyaoskyrocket.keyboard.input.voice.*
import ing.fuyaoskyrocket.keyboard.lm.*
import ing.fuyaoskyrocket.keyboard.rime.RimeRepository
import ing.fuyaoskyrocket.keyboard.rime.backup.BackupProtection
import ing.fuyaoskyrocket.keyboard.rime.backup.RimeSyncArchive
import ing.fuyaoskyrocket.keyboard.BuildConfig
import kotlinx.serialization.json.Json
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files

internal class KeyboardBackup(
    private val work: File, private val protection: BackupProtection,
    private val report: (TransferProgress) -> Unit
) {
    private val app = KeyboardApplication.getInstance()
    private val privateDir = app.noBackupFilesDir
    private val themes get() = checkNotNull(app.getExternalFilesDir(null)).resolve("theme")
    private val removed = privateDir.resolve("rime-schemas/removed")
    private val models = privateDir.resolve("keyboard-lm")
    private val prefs = app.dataDir.resolve("shared_prefs")
    private val speech get() = VoiceRuntime.files
    private val preferences = mapOf("keyboard.xml" to "${app.packageName}_preferences.xml",
        "app_theme.xml" to "app_theme.xml", "emoji.xml" to "emoji.xml",
        "picker_recently_used.xml" to "picker_recently_used.xml", "rime_update.xml" to "rime_update.xml")
    private val speechAssets get() = mapOf(speech.tokens to tokenAsset, speech.vad to vadAsset, speech.cpu to cpuAsset)
    private val archive = PortableArchive(report)

    private suspend fun stable(selected: Set<BackupPart>, action: suspend () -> Unit) {
        suspend fun clipboard() {
            if (Clipboard in selected) ClipboardManager.withStableHistory(action) else action()
        }
        suspend fun phrases() {
            if (Phrases in selected) SavedPhrases.stable { clipboard() } else clipboard()
        }
        suspend fun models() {
            if (TextModel in selected) TextModels.stableFiles { phrases() } else phrases()
        }
        if (Speech in selected || Npu in selected) VoiceRuntime.stableFiles { models() } else models()
    }

    private fun protect(part: BackupPart, bytes: ByteArray) {
        try {
            require(bytes.size in 1..BackupProtection.MAX_LEARNING)
            val payload = work.resolve(part.name + ".bin")
            payload.outputStream().use { protection.encrypt(bytes.inputStream(), bytes.size, it, part.name) }
            archive.add(part, payload, "data")
        } finally {
            bytes.fill(0)
        }
    }

    private fun <T> readPrivate(part: BackupPart, decode: (ByteArray) -> T): T {
        val file = part.directory(work).resolve("data")
        require(file.length() in 1..BackupProtection.MAX_ATTACHMENT.toLong())
        val sink = object : ByteArrayOutputStream(file.length().toInt()) {
            fun wipe() = buf.fill(0)
        }
        try {
            protection.decrypt(file, sink, part.name, BackupProtection.MAX_LEARNING)
            val bytes = sink.toByteArray()
            return try { decode(bytes) } finally { bytes.fill(0) }
        } finally {
            sink.wipe()
        }
    }

    suspend fun export(destination: File, selected: Set<BackupPart>): BackupManifest {
        val snapshot = work.resolve("snapshot")
        if (selected.any { it in BackupPart.rime }) RimeRepository.portableSnapshot { sync ->
            report(TransferProgress(TransferProgress.Stage.Scan))
            if (Schemas in selected) archive.tree(Schemas, RimeRepository.rimeDir, ::schemaSource)
            if (Removed in selected) archive.tree(Removed, removed)
            if (Dictionaries in selected) {
                val snapshots = sync.listFiles().orEmpty().filter { it.name.endsWith(".userdb.txt") }
                snapshots.forEach {
                    RimeSyncArchive.validateLocalSnapshot(it)
                    archive.add(Dictionaries, it)
                }
                val databases = RimeRepository.rimeDir.listFiles().orEmpty().filter { it.name.endsWith(".userdb") }
                check(databases.all { db -> snapshots.any { it.name == db.name + ".txt" } })
            }
            archive.snapshot(snapshot, BackupPart.rime)
        }
        report(TransferProgress(TransferProgress.Stage.Scan))
        stable(selected) {
            if (Settings in selected) for ((name, actual) in preferences) {
                val file = prefs.resolve(actual)
                if (file.exists()) archive.add(Settings, file, name)
            }
            if (Themes in selected) archive.tree(Themes, themes)
            if (Clipboard in selected) {
                val rows = ClipboardManager.backupRows()
                if (rows.isNotEmpty()) protect(Clipboard, Json.encodeToString(rows).encodeToByteArray())
            }
            if (Phrases in selected) {
                val file = privateDir.resolve("phrases.json")
                if (file.isFile) {
                    require(file.length() in 1..BackupProtection.MAX_LEARNING.toLong())
                    protect(Phrases, file.readBytes())
                }
            }
            if (TextModel in selected) {
                val dirs = TextModels.modelFiles(models)
                if (dirs.isNotEmpty()) {
                    archive.add(TextModel, models.resolve("active"))
                    for (dir in dirs) {
                        ModelPackage.read(dir)
                        dir.listFiles()!!.filter { modelAsset(it.name) }.forEach {
                            archive.add(TextModel, it, "${dir.name}/${it.name}")
                        }
                    }
                }
            }
            if (selected.any { it in BackupPart.personal }) LocalLearning.withSnapshot { data ->
                if (Learning in selected && data.ledger != Ledger())
                    protect(Learning, data.copy(terms = emptyMap(), versions = emptyList()).encode())
                if (Vocabulary in selected && (data.terms.isNotEmpty() || data.ledger.preferences != Preferences()))
                    protect(Vocabulary, data.copy(ledger = Ledger(data.ledger.preferences.copy(legacy = emptyMap())),
                        versions = emptyList()).encode())
                if (PersonalModels in selected && data.versions.isNotEmpty())
                    protect(PersonalModels, LocalLearning.modelEvidence(data).encode())
            }
            if (Speech in selected || Npu in selected) {
                val transferNpu = Npu in selected && !speech.universal && speech.official.exists()
                for ((file, asset) in speechAssets) {
                    if (!file.exists()) continue
                    if (Speech in selected || transferNpu && file != speech.cpu) file.verify(asset.bytes, asset.sha)
                    if (Speech in selected) archive.add(Speech, file)
                    if (transferNpu && file != speech.cpu) archive.add(Npu, file)
                }
                if (transferNpu) {
                    check(speech.tokens.isFile && speech.vad.isFile)
                    val asset = requireNotNull(speech.contextModel)
                    speech.official.verify(asset.bytes, asset.sha)
                    archive.add(Npu, speech.official, asset.sha + ".tar.bz2")
                }
            }
            if (Font in selected) privateDir.resolve("keyboard-fallback.font").takeIf { it.isFile }?.let {
                archive.add(Font, it)
            }
            if (Emoji in selected) archive.tree(Emoji, privateDir.resolve("emoji-resources")) {
                "download" !in it.split('/') && !it.endsWith(".tmp")
            }
            archive.snapshot(snapshot, setOf(TextModel, Speech, Npu, Font, Emoji), immutable = true)
            archive.snapshot(snapshot, setOf(Settings, Themes))
        }
        val manifest = archive.manifest(selected, "${BuildConfig.MARKETING_VERSION} (${BuildConfig.VERSION_NAME})", Npu in selected && speech.universal)
        if (manifest.sizes.isNotEmpty()) archive.write(destination, manifest, protection)
        snapshot.deleteRecursively()
        return manifest
    }

    fun incompatible(inventory: PortableArchive.Inventory): Set<BackupPart> {
        val manifest = inventory.manifest
        return if (Npu in manifest.sizes && (speech.issue != null || speech.universal ||
            !inventory.contains(Npu, "${speech.contextModel?.sha}.tar.bz2"))) setOf(Npu) else emptySet()
    }

    suspend fun restore(selected: Set<BackupPart>): Boolean {
        var complete = true
        stable(selected) {
            report(TransferProgress(TransferProgress.Stage.Restore))
            val tx = RestoreTransaction(privateDir)
            val personal = (selected intersect BackupPart.personal).associateWith { part ->
                readPrivate(part, PersonalBackup::decode).also {
                    require(it.format == 2 && it.language == "zh-Hans")
                    require(part == Vocabulary || it.terms.isEmpty())
                    require(part == PersonalModels || it.versions.isEmpty())
                    if (part == Vocabulary) require(it.ledger.receipts.isEmpty())
                }
            }
            if (Settings in selected) for (file in Settings.directory(work).listFiles()!!) {
                val target = prefs.resolve(preferences.getValue(file.name))
                require(file.length() in 1..(16L shl 20))
                tx.put(target, file)
                tx.put(target.resolveSibling(target.name + ".bak"), null)
            }
            if (Themes in selected) for (file in Themes.directory(work).listFiles()!!) {
                require(file.isFile)
                if (file.extension == "json") ThemeFilesManager.rebase(file, themes)
                tx.put(themes.resolve(file.name), file)
            }
            if (Phrases in selected) {
                val target = privateDir.resolve("phrases.json")
                val incoming = readPrivate(Phrases) { Json.decodeFromString<List<String>>(it.decodeToString()) }
                require(incoming.none { it.isBlank() })
                val current = if (target.isFile) Json.decodeFromString<List<String>>(target.readText()) else emptyList()
                val merged = work.resolve("merged.json")
                merged.writeText(Json.encodeToString((current + incoming).distinct()))
                tx.put(target, merged)
            }
            if (Clipboard in selected) {
                val rows = readPrivate(Clipboard) { Json.decodeFromString<List<ClipboardEntry>>(it.decodeToString()) }
                require(rows.none { it.deleted || it.id <= 0 })
                val database = work.resolve(CLIPBOARD_DB)
                ClipboardManager.stageHistory(database, rows)
                val target = app.getDatabasePath(CLIPBOARD_DB)
                tx.put(target, database)
                for (suffix in listOf("-wal", "-shm", "-journal")) tx.put(target.resolveSibling(target.name + suffix), null)
            }
            if (Font in selected) {
                val font = Font.directory(work).resolve("keyboard-fallback.font")
                KeyboardFallback.open(font)
                tx.put(privateDir.resolve(font.name), font)
            }
            if (Emoji in selected) {
                val root = work.resolve("emoji-stage").also { check(it.mkdir()) }
                val resources = root.resolve("emoji-resources")
                Files.move(Emoji.directory(work).toPath(), resources.toPath())
                for (folder in resources.listFiles()!!) {
                    val source = EmojiResource.entries.single { it.id == folder.name }
                    check(requireNotNull(EmojiStore(root, source).installed()).verified())
                    tx.put(privateDir.resolve("emoji-resources/${source.id}"), folder)
                }
            }
            if (TextModel in selected) {
                val staged = TextModel.directory(work)
                for (folder in staged.listFiles()!!.filter { it.isDirectory })
                    require(folder.listFiles()!!.all { modelAsset(it.name) })
                TextModels.checkRestore(staged)
                tx.put(models, staged)
            }
            if (Speech in selected || Npu in selected) prepareSpeech(tx, selected)
            if (Removed in selected) {
                val folder = Removed.directory(work)
                require(folder.listFiles()!!.all { it.isFile && it.name.endsWith(".schema.yaml") })
                tx.put(removed, folder)
            }
            val deploy = Schemas in selected || Dictionaries in selected
            val snapshots = if (Dictionaries in selected) Dictionaries.directory(work).listFiles()!!.toList() else emptyList()
            snapshots.forEach { RimeSyncArchive.validateLocalSnapshot(it) }
            if (deploy) prepareRime(tx, Schemas in selected)
            fun publish() = tx.apply(LocalLearning::committed) { id ->
                if (deploy) RimeDaemon.deployRestoredData(snapshots)
                if (personal.isNotEmpty()) complete = LocalLearning.restoreParts(
                    personal[Learning], personal[Vocabulary], personal[PersonalModels], id)
            }
            if (Clipboard in selected) ClipboardManager.replaceHistory(::publish) else publish()
        }
        return complete
    }

    private fun prepareRime(tx: RestoreTransaction, schemas: Boolean) {
        val target = RimeRepository.rimeDir
        val staged = if (schemas) Schemas.directory(work) else work.resolve("rime").apply { mkdir() }
        require(staged.walkTopDown().drop(1).all { schemaSource(it.relativeTo(staged).invariantSeparatorsPath) })
        // Keep the target device identity and its live user databases for native merge.
        target.walkTopDown().onEnter { it != target.resolve("build") }.onFail { _, error -> throw error }.forEach {
            require(!Files.isSymbolicLink(it.toPath()))
            if (it.isFile) {
                val path = it.relativeTo(target).invariantSeparatorsPath
                if (!schemas || !schemaSource(path)) it.copyTo(staged.resolve(path))
            }
        }
        check(ing.fuyaoskyrocket.keyboard.rime.RimeFiles(staged).hasSchemaSource())
        tx.put(target, staged)
    }

    private suspend fun prepareSpeech(tx: RestoreTransaction, selected: Set<BackupPart>) {
        val staged = work.resolve("speech-ready").apply { mkdir() }
        for ((target, asset) in speechAssets) {
            val incoming = listOf(Speech, Npu).filter { it in selected }.map { it.directory(work).resolve(target.name) }
                .firstOrNull { it.exists() } ?: continue
            incoming.verify(asset.bytes, asset.sha)
            tx.put(target, incoming)
        }
        if (Npu !in selected) return
        val asset = requireNotNull(speech.contextModel)
        val archive = Npu.directory(work).resolve(asset.sha + ".tar.bz2")
        val tokens = listOf(Speech, Npu).filter { it in selected }.map { it.directory(work).resolve("tokens.txt") }
            .firstOrNull { it.isFile } ?: speech.tokens
        tokens.verify(tokenAsset.bytes, tokenAsset.sha)
        VoiceRuntime.prepareRestore(staged, tokens, archive)
        tx.put(speech.official, archive)
        for (file in staged.listFiles()!!) tx.put(speech.root.resolve(file.name), file)
        tx.put(speech.root.resolve("htp-failed"), null)
    }

    private fun schemaSource(path: String): Boolean {
        val first = path.substringBefore('/')
        return first !in setOf("installation.yaml", "build", "sync", "userdb") && !first.endsWith(".userdb") &&
            !first.endsWith(".userdb.txt")
    }

    private fun modelAsset(name: String) = name in setOf("manifest.json", "vocabulary.json", "model.onnx",
        "model.int8.onnx", "model.cpu.onnx", "model.gpu.fp16", "model.npu.int8", "joint.onnx",
        "terms.zip", "future.onnx", "costs.json", "syllables.json", "overlay") ||
        name.matches(Regex("terms-[a-f0-9]{64}\\.zip"))
}
