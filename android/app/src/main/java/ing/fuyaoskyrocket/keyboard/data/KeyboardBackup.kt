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
import ing.fuyaoskyrocket.keyboard.nativeime.Dictionary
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
    private val source = BackupSources()
    private val archive = PortableArchive(report)

    private suspend fun stable(selected: Set<BackupPart>, action: suspend () -> Unit) {
        suspend fun clipboard() {
            if (Clipboard in selected) ClipboardManager.withStableHistory(action) else action()
        }
        suspend fun phrases() {
            if (Phrases in selected) SavedPhrases.stable { clipboard() } else clipboard()
        }
        suspend fun models() {
            if (TextModel in selected || Dynamic in selected) TextModels.stableFiles { phrases() } else phrases()
        }
        if (Speech in selected || Npu in selected) VoiceRuntime.stableFiles { models() } else models()
    }

    private fun protect(part: BackupPart, bytes: ByteArray, name: String = "data") {
        try {
            require(bytes.size in 1..BackupProtection.MAX_LEARNING)
            val payload = work.resolve("${part.name}-$name.bin")
            payload.outputStream().use { protection.encrypt(bytes.inputStream(), bytes.size, it, purpose(part, name)) }
            archive.add(part, payload, name)
            report(TransferProgress(TransferProgress.Stage.Scan, category = part))
        } finally {
            bytes.fill(0)
        }
    }

    private fun purpose(part: BackupPart, name: String) = if (name == "data") part.name else "${part.name}/$name"

    private fun rowFiles(part: BackupPart): List<String> {
        val files = part.directory(work).list()!!.toSet()
        require(files.isNotEmpty())
        if (files == setOf("data")) return listOf("data")
        return List(files.size) { "rows-$it" }.also { require(it.toSet() == files) }
    }

    private fun <T> readPrivate(part: BackupPart, name: String = "data", decode: (ByteArray) -> T): T {
        val file = part.directory(work).resolve(name)
        require(file.length() in 1..BackupProtection.MAX_ATTACHMENT.toLong())
        val sink = object : ByteArrayOutputStream(file.length().toInt()) {
            fun wipe() = buf.fill(0)
        }
        try {
            protection.decrypt(file, sink, purpose(part, name), BackupProtection.MAX_LEARNING)
            val bytes = sink.toByteArray()
            return try { decode(bytes) } finally { bytes.fill(0) }
        } finally {
            sink.wipe()
        }
    }

    suspend fun export(destination: File, selected: Set<BackupPart>, idleOnly: Boolean = false,
                       includeHistory: Boolean = true): BackupManifest =
        checkNotNull(exportSnapshot(destination, selected, idleOnly, includeHistory, null))

    /** Pin the same files used for the archive before testing for an unchanged scheduled run. */
    suspend fun exportSnapshot(destination: File, selected: Set<BackupPart>, idleOnly: Boolean,
                               includeHistory: Boolean, unchanged: (suspend (String) -> Boolean)?): BackupManifest? = with(source) {
        require(selected.none { it in BackupPart.restoreOnly })
        val snapshot = work.resolve("snapshot")
        suspend fun collect(part: BackupPart, action: suspend () -> Unit) {
            report(TransferProgress(TransferProgress.Stage.Scan, category = part))
            try {
                action()
            } catch (failure: Exception) {
                if (failure is kotlinx.coroutines.CancellationException || failure is BackupSpace) throw failure
                throw BackupSourceError(part, failure)
            }
        }

        if (PersonalMandarin in selected) collect(PersonalMandarin) { HistoryImports.migrate() }

        suspend fun snapshotRime(sync: File?) {
            for (part in selected intersect BackupPart.rime) collect(part) {
                if (part == Dictionaries) {
                    for (file in RimeSyncArchive.localSnapshots(RimeRepository.rimeDir, checkNotNull(sync))) {
                        RimeSyncArchive.validateLocalSnapshot(file)
                        archive.add(part, file)
                    }
                } else source.collect(part, archive)
                archive.snapshot(snapshot, setOf(part))
            }
        }
        if (Dictionaries in selected) RimeRepository.portableSnapshot(idleOnly, ::snapshotRime)
        else if (selected.any { it in BackupPart.rime }) RimeRepository.configurationSnapshot { snapshotRime(null) }
        val personal = selected intersect BackupPart.personal
        for (part in selected - BackupPart.rime - personal) collect(part) {
            when (part) {
                KeyCalibration -> KeyLearning.snapshot()?.let { protect(part, it) }
                Clipboard, Phrases -> PrivateRows { name, bytes -> protect(part, bytes, name) }.use { output ->
                    if (part == Clipboard) ClipboardManager.backupRows { output.append(Json.encodeToString(it)) }
                    else SavedPhrases.snapshot().forEach { output.append(Json.encodeToString(it)) }
                    output.finish()
                }
                else -> {
                    stable(setOf(part)) {
                        source.collect(part, archive)
                        archive.snapshot(snapshot, setOf(part), immutable = part !in setOf(Themes, Settings))
                    }
                    val dir = part.directory(snapshot)
                    if (part == TextModel) TextModels.modelFiles(dir).forEach { ModelPackage.read(it) }
                    if (part == NativeBase && dir.exists()) Dictionary.open(dir.resolve(base.name), validate = true)
                    if (part == Dynamic && dir.exists()) KnowledgeStore(dir).checkArchive()
                    if (part == Speech || part == Npu) {
                        for ((file, asset) in speechAssets) {
                            val copy = dir.resolve(file.name)
                            if (copy.exists()) copy.verify(asset.bytes, asset.sha)
                        }
                        if (part == Npu && dir.exists()) {
                            val asset = requireNotNull(speech.contextModel)
                            dir.resolve(asset.sha + ".tar.bz2").verify(asset.bytes, asset.sha)
                        }
                    }
                }
            }
        }
        val payloads = mutableMapOf<BackupPart, PersonalBackup>()
        if (personal.isNotEmpty()) {
            val data = LocalLearning.withSnapshot(vocabulary = personal.any { it in BackupPart.languages }) { it }
            for (part in personal) collect(part) {
                if (part == PersonalModels) {
                    if (data.versions.isNotEmpty()) {
                        val models = if (includeHistory) data else data.copy(versions = data.versions.take(1))
                        payloads[part] = LocalLearning.modelEvidence(models)
                    }
                } else {
                    val packet = data.selectLanguages(setOf(BackupPart.languages.getValue(part)))
                    if (packet.terms.isNotEmpty() || packet.ledger != Ledger()) payloads[part] = packet
                }
            }
        }
        if (unchanged != null && unchanged(backupFingerprint(selected, snapshot, payloads))) {
            snapshot.deleteRecursively()
            return@with null
        }
        for ((part, data) in payloads) collect(part) {
            val file = work.resolve("${part.name}-data.bin")
            data.protectTo(file,protection,part.name)
            archive.add(part,file,"data")
        }
        val manifest = archive.manifest(selected, "${BuildConfig.MARKETING_VERSION} (${BuildConfig.VERSION_NAME})",
            Npu in selected && speech.universal)
        if (manifest.sizes.isNotEmpty()) archive.write(destination, manifest, protection)
        snapshot.deleteRecursively()
        manifest
    }

    fun incompatible(inventory: PortableArchive.Inventory): Set<BackupPart> = with(source) {
        val manifest = inventory.manifest
        if (Npu in manifest.sizes && (speech.issue != null || speech.universal ||
            !inventory.contains(Npu, "${speech.contextModel?.sha}.tar.bz2"))) setOf(Npu) else emptySet()
    }

    suspend fun acceptsCalibration(): Boolean {
        val data = readPrivate(KeyCalibration) { it.copyOf() }
        return try { KeyLearning.validate(data) } finally { data.fill(0) }
    }

    suspend fun restore(selected: Set<BackupPart>): Boolean {
        ModelPolicy.restoring = true
        try {
            return restoreLocked(selected)
        } finally {
            try {
                if (KeyCalibration in selected) KeyLearning.reloaded()
            } finally {
                ModelPolicy.restoring = false
            }
        }
    }

    private suspend fun restoreLocked(selected: Set<BackupPart>): Boolean = with(source) {
        var complete = true
        stable(selected) {
            report(TransferProgress(TransferProgress.Stage.Restore))
            val tx = RestoreTransaction(privateDir)
            if (KeyCalibration in selected) {
                val encoded = readPrivate(KeyCalibration) { it.copyOf() }
                try {
                    require(KeyLearning.validate(encoded))
                    val sealed = work.resolve("calibration.bin").apply { writeBytes(encoded) }
                    tx.put(KeyLearning.calibrationFile(), sealed)
                } finally { encoded.fill(0) }
            }
            if (NativeBase in selected) {
                val staged = NativeBase.directory(work).resolve(base.name)
                require(staged.parentFile!!.listFiles()!!.single() == staged)
                Dictionary.open(staged, validate = true)
                tx.put(base, staged)
            }
            if (Dynamic in selected) {
                val staged = Dynamic.directory(work)
                KnowledgeStore(staged).checkArchive(KnowledgeStore(knowledge))
                tx.put(knowledge, staged)
            }
            // Validate the entire legacy attachment before changing any files or native records.
            // Its frequencies join the same database commit as the selected language packets.
            val imported = if (Imported in selected) readPrivate(Imported) { ImportedHistory.decode(it) } else null
            val personal = (selected intersect (BackupPart.personal + BackupPart.legacy)).associateWith { part ->
                readPacket(part.directory(work).resolve("data"), protection, part.name).also { checkPersonalPart(part, it) }
            }
            val words = (selected intersect BackupPart.languages.keys).map(personal::getValue)
                .reduceOrNull { a, b -> a.combine(b, b, null) }
            require(words == null || selected.none { it in BackupPart.legacy })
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
                val phrases = linkedSetOf<String>()
                if (target.isFile) phrases.addAll(Json.decodeFromString<List<String>>(target.readText()))
                for (name in rowFiles(Phrases)) {
                    val incoming = readPrivate(Phrases, name) { Json.decodeFromString<List<String>>(it.decodeToString()) }
                    require(incoming.none { it.isBlank() })
                    phrases.addAll(incoming)
                }
                val merged = work.resolve("merged.json")
                merged.bufferedWriter().use { out ->
                    out.write("[")
                    phrases.forEachIndexed { index, phrase ->
                        if (index > 0) out.write(",")
                        out.write(Json.encodeToString(phrase))
                    }
                    out.write("]")
                }
                tx.put(target, merged)
            }
            if (Clipboard in selected) {
                val database = work.resolve(CLIPBOARD_DB)
                ClipboardManager.stageHistory(database) { dao ->
                    for (name in rowFiles(Clipboard)) {
                        val rows = readPrivate(Clipboard, name) { Json.decodeFromString<List<ClipboardEntry>>(it.decodeToString()) }
                        require(rows.isNotEmpty() && rows.none { it.deleted || it.id <= 0 })
                        dao.insertRows(rows)
                    }
                }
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
                if (deploy) {
                    RimeDaemon.deployRestoredData(snapshots)
                    if (snapshots.isEmpty()) HistoryRefresh.invalidateSnapshot()
                }
                if (personal.isNotEmpty() || imported != null) complete = LocalLearning.restoreParts(
                    words ?: personal[Learning], words ?: personal[Vocabulary], personal[PersonalModels], id,
                    personal[Associations], imported = imported)
            }
            if (Clipboard in selected) ClipboardManager.replaceHistory(::publish) else publish()
        }
        complete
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

    private suspend fun prepareSpeech(tx: RestoreTransaction, selected: Set<BackupPart>) = with(source) {
        val staged = work.resolve("speech-ready").apply { mkdir() }
        for ((target, asset) in speechAssets) {
            val incoming = listOf(Speech, Npu).filter { it in selected }.map { it.directory(work).resolve(target.name) }
                .firstOrNull { it.exists() } ?: continue
            incoming.verify(asset.bytes, asset.sha)
            tx.put(target, incoming)
        }
        if (Npu !in selected) return@with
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
}

/** Reject misplaced records before entering a restore transaction, including deletion-only payloads. */
internal fun checkPersonalPart(part: BackupPart, data: PersonalBackup) {
    val language = BackupPart.languages[part]
    if (language != null) {
        require(data.format == 3 && data.selectLanguages(setOf(language)) == data)
        return
    }
    require(data.format == 2 || part == PersonalModels && data.format == 3)
    require(part == Vocabulary || part == Associations || data.terms.isEmpty())
    if (part == Associations) require(data.associations() == data)
    require(part == PersonalModels || data.versions.isEmpty())
    if (part == Vocabulary) require(data.ledger.receipts.isEmpty())
}
