/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 FuyaoKeyboard Contributors
 */

package ing.fuyaoskyrocket.keyboard.ui.main.settings.rime

import ing.fuyaoskyrocket.keyboard.ui.main.settings.KeyboardPage
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import ing.fuyaoskyrocket.keyboard.rime.RimeSchemaState
import ing.fuyaoskyrocket.keyboard.profiles.Profiles
import ing.fuyaoskyrocket.keyboard.profiles.syncInstalledProfiles
import ing.fuyaoskyrocket.keyboard.rime.ui.RimeSchemaScreen
import ing.fuyaoskyrocket.keyboard.rime.ui.RimeSchemaViewModel
import ing.fuyaoskyrocket.keyboard.rime.ui.RimeViewModel
import ing.fuyaoskyrocket.keyboard.ui.main.settings.SettingsRoute

/** [SettingsRoute.RimeSchema]: the details of one schema. The toolbar shows the schema name. */
@Composable
internal fun KeyboardPage.RimeSchemaPage() {
    val route = route<SettingsRoute.RimeSchema>()
    val rimeViewModel = viewModel<RimeViewModel>(activity)
    val viewModel = viewModel { RimeSchemaViewModel(route.schemaId) }
    val schemas by rimeViewModel.schemas.collectAsStateWithLifecycle()
    val schema = (schemas as? RimeSchemaState.Ready)?.available
        ?.firstOrNull { it.schemaId == route.schemaId }
    WithHeader(schema?.name ?: route.schemaId) {
        val config by viewModel.config.collectAsStateWithLifecycle()
        RimeSchemaScreen(
            schemaId = route.schemaId,
            schema = schema,
            config = config,
            onSelect = {
                if (!rimeViewModel.selectSchema(route.schemaId)) false
                else {
                    val ready = rimeViewModel.schemas.value as? RimeSchemaState.Ready
                    if (ready != null) syncInstalledProfiles(ready)
                    val id = "rime:${route.schemaId}"
                    Profiles.update(id) { it.copy(enabled = true) } && Profiles.activate(id)
                }
            },
            onOpenProfiles = { if (!popTo(SettingsRoute.Profiles)) navigate(SettingsRoute.Profiles) },
            onSelected = { pop() },
            onEditConfig = { navigate(SettingsRoute.RimeFile(route.schemaId + ".custom.yaml")) }
        )
    }
}
