/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 FuyaoKeyboard Contributors
 */

package ing.fuyaoskyrocket.keyboard.rime.update

import android.content.Context
import android.content.SharedPreferences
import android.net.Uri
import androidx.core.content.edit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import ing.fuyaoskyrocket.keyboard.rime.RimeRepository
import ing.fuyaoskyrocket.keyboard.utils.appContext
import ing.fuyaoskyrocket.keyboard.utils.queryFileName
import timber.log.Timber
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicBoolean

/**
 * The one [RimeUpdateManager] of the process, and where it keeps what it needs: the sources
 * added by the user, the proxy prefix and the installed version of each source.
 */
object RimeUpdateService {

    private const val PREFERENCES_NAME = "rime_update"
    private const val KEY_GENERIC_SOURCES = "generic_sources"
    private const val KEY_PROXY_PREFIX = "proxy_prefix"
    private const val KEY_INSTALLED_SOURCE = "installed_source"
    private const val KEY_INSTALLED_VERSION = "installed_version"
    private const val KEY_SOURCES = "sources"

    private val json = Json { ignoreUnknownKeys = true }
    private val sourcesFormat = ListSerializer(ReleaseSourceConfig.serializer())
    private val unsafeName = Regex("[^A-Za-z0-9._-]")
    private val startupRecoveryStarted = AtomicBoolean(false)

    private val workRoot: File
        get() = File(appContext.filesDir, "rime-update")

    val preferences: SharedPreferences by lazy {
        appContext.getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE)
    }

    /** Lives as long as the process, so an update outlives the screen that started it. */
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    val manager: RimeUpdateManager by lazy {
        RimeUpdateManager(
            scope = scope,
            rimeDir = RimeRepository.rimeDir,
            workRoot = workRoot,
            localVersions = localVersions,
            withDeployment = RimeRepository::withUpdateDeployment
        )
    }

    /** Only one source occupies the shared configuration directory. */
    private val localVersions = object : LocalVersionStore {
        override fun get(sourceId: String): RimeReleaseVersion? = storedVersion(sourceId)

        override fun set(sourceId: String, version: RimeReleaseVersion) {
            val saved = preferences.edit().putString(KEY_INSTALLED_SOURCE, sourceId)
                .putString(KEY_INSTALLED_VERSION, version.toString()).commit()
            if (!saved) throw IOException("Cannot record the installed Rime source")
        }

        override fun invalidate() {
            val cleared = preferences.edit().remove(KEY_INSTALLED_SOURCE).remove(KEY_INSTALLED_VERSION).commit()
            if (!cleared) throw IOException("Cannot clear the installed Rime source")
        }
    }

    /** Called on the Rime thread before it opens an unlocked user's external files. */
    fun recoverInterruptedUpdate(dataRoot: File): Boolean {
        if (!startupRecoveryStarted.compareAndSet(false, true)) return false
        return try {
            RimeConfigInstaller().recover(File(dataRoot, "data/rime"), File(workRoot, RIME_INSTALL_WORK_DIR)) {
                localVersions.invalidate()
            }.also {
                if (it) {
                    manager.clearRecoveryFailure()
                    Timber.i("Restored Rime files after an interrupted update")
                }
            }
        } catch (error: Exception) {
            startupRecoveryStarted.set(false)
            Timber.e(error, "Rime update recovery failed; the backup was retained")
            manager.reportRecoveryFailure(error)
            throw error
        }
    }

    val installedSourceId: String? get() = preferences.getString(KEY_INSTALLED_SOURCE, null)

    fun sourceConfigs(): List<ReleaseSourceConfig> {
        val migrated = preferences.contains(KEY_SOURCES)
        val stored = preferences.getString(if (migrated) KEY_SOURCES else KEY_GENERIC_SOURCES, null)
        val configs = if (stored == null) emptyList() else runCatching {
            json.decodeFromString(sourcesFormat, stored)
        }.onFailure { Timber.w(it, "The stored Rime update sources cannot be read") }.getOrDefault(emptyList())
        // Preserve a previously installed source, without populating a fresh installation.
        if (!migrated && installedSourceId == FuyaoRimeReleaseSource.ID && configs.none { it.isFuyao }) {
            val name = ReleaseSourceConfig.FUYAO_REPOSITORY
            return listOf(ReleaseSourceConfig("", name.substringBefore('/'), name.substringAfter('/'), "")) + configs
        }
        return configs
    }

    fun saveSources(configs: List<ReleaseSourceConfig>) {
        preferences.edit {
            putString(KEY_SOURCES, json.encodeToString(sourcesFormat, configs))
            remove(KEY_GENERIC_SOURCES)
        }
    }

    /** The stored proxy prefix without trailing slashes, or null when there is none. */
    fun proxyPrefix(): String? =
        preferences.getString(KEY_PROXY_PREFIX, null)?.takeIf { it.isNotBlank() }

    /**
     * Stores [prefix] without the spaces around it and its trailing slashes; blank removes it.
     * @throws IllegalArgumentException when [prefix] is not blank and not a valid prefix
     */
    fun setProxyPrefix(prefix: String) {
        val trimmed = prefix.trim()
        preferences.edit {
            if (trimmed.isEmpty()) remove(KEY_PROXY_PREFIX)
            else putString(KEY_PROXY_PREFIX, normalizeProxyPrefix(trimmed))
        }
    }

    /**
     * Reports the recorded installed version; FuyaoRime uses its on-disk marker.
     */
    suspend fun localVersion(id: String): RimeReleaseVersion? = withContext(Dispatchers.IO) {
        when (id) {
            FuyaoRimeReleaseSource.ID -> RimeConfigInstaller.readLocalVersion(RimeRepository.rimeDir)
            FuyaoRimeReleaseSource.KEYBOARD_ID -> RimeConfigInstaller.readKeyboardVersion(RimeRepository.rimeDir)
            else -> storedVersion(id)
        }
    }

    suspend fun wanxiangStatus(): WanxiangStatus {
        val dir = RimeRepository.rimeDir
        return try {
            withContext(Dispatchers.IO) {
                val receipt = WanxiangReceipt.read(dir) ?: return@withContext WanxiangStatus()
                receipt.status(dir, RimeRepository.activeSchemaId(), installedSourceId == LocalPackageSource.ID)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Timber.w(e, "Wanxiang deployment status is unavailable")
            WanxiangStatus()
        }
    }

    fun setWanxiang(enabled: Boolean, modelZip: Uri? = null, onSuccess: () -> Unit = {}): Job {
        val repository = ReleaseSourceConfig.FUYAO_REPOSITORY
        val source = FuyaoRimeReleaseSource(repository.substringBefore('/'), repository.substringAfter('/'),
            proxyPrefix(), keyboardEdition = true)
        val import: (suspend (File) -> File)? = if (modelZip == null) null else { dir ->
            withContext(Dispatchers.IO) { copyZip(modelZip, dir) }
        }
        return manager.setWanxiang(enabled, source, import, onSuccess)
    }

    fun reinstallFull(source: RimeConfigSource, useWanxiang: Boolean = true, onSuccess: () -> Unit = {}): Job =
        manager.update(source, forceFull = true, useWanxiang = useWanxiang, onSuccess = onSuccess)

    fun importZip(
        uri: Uri, useWanxiang: Boolean = true, modelZip: Uri? = null, onSuccess: () -> Unit = {}
    ): Job = manager.installLocal(useWanxiang, onSuccess) { directory ->
        withContext(Dispatchers.IO) {
            val first = copyZip(uri, directory)
            if (modelZip == null) LocalPackageSource(first)
            else {
                val folder = Files.createTempDirectory(directory.toPath(), "pair-").toFile()
                LocalPackageSource.pair(first, copyZip(modelZip, folder))
            }
        }
    }

    private suspend fun copyZip(uri: Uri, directory: File): File {
        val resolver = appContext.contentResolver
        // Keep the release filename, even if the model was selected first.
        val safeName = resolver.queryFileName(uri)?.replace(unsafeName, "_")?.take(120)
            ?.takeUnless { it.isBlank() || it == "." || it == ".." } ?: "import.zip"
        val target = File(directory, safeName)
        val input = resolver.openInputStream(uri) ?: throw IOException("Cannot open the selected ZIP")
        input.use { stream ->
            target.outputStream().buffered().use { output ->
                var bytes = 0L
                val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val count = stream.read(buffer)
                    if (count < 0) break
                    bytes += count
                    if (bytes > MAX_PACKAGE_FILE_BYTES) throw InvalidPackageException("ZIP exceeds the size limit")
                    output.write(buffer, 0, count)
                }
            }
        }
        return target
    }

    fun importDirectory(uri: Uri, useWanxiang: Boolean = true, onSuccess: () -> Unit = {}): Job =
        manager.installLocal(useWanxiang, onSuccess) { directory ->
            withContext(Dispatchers.IO) {
                val target = File(directory, "import.zip")
                writeDirectoryPackage(appContext.contentResolver, uri, target)
                LocalPackageSource(target)
            }
        }

    private fun storedVersion(sourceId: String): RimeReleaseVersion? {
        if (preferences.getString(KEY_INSTALLED_SOURCE, null) != sourceId) return null
        return preferences.getString(KEY_INSTALLED_VERSION, null)
            ?.let(RimeReleaseVersion::parse)
    }
}
