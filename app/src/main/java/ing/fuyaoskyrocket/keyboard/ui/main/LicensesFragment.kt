/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2023 Fcitx5 for Android Contributors
 */
package ing.fuyaoskyrocket.keyboard.ui.main

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.mikepenz.aboutlibraries.Libs
import com.mikepenz.aboutlibraries.entity.License
import ing.fuyaoskyrocket.keyboard.R
import ing.fuyaoskyrocket.keyboard.data.prefs.SettingsGroup
import ing.fuyaoskyrocket.keyboard.ui.compose.ComposeFragment
import ing.fuyaoskyrocket.keyboard.ui.compose.NoteText
import ing.fuyaoskyrocket.keyboard.ui.compose.ProgressRow
import ing.fuyaoskyrocket.keyboard.ui.compose.SectionHeader
import ing.fuyaoskyrocket.keyboard.ui.compose.SettingsScaffold
import ing.fuyaoskyrocket.keyboard.ui.compose.settingsScroll
import ing.fuyaoskyrocket.keyboard.utils.toast
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.window.WindowDialog

class LicensesFragment : ComposeFragment(R.string.license) {
    @Composable
    override fun Content() {
        val rawResources = resources
        val result by produceState<Result<Libs>?>(null, rawResources) {
            value = withContext(Dispatchers.IO) {
                runCatching {
                    val data = rawResources.openRawResource(R.raw.aboutlibraries)
                        .bufferedReader().use { it.readText() }
                    Libs.Builder().withJson(data).build()
                }
            }
        }
        val libraries = result?.getOrNull()?.libraries
        val sorted = remember(libraries) {
            libraries.orEmpty().sortedWith(compareBy({ it.tag != "native" }, { it.uniqueId.lowercase() }))
        }
        var choosing by rememberSaveable { mutableStateOf<String?>(null) }
        var visible by rememberSaveable { mutableStateOf(false) }
        val list = rememberLazyListState()
        SettingsScaffold(scrollState = list) { insets ->
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
                LazyColumn(
                    state = list,
                    modifier = Modifier.fillMaxSize().settingsScroll(),
                    overscrollEffect = null,
                    contentPadding = insets
                ) {
                    item { Spacer(Modifier.height(8.dp)) }
                    when {
                        result == null -> item { ProgressRow(stringResource(R.string.loading)) }
                        libraries == null -> item { NoteText(stringResource(R.string._not_available_)) }
                        else -> sorted.groupBy { it.tag == "native" }.forEach { (native, entries) ->
                            item {
                                SectionHeader(stringResource(if (native) R.string.library_native else R.string.library_third_party))
                                SettingsGroup {
                                    entries.forEach { entry ->
                                        val links = remember(entry) { entry.licenses.filter { !it.url.isNullOrBlank() } }
                                        val summary = remember(entry) {
                                            listOfNotNull(entry.artifactVersion, entry.licenses.joinToString { it.spdxId ?: it.name }
                                                .takeIf { it.isNotBlank() }).joinToString("\n")
                                        }
                                        if (links.isEmpty()) {
                                            BasicComponent(title = entry.uniqueId, summary = summary)
                                        } else {
                                            ArrowPreference(title = entry.uniqueId, summary = summary, onClick = {
                                                if (links.size == 1) showLicense(links.first()) else {
                                                    choosing = entry.uniqueId
                                                    visible = true
                                                }
                                            })
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
        val selected = choosing?.let { id -> sorted.firstOrNull { it.uniqueId == id } }
        WindowDialog(
            show = visible && selected != null,
            title = selected?.uniqueId,
            onDismissRequest = { visible = false },
            onDismissFinished = { if (!visible) choosing = null }
        ) {
            Column(Modifier.heightIn(max = 320.dp).verticalScroll(rememberScrollState())) {
                selected?.licenses?.forEach { license ->
                    ArrowPreference(
                        title = license.spdxId ?: license.name,
                        enabled = !license.url.isNullOrBlank(),
                        onClick = {
                            visible = false
                            showLicense(license)
                        }
                    )
                }
            }
            TextButton(stringResource(android.R.string.cancel), onClick = { visible = false },
                modifier = Modifier.fillMaxWidth())
        }
    }

    private fun showLicense(license: License) {
        val url = license.url?.takeIf { it.isNotBlank() } ?: return
        runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
            .onFailure { requireContext().toast(it) }
    }
}
