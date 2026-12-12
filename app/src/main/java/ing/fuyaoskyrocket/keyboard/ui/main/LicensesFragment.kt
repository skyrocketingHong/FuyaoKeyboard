/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2023 Fcitx5 for Android Contributors
 */
package ing.fuyaoskyrocket.keyboard.ui.main

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.produceState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.mikepenz.aboutlibraries.Libs
import com.mikepenz.aboutlibraries.entity.License
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import ing.fuyaoskyrocket.keyboard.R
import ing.fuyaoskyrocket.keyboard.data.prefs.SettingsDivider
import ing.fuyaoskyrocket.keyboard.ui.compose.ComposeFragment
import ing.fuyaoskyrocket.keyboard.ui.compose.FuyaoScreen
import ing.fuyaoskyrocket.keyboard.ui.compose.NoteText
import ing.fuyaoskyrocket.keyboard.ui.compose.ProgressRow
import ing.fuyaoskyrocket.keyboard.utils.toast

class LicensesFragment : ComposeFragment() {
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
        FuyaoScreen {
            val loaded = result
            if (loaded == null) {
                ProgressRow(stringResource(R.string.loading))
                return@FuyaoScreen
            }
            val libraries = loaded.getOrNull()?.libraries ?: run {
                NoteText(stringResource(R.string._not_available_))
                return@FuyaoScreen
            }
            var choosing by rememberSaveable { mutableStateOf<String?>(null) }
            val sorted = remember(libraries) {
                libraries.sortedBy {
                    if (it.tag == "native") it.uniqueId.uppercase() else it.uniqueId.lowercase()
                }
            }
            LazyColumn(
                modifier = Modifier.align(Alignment.CenterHorizontally).widthIn(max = 700.dp).fillMaxWidth(),
                contentPadding = PaddingValues(16.dp)
            ) {
                itemsIndexed(sorted, key = { _, entry -> entry.uniqueId }) { index, entry ->
                    if (index != 0) SettingsDivider()
                    val links = entry.licenses.filter { !it.url.isNullOrBlank() }
                    val row = if (links.isEmpty()) Modifier else Modifier.clickable(role = Role.Button) {
                        if (links.size == 1) showLicense(links.first()) else choosing = entry.uniqueId
                    }
                    ListItem(
                        headlineContent = { Text(listOfNotNull(entry.uniqueId, entry.artifactVersion).joinToString(":")) },
                        supportingContent = {
                            Text(entry.licenses.joinToString { it.spdxId ?: it.name })
                        },
                        modifier = row,
                        colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)
                    )
                }
            }
            val selected = choosing?.let { id -> sorted.firstOrNull { it.uniqueId == id } }
            if (selected != null) {
                AlertDialog(
                    onDismissRequest = { choosing = null },
                    title = { Text(selected.uniqueId) },
                    text = {
                        Column(Modifier.verticalScroll(rememberScrollState())) {
                            selected.licenses.forEach { license ->
                                TextButton(
                                    enabled = !license.url.isNullOrBlank(),
                                    onClick = {
                                        choosing = null
                                        showLicense(license)
                                    }
                                ) { Text(license.spdxId ?: license.name) }
                            }
                        }
                    },
                    confirmButton = {
                        TextButton(onClick = { choosing = null }) { Text(stringResource(android.R.string.cancel)) }
                    }
                )
            }
        }
    }

    private fun showLicense(license: License) {
        val url = license.url?.takeIf { it.isNotBlank() } ?: return
        runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
            .onFailure { requireContext().toast(it) }
    }
}
