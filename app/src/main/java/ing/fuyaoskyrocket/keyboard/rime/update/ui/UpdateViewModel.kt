/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 FuyaoKeyboard Contributors
 */

package ing.fuyaoskyrocket.keyboard.rime.update.ui

import android.net.Uri
import androidx.annotation.StringRes
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import ing.fuyaoskyrocket.keyboard.R
import ing.fuyaoskyrocket.keyboard.rime.update.RimeConfigSource
import ing.fuyaoskyrocket.keyboard.rime.update.RimeReleaseVersion
import ing.fuyaoskyrocket.keyboard.rime.update.RimeUpdateService
import ing.fuyaoskyrocket.keyboard.rime.update.UpdateState
import ing.fuyaoskyrocket.keyboard.rime.update.isValidProxyPrefix

/**
 * State of the Updates screen. The checks and updates themselves run in
 * [RimeUpdateService.manager] and go on when the screen is left.
 */
class UpdateViewModel : ViewModel() {

    /** A source as the screen lists it. */
    data class SourceInfo(
        val id: String,
        val displayName: String,
        val builtIn: Boolean,
        /** `owner/repo` of a generic source. */
        val repository: String? = null,
        val assetPattern: String? = null,
    )

    /** What is wrong with the fields of the Add source dialog. */
    data class SourceErrors(
        val repository: Boolean = false,
        val assetPattern: Boolean = false,
        /** The repository is already a source. */
        val exists: Boolean = false,
    )

    private val service = RimeUpdateService

    val state: StateFlow<UpdateState> = service.manager.state

    private val _sources = MutableStateFlow(loadSources())
    val sources: StateFlow<List<SourceInfo>> = _sources.asStateFlow()

    private val _selectedSourceId = MutableStateFlow(_sources.value.first().id)
    val selectedSourceId: StateFlow<String> = _selectedSourceId.asStateFlow()

    /** The source the latest outcome in [state] belongs to; null for a local import. */
    private val _resultSourceId = MutableStateFlow<String?>(null)
    val resultSourceId: StateFlow<String?> = _resultSourceId.asStateFlow()

    /** Title of the failure of the last job; null before the first one. */
    private val _failureTitle = MutableStateFlow<Int?>(null)
    val failureTitle: StateFlow<Int?> = _failureTitle.asStateFlow()

    /** The installed version of every installed source; null until they have been read. */
    private val _localVersions = MutableStateFlow<Map<String, RimeReleaseVersion>?>(null)
    val localVersions: StateFlow<Map<String, RimeReleaseVersion>?> = _localVersions.asStateFlow()

    /** Text of the proxy prefix field; it is stored as soon as it is valid. */
    val proxyPrefix = MutableStateFlow(service.proxyPrefix().orEmpty())

    val addingSource = MutableStateFlow(false)
    val newSourceName = MutableStateFlow("")
    val newSourceRepository = MutableStateFlow("")
    val newSourceAssetPattern = MutableStateFlow("")
    private val _sourceErrors = MutableStateFlow(SourceErrors())
    val sourceErrors: StateFlow<SourceErrors> = _sourceErrors.asStateFlow()

    init {
        refreshLocalVersions()
        // the installed version changes when a job ends
        viewModelScope.launch {
            var running = false
            state.collect { current ->
                if (running && !current.isInProgress) refreshLocalVersions()
                running = current.isInProgress
            }
        }
    }

    fun selectSource(id: String) {
        _selectedSourceId.value = id
    }

    fun setProxyPrefix(value: String) {
        proxyPrefix.value = value
        // an invalid prefix stays in the field until it is corrected
        val trimmed = value.trim()
        if (trimmed.isEmpty() || isValidProxyPrefix(trimmed)) service.setProxyPrefix(trimmed)
    }

    fun check() {
        val source = selectedSource() ?: return
        start(R.string.rime_check_failed) { service.manager.check(source) }
    }

    fun update() {
        val source = selectedSource() ?: return
        start(R.string.rime_update_failed) { service.manager.update(source) }
    }

    fun reinstallFullPackage() {
        val source = selectedSource() ?: return
        start(R.string.rime_update_failed) { service.reinstallFull(source) }
    }

    fun cancel() = service.manager.cancel()

    fun importZip(uri: Uri) = startImport { service.importZip(uri) }

    fun importDirectory(uri: Uri) = startImport { service.importDirectory(uri) }

    private inline fun startImport(job: () -> Job) {
        if (state.value.isInProgress) return
        _failureTitle.value = R.string.rime_import_failed
        _resultSourceId.value = null
        job()
    }

    fun showAddSource() {
        newSourceName.value = ""
        newSourceRepository.value = ""
        newSourceAssetPattern.value = ""
        _sourceErrors.value = SourceErrors()
        addingSource.value = true
    }

    /** Adds the source from the dialog fields; the dialog stays open while a field is wrong. */
    fun addSource() {
        val repository = newSourceRepository.value.trim()
        val assetPattern = newSourceAssetPattern.value.trim()
        val errors = SourceErrors(
            repository = !REPOSITORY_PATTERN.matches(repository),
            assetPattern = !assetPattern.contains("{version}") ||
                assetPattern.any { it == '/' || it.isWhitespace() },
        )
        if (errors.repository || errors.assetPattern) {
            _sourceErrors.value = errors
            return
        }
        val config = RimeUpdateService.GenericSourceConfig(
            displayName = newSourceName.value.trim(),
            owner = repository.substringBefore('/'),
            repo = repository.substringAfter('/'),
            assetPattern = assetPattern,
        )
        if (!service.addGenericSource(config)) {
            _sourceErrors.value = SourceErrors(exists = true)
            return
        }
        addingSource.value = false
        reloadSources()
        selectSource(config.id)
        refreshLocalVersions()
    }

    fun removeSource(id: String) {
        service.removeGenericSource(id)
        reloadSources()
        if (_selectedSourceId.value == id) selectSource(_sources.value.first().id)
    }

    private fun selectedSource(): RimeConfigSource? = service.source(_selectedSourceId.value)

    /** Starts [job] for the selected source unless one is running. */
    private inline fun start(@StringRes failureTitle: Int, job: () -> Job) {
        if (state.value.isInProgress) return
        _failureTitle.value = failureTitle
        _resultSourceId.value = _selectedSourceId.value
        job()
    }

    private fun reloadSources() {
        _sources.value = loadSources()
    }

    private fun loadSources(): List<SourceInfo> {
        val fuyao = service.fuyaoSource()
        val generic = service.genericSourceConfigs().map {
            val repository = "${it.owner}/${it.repo}"
            SourceInfo(
                id = it.id,
                displayName = it.displayName.ifBlank { repository },
                builtIn = false,
                repository = repository,
                assetPattern = it.assetPattern,
            )
        }
        return listOf(SourceInfo(fuyao.id, fuyao.displayName, builtIn = true)) + generic
    }

    private fun refreshLocalVersions() {
        viewModelScope.launch {
            _localVersions.value = buildMap {
                for (source in _sources.value) {
                    service.localVersion(source.id)?.let { put(source.id, it) }
                }
            }
        }
    }

    private companion object {
        val REPOSITORY_PATTERN = Regex("[^\\s/]+/[^\\s/]+")
    }
}
