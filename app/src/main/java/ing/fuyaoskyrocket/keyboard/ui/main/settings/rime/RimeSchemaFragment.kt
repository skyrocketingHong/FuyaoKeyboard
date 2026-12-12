/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 FuyaoKeyboard Contributors
 */

package ing.fuyaoskyrocket.keyboard.ui.main.settings.rime

import androidx.compose.runtime.Composable
import ing.fuyaoskyrocket.keyboard.R
import androidx.compose.runtime.getValue
import androidx.fragment.app.activityViewModels
import androidx.fragment.app.viewModels
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.navigation.fragment.findNavController
import ing.fuyaoskyrocket.keyboard.rime.RimeSchemaState
import ing.fuyaoskyrocket.keyboard.rime.ui.RimeSchemaScreen
import ing.fuyaoskyrocket.keyboard.rime.ui.RimeSchemaViewModel
import ing.fuyaoskyrocket.keyboard.rime.ui.RimeViewModel
import ing.fuyaoskyrocket.keyboard.ui.compose.ComposeFragment
import ing.fuyaoskyrocket.keyboard.ui.main.settings.SettingsRoute
import ing.fuyaoskyrocket.keyboard.utils.lazyRoute
import ing.fuyaoskyrocket.keyboard.utils.navigateWithAnim

/** [SettingsRoute.RimeSchema]: the details of one schema. The toolbar shows the schema name. */
class RimeSchemaFragment : ComposeFragment(R.string.rime_schema) {

    private val route by lazyRoute<SettingsRoute.RimeSchema>()

    private val rimeViewModel: RimeViewModel by activityViewModels()
    private val viewModel: RimeSchemaViewModel by viewModels {
        viewModelFactory { initializer { RimeSchemaViewModel(route.schemaId) } }
    }

    @Composable
    override fun pageTitle(): String {
        val state by rimeViewModel.schemas.collectAsStateWithLifecycle()
        return (state as? RimeSchemaState.Ready)?.available
            ?.firstOrNull { it.schemaId == route.schemaId }?.name ?: route.schemaId
    }

    @Composable
    override fun Content() {
        val schemas by rimeViewModel.schemas.collectAsStateWithLifecycle()
        val config by viewModel.config.collectAsStateWithLifecycle()
        val schema = (schemas as? RimeSchemaState.Ready)?.available
            ?.firstOrNull { it.schemaId == route.schemaId }
        RimeSchemaScreen(
            schemaId = route.schemaId,
            schema = schema,
            config = config,
            onSelect = { rimeViewModel.selectSchema(route.schemaId) },
            onSelected = { findNavController().popBackStack() },
            onEditConfig = { navigateWithAnim(SettingsRoute.RimeFile(route.schemaId + ".custom.yaml")) }
        )
    }
}
