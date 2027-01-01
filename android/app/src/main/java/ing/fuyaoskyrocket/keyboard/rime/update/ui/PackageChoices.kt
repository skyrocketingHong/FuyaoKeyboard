// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.rime.update.ui

import android.net.Uri
import android.provider.OpenableColumns
import android.text.format.Formatter
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import ing.fuyaoskyrocket.keyboard.R
import ing.fuyaoskyrocket.keyboard.data.prefs.*
import ing.fuyaoskyrocket.keyboard.lm.InputMode
import ing.fuyaoskyrocket.keyboard.lm.InputModel
import ing.fuyaoskyrocket.keyboard.rime.update.*
import ing.fuyaoskyrocket.keyboard.ui.compose.InfoRow
import ing.fuyaoskyrocket.keyboard.ui.compose.NoteText
import ing.fuyaoskyrocket.keyboard.ui.main.settings.behavior.InputModeChoice
import ing.fuyaoskyrocket.keyboard.utils.toast
import ing.fuyaoskyrocket.ui.component.*
import kotlinx.coroutines.*

@Composable
internal fun rememberDraftMode(): MutableState<InputMode> {
    rememberPreferenceRevision(AppPrefs.getInstance().keyboard)
    val saved = InputMode.current()
    return rememberSaveable(saved, stateSaver = listSaver(
        save = { listOf(it.model.name, it.traditionalWanxiang) },
        restore = { InputMode(InputModel.valueOf(it[0] as String), it[1] as Boolean) }
    )) { mutableStateOf(saved) }
}

@Composable
internal fun InstallChoices(mode: InputMode, keyboard: Boolean?, enabled: Boolean, edit: (InputMode) -> Unit) {
    InputModeChoice(mode, enabled, edit)
    FuyaoSwitchPreference(stringResource(R.string.wanxiang_enable), mode.wanxiang,
        { edit(mode.withWanxiang(it)) }, enabled = enabled,
        summary = stringResource(when (keyboard) {
            true -> R.string.wanxiang_optional
            false -> R.string.wanxiang_bundled
            null -> R.string.wanxiang_import_note
        }))
}

private val zipTypes = arrayOf("application/zip", "application/x-zip-compressed", "application/octet-stream")

/** One picker supports a regular ZIP and a pair of scheme + matching model in either order. */
@Composable
internal fun LocalPackageImport(viewModel: UpdateViewModel, enabled: Boolean) {
    val context = LocalContext.current
    var first by rememberSaveable { mutableStateOf<Uri?>(null) }
    var second by rememberSaveable { mutableStateOf<Uri?>(null) }
    var folder by rememberSaveable { mutableStateOf(false) }
    var mode by rememberDraftMode()
    fun dismiss() {
        first = null
        second = null
    }
    val zips = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { picked ->
        if (picked.size > 2) context.toast(R.string.wanxiang_import_note)
        else if (picked.isNotEmpty()) {
            folder = false
            first = picked.first()
            second = picked.getOrNull(1)
            if (second != null) mode = mode.withWanxiang(true)
        }
    }
    val tree = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            folder = true
            first = uri
            second = null
        }
    }
    val model = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            second = uri
            mode = mode.withWanxiang(true)
        }
    }
    fun pick(action: () -> Unit) {
        runCatching(action).onFailure { context.toast(R.string.rime_backup_picker_failed) }
    }
    SettingsAction(R.string.rime_import_zip, enabled) { pick { zips.launch(zipTypes) } }
    SettingsAction(R.string.rime_import_directory, enabled) { pick { tree.launch(null) } }
    val action = stringResource(if (folder) R.string.rime_import_directory else R.string.rime_import_zip)
    FuyaoDialog(show = first != null, title = action, onDismissRequest = ::dismiss) {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            if (!folder) {
                listOfNotNull(first, second).forEach { uri ->
                    val item by produceState<String?>(null, uri) {
                        value = withContext(Dispatchers.IO) {
                            runCatching {
                                context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE),
                                    null, null, null)?.use { cursor ->
                                    if (!cursor.moveToFirst()) return@use null
                                    val size = cursor.getLong(1).takeIf { it > 0 }
                                    listOfNotNull(cursor.getString(0)?.take(120),
                                        size?.let { Formatter.formatFileSize(context, it) }).joinToString("  ")
                                }
                            }.getOrNull()
                        }
                    }
                    item?.let { NoteText(it) }
                }
                if (second == null) SettingsAction(R.string.wanxiang_zip, enabled) { pick { model.launch(zipTypes) } }
            }
            InstallChoices(mode, null, enabled) { mode = it }
            NoteText(stringResource(R.string.rime_replace_warning))
            DialogButtons(action, enabled, ::dismiss, destructive = true) {
                first?.let {
                    if (folder) viewModel.importDirectory(it, mode)
                    else viewModel.importZip(it, second, mode)
                }
                dismiss()
            }
        }
    }
}

private data class Sizes(val version: RimeReleaseVersion?, val archive: Long?, val delta: Long?, val model: Long?)

/** HEAD is advisory. Only an explicit download confirmation can start the installer. */
@Composable
internal fun DownloadSizes(keyboard: Boolean, proxy: String, base: RimeReleaseVersion? = null) {
    val context = LocalContext.current
    val sizes by produceState<Sizes?>(null, keyboard, proxy, base) {
        value = null
        val repo = ReleaseSourceConfig.FUYAO_REPOSITORY
        val owner = repo.substringBefore('/')
        val name = repo.substringAfter('/')
        val prefix = normalizeProxyPrefix(proxy.trim())
        val version = try {
            FuyaoRimeReleaseSource(owner, name, prefix, keyboard).fetchLatestVersion()
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            value = Sizes(null, null, null, null)
            return@produceState
        }
        suspend fun bytes(asset: String) = try {
            HttpDownloader.contentLength(applyProxyPrefix(prefix,
                GitHubReleases.downloadUrl(owner, name, "v$version", asset)))
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            null
        }
        val full = async { bytes(FuyaoRimeReleaseSource.fullAssetName(version, keyboard)) }
        val diff = async { if (base != null && base < version)
            bytes(FuyaoRimeReleaseSource.diffAssetName(base, version, keyboard)) else null }
        val model = async { if (keyboard) bytes("fuyaorime-model-$version.zip") else null }
        value = Sizes(version, full.await(), diff.await(), model.await())
    }
    val result = sizes
    if (result == null) NoteText(stringResource(R.string.rime_loading))
    else {
        val unknown = stringResource(R.string.input_size_unknown)
        fun format(size: Long?) = size?.let { Formatter.formatFileSize(context, it) } ?: unknown
        InfoRow(stringResource(if (keyboard) R.string.rime_package_keyboard else R.string.rime_package_standard),
            listOfNotNull(result.version, format(result.archive)).joinToString("  "))
        result.delta?.let { InfoRow(stringResource(R.string.input_delta), format(it)) }
        if (keyboard) InfoRow(stringResource(R.string.wanxiang_model), format(result.model))
    }
}
