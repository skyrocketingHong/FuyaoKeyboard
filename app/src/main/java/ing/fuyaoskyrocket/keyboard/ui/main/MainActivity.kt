/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2025 Fcitx5 for Android Contributors
 */
package ing.fuyaoskyrocket.keyboard.ui.main

import ing.fuyaoskyrocket.ui.FuyaoSplashScreen
import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.view.View
import android.view.inputmethod.InputMethodInfo
import androidx.activity.viewModels
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.res.stringResource
import androidx.core.view.isVisible
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.withResumed
import androidx.navigationevent.NavigationEventDispatcher
import androidx.navigation.NavController
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.fragment.NavHostFragment
import ing.fuyaoskyrocket.keyboard.BuildConfig
import ing.fuyaoskyrocket.keyboard.R
import ing.fuyaoskyrocket.keyboard.data.prefs.AppPrefs
import ing.fuyaoskyrocket.keyboard.data.prefs.DialogButtons
import ing.fuyaoskyrocket.keyboard.rime.RimeRepository
import ing.fuyaoskyrocket.keyboard.rime.update.RimeUpdateService
import ing.fuyaoskyrocket.keyboard.rime.update.UpdateState
import ing.fuyaoskyrocket.keyboard.rime.update.ui.FirstInstallScreen
import ing.fuyaoskyrocket.keyboard.rime.update.ui.UpdateViewModel
import ing.fuyaoskyrocket.keyboard.ui.compose.SettingsTheme
import ing.fuyaoskyrocket.keyboard.ui.compose.appearanceStore
import ing.fuyaoskyrocket.keyboard.ui.compose.keyboardAppearance
import ing.fuyaoskyrocket.ui.BackAnimation
import ing.fuyaoskyrocket.ui.app.PageBackInput
import ing.fuyaoskyrocket.keyboard.ui.compose.LocalPageHeader
import ing.fuyaoskyrocket.keyboard.ui.compose.PageHeader
import ing.fuyaoskyrocket.keyboard.ui.compose.drawBehindSystemBars
import ing.fuyaoskyrocket.keyboard.ui.compose.hostedDialog
import ing.fuyaoskyrocket.keyboard.ui.main.settings.SettingsRoute
import ing.fuyaoskyrocket.keyboard.ui.main.settings.behavior.UserDataViewModel
import ing.fuyaoskyrocket.keyboard.ui.main.settings.behavior.InitialRestore
import ing.fuyaoskyrocket.keyboard.ui.setup.SetupActivity
import ing.fuyaoskyrocket.keyboard.utils.navigateWithAnim
import ing.fuyaoskyrocket.keyboard.utils.parcelable
import ing.fuyaoskyrocket.keyboard.utils.startActivity
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/** Android opens this component from the input method list without a launcher category. */
class ImeSettingsActivity : MainActivity()

open class MainActivity : AppCompatActivity() {

    private lateinit var navController: NavController
    private val backup by viewModels<UserDataViewModel>()
    private val installer by viewModels<UpdateViewModel>()
    private var hasPendingIntent = false

    internal var pageBackInput: PageBackInput? = null
        private set

    // The root contains FuyaoSettings, which already remaps its own Compose gestures.
    // Switch inputs only once the destination resumes, never during a preview.
    internal fun updatePageBackInput(detail: Boolean) {
        val appearance = keyboardAppearance(appearanceStore())
        val scale = detail && appearance.style.effects && appearance.motion &&
            appearance.backAnimation == BackAnimation.Scale
        if (scale == (pageBackInput != null)) return
        pageBackInput?.let { navigationEventDispatcher.removeInput(it) }
        pageBackInput = if (scale) PageBackInput(onBackInvokedDispatcher).also {
            navigationEventDispatcher.addInput(it, NavigationEventDispatcher.PRIORITY_DEFAULT)
        } else null
    }

    override fun onDestroy() {
        pageBackInput?.let { navigationEventDispatcher.removeInput(it) }
        pageBackInput = null
        super.onDestroy()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        val store = getSharedPreferences("app_theme", MODE_PRIVATE)
        FuyaoSplashScreen(store, savedInstanceState)
        super.onCreate(savedInstanceState)
        drawBehindSystemBars()
        setContentView(R.layout.activity_main)
        hasPendingIntent = savedInstanceState == null
        lifecycleScope.launch {
            val needsInstall = !RimeRepository.hasUsableSchema()
            findViewById<View>(R.id.schema_check).isVisible = false
            if (needsInstall) {
                val install = findViewById<ComposeView>(R.id.schema_install)
                install.isVisible = true
                install.setContent {
                    SettingsTheme {
                        val title = stringResource(R.string.rime_setup_title)
                        CompositionLocalProvider(LocalPageHeader provides PageHeader(title, null)) {
                            ing.fuyaoskyrocket.keyboard.ui.compose.KeyboardPreferences {
                                InitialRestore(backup) { restore ->
                                    FirstInstallScreen(installer, restore) { Content() }
                                }
                            }
                        }
                    }
                }
                RimeUpdateService.manager.state.first { it is UpdateState.Success && RimeRepository.hasUsableSchema() }
                install.isVisible = false
                install.disposeComposition()
            }
            val hasReport = backup.pendingReport()
            lifecycle.withResumed {
                val host = supportFragmentManager.findFragmentById(R.id.nav_host_fragment) as NavHostFragment
                navController = host.navController
                navController.graph = SettingsRoute.createGraph(navController)
                findViewById<View>(R.id.nav_host_fragment).isVisible = true
                if (hasReport && navController.currentDestination?.hasRoute<SettingsRoute.Index>() == true)
                    navController.navigateWithAnim(SettingsRoute.Backup())
                else if (hasPendingIntent || needsInstall) processIntent(intent)
                if (this@MainActivity !is ImeSettingsActivity && intent?.hasCategory(Intent.CATEGORY_LAUNCHER) == true) {
                    checkNotificationPermission()
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (::navController.isInitialized) processIntent(intent) else hasPendingIntent = true
    }

    private fun processIntent(intent: Intent?) {
        if (this is ImeSettingsActivity && intent?.action != InputMethodInfo.ACTION_IME_LANGUAGE_SETTINGS) {
            // Keep a live editor and its unsaved-change guard intact on a repeated system launch.
            if (navController.currentDestination?.hasRoute<SettingsRoute.RimeFile>() != true) {
                navController.popBackStack(SettingsRoute.Index, false)
            }
            return
        }
        val action = intent?.action ?: return
        when (action) {
            Intent.ACTION_MAIN -> if (intent.hasCategory(Intent.CATEGORY_LAUNCHER) && SetupActivity.shouldShowUp()) {
                startActivity<SetupActivity>()
            }
            InputMethodInfo.ACTION_IME_LANGUAGE_SETTINGS -> {
                if (navController.currentDestination?.hasRoute<SettingsRoute.Index>() == true) {
                    navController.navigateWithAnim(SettingsRoute.Rime)
                }
            }
            Intent.ACTION_RUN -> {
                val route = runCatching { intent.parcelable<SettingsRoute>(EXTRA_SETTINGS_ROUTE) }.getOrNull() ?: return
                if (route !is SettingsRoute.Phrases &&
                    route !in listOf(SettingsRoute.VirtualKeyboard, SettingsRoute.Rime, SettingsRoute.Voice)) return
                // A toolbar shortcut may originate in our own editor. Preserve its draft.
                if (navController.currentDestination?.hasRoute<SettingsRoute.RimeFile>() != true) {
                    navController.popBackStack(SettingsRoute.Index, false)
                }
                navController.navigateWithAnim(route)
            }
        }
    }

    private var needNotifications by AppPrefs.getInstance().internal.needNotifications

    private fun checkNotificationPermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) {
                needNotifications = true
                return
            }
            // do not ask again if user denied the request
            if (!needNotifications) return
            // always show a dialog to explain why we need notification permission,
            // regardless of `shouldShowRequestPermissionRationale(...)`
            hostedDialog(R.string.notification_permission_title, R.string.notification_permission_message) { close ->
                DialogButtons(stringResource(R.string.grant_permission), true,
                    dismiss = { needNotifications = false; close() },
                    cancel = stringResource(R.string.i_do_not_need_it)) {
                    close()
                    requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 0)
                }
            }.show()
        }
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode != 0) return
        // do not ask again if user denied the request
        needNotifications = grantResults.getOrNull(0) == PackageManager.PERMISSION_GRANTED
    }

    companion object {
        const val EXTRA_SETTINGS_ROUTE = "${BuildConfig.APPLICATION_ID}.EXTRA_SETTINGS_ROUTE"
    }

}
