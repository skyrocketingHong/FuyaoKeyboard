// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.ui.main.settings

import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.res.stringResource
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavHostController
import androidx.navigation.toRoute
import ing.fuyaoskyrocket.keyboard.ui.compose.LocalPageHeader
import ing.fuyaoskyrocket.keyboard.ui.compose.PageHeader
import ing.fuyaoskyrocket.keyboard.ui.main.MainActivity

/** Bind actions and arguments to this entry, including during a preview of another folder. */
internal class KeyboardPage(
    val activity: MainActivity,
    private val controller: NavHostController,
    val entry: NavBackStackEntry,
) {
    @Composable
    inline fun <reified T : SettingsRoute> route(): T = remember(entry) { entry.toRoute<T>() }

    fun navigate(target: SettingsRoute) {
        if (controller.currentBackStackEntry === entry) {
            controller.navigate(target)
        }
    }

    /** After adding or copying, Back should return to the ordered profile list. */
    fun openCreatedProfile(id: String) {
        if (controller.currentBackStackEntry !== entry) return
        controller.navigate(SettingsRoute.Profile(id)) {
            popUpTo(entry.destination.id) { inclusive = true }
        }
    }

    fun popTo(target: SettingsRoute): Boolean =
        controller.currentBackStackEntry === entry && controller.popBackStack(target, inclusive = false)

    fun pop() {
        if (controller.currentBackStackEntry === entry) controller.popBackStack()
    }

    @Composable
    fun WithHeader(@StringRes title: Int, content: @Composable () -> Unit) =
        WithHeader(stringResource(title), content)

    @Composable
    fun WithHeader(title: String, content: @Composable () -> Unit) {
        val back: (() -> Unit)? = if (entry.destination.route == SettingsRoute.Index) null else {
            {
                if (controller.currentBackStackEntry === entry) activity.onBackPressedDispatcher.onBackPressed()
            }
        }
        CompositionLocalProvider(LocalPageHeader provides PageHeader(title, back), content = content)
    }
}
