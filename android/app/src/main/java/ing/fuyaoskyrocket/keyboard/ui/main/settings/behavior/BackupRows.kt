// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.ui.main.settings.behavior

import android.text.format.Formatter
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.graphics.Color
import ing.fuyaoskyrocket.ui.motion.motionProgress
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import ing.fuyaoskyrocket.keyboard.R
import ing.fuyaoskyrocket.keyboard.data.*
import ing.fuyaoskyrocket.keyboard.data.prefs.SettingsGroup
import ing.fuyaoskyrocket.keyboard.ui.compose.*
import ing.fuyaoskyrocket.keyboard.profiles.nativeLanguage
import ing.fuyaoskyrocket.ui.AppUiTheme
import ing.fuyaoskyrocket.ui.component.*

internal val BackupPart.label get() = when (this) {
    BackupPart.NativeBase -> R.string.backup_native_base
    BackupPart.Dynamic -> R.string.backup_old_dynamic
    BackupPart.Imported -> R.string.backup_legacy_imports
    BackupPart.PersonalMandarin -> R.string.native_dictionary_mandarin
    BackupPart.PersonalCantonese -> R.string.native_dictionary_cantonese
    BackupPart.PersonalJapanese -> R.string.native_dictionary_japanese
    BackupPart.PersonalEnglish -> R.string.native_dictionary_english
    BackupPart.Settings -> R.string.portable_settings
    BackupPart.Clipboard -> R.string.portable_clipboard
    BackupPart.Phrases -> R.string.portable_phrases
    BackupPart.Themes -> R.string.portable_themes
    BackupPart.Schemas -> R.string.portable_schemas
    BackupPart.Dictionaries -> R.string.portable_dictionaries
    BackupPart.Removed -> R.string.portable_removed
    BackupPart.TextModel -> R.string.portable_textmodel
    BackupPart.Learning -> R.string.portable_learning
    BackupPart.Vocabulary -> R.string.portable_vocabulary
    BackupPart.PersonalModels -> R.string.portable_personalmodels
    BackupPart.KeyCalibration -> R.string.learn_calibration
    BackupPart.Associations -> R.string.learn_links
    BackupPart.Speech -> R.string.portable_speech
    BackupPart.Npu -> R.string.portable_npu
    BackupPart.Font -> R.string.portable_font
    BackupPart.Emoji -> R.string.portable_emoji
}

internal val UserDataPart.label get() = when (this) {
    UserDataPart.Settings -> R.string.transfer_settings
    UserDataPart.Databases -> R.string.transfer_databases
    UserDataPart.External -> R.string.transfer_external
    UserDataPart.Recent -> R.string.transfer_recent
}

@Composable
internal fun sizeLabel(bytes: Long) = Formatter.formatShortFileSize(LocalContext.current, bytes)

internal val BackupGroup.title get() = when (this) {
    BackupGroup.Appearance -> R.string.backup_appearance
    BackupGroup.Rime -> R.string.rime_title
    BackupGroup.Native -> R.string.native_dictionary_title
    BackupGroup.Personal -> R.string.backup_personal_history
    BackupGroup.Input -> R.string.lm_mode
    BackupGroup.Voice -> R.string.voice_input_title
    BackupGroup.History -> R.string.backup_history_group
    BackupGroup.Fonts -> R.string.backup_fonts
}

internal val BackupPart.restoreAction get() = when (this) {
    in BackupPart.languages, BackupPart.Imported,
    BackupPart.Dictionaries, BackupPart.Learning, BackupPart.Vocabulary, BackupPart.Associations, BackupPart.Phrases -> R.string.backup_merged
    BackupPart.Schemas -> R.string.backup_deploy
    BackupPart.PersonalModels -> R.string.backup_model_check
    BackupPart.NativeBase, BackupPart.Dynamic, BackupPart.TextModel, BackupPart.Speech, BackupPart.Npu, BackupPart.Font, BackupPart.Emoji -> R.string.backup_validated
    else -> R.string.backup_replace
}

@Composable
internal fun PartRow(label: Int, description: String?, checked: Boolean, enabled: Boolean,
                     language: String? = null, toggle: () -> Unit) {
    FuyaoPreference(
        title = stringResource(label),
        summary = description,
        leading = if (language == null) null else ({
            FuyaoLocaleBadge(nativeLanguage(language), preferRegion = true, showRegionFlags = true)
        }),
        titleColor = if (enabled) Color.Unspecified else AppUiTheme.palette.muted,
        modifier = Modifier.toggleable(checked, enabled, Role.Checkbox) { toggle() }.heightIn(min = 48.dp),
        trailing = {
            Box(Modifier.clearAndSetSemantics {}) { FuyaoCheckbox(checked, null, enabled = enabled) }
        }
    )
}

@Composable
internal fun Selection(
    available: Set<BackupPart>, selected: Set<BackupPart>, toggle: (Set<BackupPart>) -> Unit,
    catalog: BackupCatalog? = null, manifest: BackupManifest? = null,
    blocked: Set<BackupPart> = emptySet()
) {
    @Composable fun select(parts: Set<BackupPart>) {
        if (parts.isNotEmpty()) FuyaoTextButton(
            stringResource(if (selected.containsAll(parts)) R.string.backup_clear else R.string.schema_select_all),
            onClick = { toggle(parts) })
    }
    FuyaoPreference(
        title = stringResource(if (manifest == null) R.string.portable_choose else R.string.backup_restore),
        modifier = Modifier.padding(horizontal = AppUiTheme.spacing.paneOuterInset),
        trailing = { select(available) }
    )
    for (group in BackupGroup.entries) {
        val rows = group.parts.filter { if (manifest == null) it !in BackupPart.nonExportable else it in manifest.selected }
        if (rows.isEmpty()) continue
        val possible = group.parts intersect available
        val count = possible.count { it in selected }
        val label = stringResource(group.title)
        SectionHeader(if (possible.isEmpty()) label else "$label  $count/${possible.size}",
            modifier = Modifier.heightIn(min = 48.dp)) { select(possible) }
        SettingsGroup {
            for (part in rows) {
                val info = catalog?.rows?.get(part)
                val size = manifest?.sizes?.get(part)
                val note = when {
                    part in blocked && group == BackupGroup.Native -> stringResource(R.string.backup_dictionary_blocked)
                    part in blocked -> stringResource(R.string.portable_blocked)
                    size != null -> stringResource(part.restoreAction) + " (" + sizeLabel(size) + ")"
                    info?.status == Availability.Ready -> if (info.count == 0) sizeLabel(info.bytes)
                        else stringResource(R.string.backup_count, info.count, sizeLabel(info.bytes))
                    info?.status == Availability.Invalid -> stringResource(R.string.backup_source_error)
                    info?.status == Availability.TooLarge -> stringResource(R.string.backup_limit)
                    info?.status == Availability.Bundled || part == BackupPart.Npu && manifest?.bundledNpu == true ->
                        stringResource(R.string.portable_builtin)
                    info?.status == Availability.MissingArchive || manifest != null && part == BackupPart.Npu ->
                        stringResource(R.string.portable_npu_missing)
                    else -> stringResource(R.string.portable_missing)
                }
                PartRow(part.label, note, part in selected, part in available, BackupPart.languages[part]) { toggle(setOf(part)) }
            }
        }
    }
}

@Composable
internal fun ManifestRows(manifest: BackupManifest) {
    for (group in BackupGroup.entries) {
        val parts = group.parts intersect manifest.selected
        if (parts.isEmpty()) continue
        FuyaoSettingsGroup(stringResource(group.title)) {
            for (part in parts) {
                val size = manifest.sizes[part]
                val note = when {
                    size != null -> stringResource(R.string.portable_detail, manifest.counts.getValue(part), sizeLabel(size))
                    part == BackupPart.Npu && manifest.bundledNpu -> stringResource(R.string.portable_builtin)
                    part == BackupPart.Npu -> stringResource(R.string.portable_npu_missing)
                    else -> stringResource(R.string.portable_missing)
                }
                InfoRow(stringResource(part.label), note)
            }
        }
    }
}

@Composable
internal fun TransferStatus(progress: TransferProgress) {
    val label = when (progress.stage) {
        TransferProgress.Stage.Sync -> R.string.transfer_sync
        TransferProgress.Stage.Scan -> R.string.transfer_scan
        TransferProgress.Stage.Pack -> R.string.transfer_pack
        TransferProgress.Stage.Encrypt -> R.string.backup_encrypt
        TransferProgress.Stage.Save -> R.string.transfer_save
        TransferProgress.Stage.Verify -> R.string.backup_verify
        TransferProgress.Stage.Read -> R.string.transfer_read
        TransferProgress.Stage.Check -> R.string.transfer_check
        TransferProgress.Stage.Stop -> R.string.transfer_stop
        TransferProgress.Stage.Restore -> R.string.transfer_restore
    }
    FuyaoSettingsGroup(stringResource(label)) {
        Column(Modifier.fillMaxWidth().FuyaoSettingsSurface().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            (progress.category?.label ?: progress.part?.label)?.let { FuyaoText(stringResource(it)) }
            val fraction = if (progress.total > 0) progress.bytes.toFloat() / progress.total else null
            val amount = if (fraction != null) key(progress.stage, progress.category) {
                motionProgress(fraction).value
            } else fraction
            TransferProgressBar(amount)
            if (fraction != null) FuyaoText("${progress.bytes * 100 / progress.total}%    " +
                sizeLabel(progress.bytes) + " / " + sizeLabel(progress.total))
            else if (progress.bytes > 0) FuyaoText(sizeLabel(progress.bytes))
        }
    }
}
