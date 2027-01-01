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
import ing.fuyaoskyrocket.keyboard.data.prefs.AppPrefs
import ing.fuyaoskyrocket.keyboard.rime.update.ReleaseSourceConfig
import ing.fuyaoskyrocket.keyboard.rime.update.RimeReleaseVersion
import ing.fuyaoskyrocket.keyboard.rime.update.RimeUpdateService
import ing.fuyaoskyrocket.keyboard.rime.update.UpdateState
import ing.fuyaoskyrocket.keyboard.rime.update.isValidProxyPrefix

/**
 * State of the Updates screen. The checks and updates themselves run in
 * [RimeUpdateService.manager] and go on when the screen is left.
 */
class UpdateViewModel : ViewModel() {

    /** What is wrong with the fields of the Add source dialog. */
    data class SourceErrors(
        val repository: Boolean = false,
        val assetPattern: Boolean = false,
        /** The repository is already a source. */
        val exists: Boolean = false,
    )

    private val service = RimeUpdateService

    val state: StateFlow<UpdateState> = service.manager.state

    private val _sources = MutableStateFlow(service.sourceConfigs())
    val sources: StateFlow<List<ReleaseSourceConfig>> = _sources.asStateFlow()

    private val _selectedSourceId = MutableStateFlow(
        _sources.value.find { it.id == service.installedSourceId }?.id ?: _sources.value.firstOrNull()?.id
    )
    val selectedSourceId: StateFlow<String?> = _selectedSourceId.asStateFlow()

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
    val newKeyboardEdition = MutableStateFlow(false)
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

    fun selectSource(id: String?) {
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

    internal fun install(wanxiang: Boolean, reinstall: Boolean) {
        val source = selectedSource() ?: return
        start(R.string.rime_update_failed) {
            val fuyao = source is ing.fuyaoskyrocket.keyboard.rime.update.FuyaoRimeReleaseSource
            service.manager.update(source, forceFull = reinstall, useWanxiang = wanxiang) {
                if (fuyao) AppPrefs.getInstance().keyboard.traditionalWanxiang.setValue(wanxiang)
            }
        }
    }

    fun cancel() = service.manager.cancel()

    internal fun importZip(uri: Uri, model: Uri?, wanxiang: Boolean) = startImport {
        service.importZip(uri, wanxiang, model) { AppPrefs.getInstance().keyboard.traditionalWanxiang.setValue(wanxiang) }
    }

    internal fun importDirectory(uri: Uri, wanxiang: Boolean) = startImport {
        service.importDirectory(uri, wanxiang) { AppPrefs.getInstance().keyboard.traditionalWanxiang.setValue(wanxiang) }
    }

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
        newKeyboardEdition.value = false
        _sourceErrors.value = SourceErrors()
        addingSource.value = true
    }

    fun addSource() {
        val config = enteredSource() ?: return
        if (_sources.value.any { it.repository.equals(config.repository, ignoreCase = true) }) {
            _sourceErrors.value = SourceErrors(exists = true)
            return
        }
        saveSources(_sources.value + config)
        addingSource.value = false
        selectSource(config.id)
    }

    fun validateSource() = enteredSource() != null

    internal fun installFirstPackage(wanxiang: Boolean) {
        if (state.value.isInProgress) return
        val config = enteredSource() ?: return
        val existing = _sources.value.find { it.repository.equals(config.repository, ignoreCase = true) }
        val source = existing?.copy(assetPattern = config.assetPattern, keyboardEdition = config.keyboardEdition) ?: config
        saveSources(_sources.value.filterNot { it == existing } + source)
        selectSource(source.id)
        install(wanxiang, reinstall = true)
    }

    private fun enteredSource(): ReleaseSourceConfig? {
        val repository = ReleaseSourceConfig.repositoryOf(newSourceRepository.value)
        val pattern = newSourceAssetPattern.value.trim()
        val fuyao = repository == ReleaseSourceConfig.FUYAO_REPOSITORY
        val errors = SourceErrors(
            repository = repository == null,
            assetPattern = repository != null && !fuyao && !ReleaseSourceConfig.acceptsPattern(pattern)
        )
        _sourceErrors.value = errors
        if (repository == null || errors.assetPattern) return null
        return ReleaseSourceConfig(
            displayName = newSourceName.value.trim(),
            owner = repository.substringBefore('/'),
            repo = repository.substringAfter('/'),
            assetPattern = if (fuyao) "" else pattern,
            keyboardEdition = fuyao && newKeyboardEdition.value,
        )
    }

    fun selectEdition(keyboard: Boolean) {
        if (state.value.isInProgress) return
        val source = sources.value.firstOrNull { it.id == selectedSourceId.value && it.isFuyao } ?: return
        if (source.keyboardEdition == keyboard) return
        val selected = source.copy(keyboardEdition = keyboard)
        _resultSourceId.value = null
        saveSources(sources.value.map { if (it == source) selected else it })
        selectSource(selected.id)
    }

    fun removeSource(id: String) {
        saveSources(_sources.value.filterNot { it.id == id })
        if (_selectedSourceId.value == id) selectSource(_sources.value.firstOrNull()?.id)
    }

    private fun saveSources(sources: List<ReleaseSourceConfig>) {
        service.saveSources(sources)
        _sources.value = sources
        refreshLocalVersions()
    }

    private fun selectedSource() =
        _sources.value.find { it.id == _selectedSourceId.value }?.source(service.proxyPrefix())

    /** Starts [job] for the selected source unless one is running. */
    private inline fun start(@StringRes failureTitle: Int, job: () -> Job) {
        if (state.value.isInProgress) return
        _failureTitle.value = failureTitle
        _resultSourceId.value = _selectedSourceId.value
        job()
    }

    private fun refreshLocalVersions() {
        viewModelScope.launch {
            _localVersions.value = buildMap {
                for (source in _sources.value) {
                    service.localVersion(source.id)?.let { put(source.id, it) }
                    if (source.isFuyao) {
                        val otherId = source.copy(keyboardEdition = !source.keyboardEdition).id
                        service.localVersion(otherId)?.let { put(otherId, it) }
                    }
                }
            }
        }
    }
}
