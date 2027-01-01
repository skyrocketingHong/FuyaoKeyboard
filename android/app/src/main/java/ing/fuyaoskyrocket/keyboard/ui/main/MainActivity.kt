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
import androidx.navigation.NavController
import androidx.navigation.compose.rememberNavController
import androidx.compose.runtime.LaunchedEffect
import ing.fuyaoskyrocket.keyboard.ui.compose.settingsCatalog
import ing.fuyaoskyrocket.keyboard.ui.compose.settingsDefaults
import ing.fuyaoskyrocket.keyboard.ui.main.settings.keyboardPages
import ing.fuyaoskyrocket.ui.FuyaoAppearanceHost
import ing.fuyaoskyrocket.ui.FuyaoSystemBars
import ing.fuyaoskyrocket.ui.FuyaoThemeReveal
import ing.fuyaoskyrocket.ui.app.FuyaoNavHost
import ing.fuyaoskyrocket.ui.app.SettingsPages
import ing.fuyaoskyrocket.ui.glass.FuyaoGlassNavigation
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.toRoute
import ing.fuyaoskyrocket.keyboard.BuildConfig
import ing.fuyaoskyrocket.keyboard.R
import ing.fuyaoskyrocket.keyboard.data.prefs.AppPrefs
import ing.fuyaoskyrocket.keyboard.data.prefs.DialogButtons
import ing.fuyaoskyrocket.keyboard.profiles.Profiles
import ing.fuyaoskyrocket.keyboard.profiles.nativeMethods
import ing.fuyaoskyrocket.keyboard.nativeime.NativeLexicons
import ing.fuyaoskyrocket.keyboard.profiles.refreshInstalledProfiles
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.combine
import ing.fuyaoskyrocket.keyboard.rime.update.RimeUpdateService
import ing.fuyaoskyrocket.keyboard.rime.update.UpdateState
import ing.fuyaoskyrocket.keyboard.rime.update.ui.FirstInstallScreen
import ing.fuyaoskyrocket.keyboard.rime.update.ui.UpdateViewModel
import ing.fuyaoskyrocket.keyboard.ui.compose.SettingsTheme
import ing.fuyaoskyrocket.keyboard.ui.compose.appearanceStore
import ing.fuyaoskyrocket.keyboard.ui.compose.LocalPageHeader
import ing.fuyaoskyrocket.keyboard.ui.compose.PageHeader
import ing.fuyaoskyrocket.keyboard.ui.compose.drawBehindSystemBars
import ing.fuyaoskyrocket.keyboard.ui.compose.hostedDialog
import ing.fuyaoskyrocket.keyboard.ui.main.settings.SettingsRoute
import ing.fuyaoskyrocket.keyboard.ui.main.settings.behavior.UserDataViewModel
import ing.fuyaoskyrocket.keyboard.ui.main.settings.behavior.InitialRestore
import ing.fuyaoskyrocket.keyboard.ui.main.settings.behavior.PhraseShortcut
import ing.fuyaoskyrocket.keyboard.ui.setup.SetupActivity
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

    override fun onCreate(savedInstanceState: Bundle?) {
        val store = getSharedPreferences("app_theme", MODE_PRIVATE)
        FuyaoSplashScreen(store, savedInstanceState)
        super.onCreate(savedInstanceState)
        drawBehindSystemBars()
        setContentView(R.layout.activity_main)
        hasPendingIntent = savedInstanceState == null
        lifecycleScope.launch {
            val nativeReady = withContext(Dispatchers.IO) { Profiles.current()?.native == true }
            val rimeReady = !nativeReady && refreshInstalledProfiles()
            val needsInstall = !nativeReady && !rimeReady && withContext(Dispatchers.IO) {
                // A dictionary is published atomically before its settings, and can outlive
                // a restore of older settings. Recover it without asking for the file again.
                if (Profiles.current() == null && nativeMethods.any(NativeLexicons::available)) {
                    Profiles.installed(nativeMethods)
                }
                !Profiles.hasResources()
            }
            findViewById<View>(R.id.schema_check).isVisible = false
            if (needsInstall) {
                val install = findViewById<ComposeView>(R.id.schema_install)
                install.isVisible = true
                install.setContent {
                    SettingsTheme {
                        val title = stringResource(R.string.input_setup)
                        CompositionLocalProvider(LocalPageHeader provides PageHeader(title, null)) {
                            ing.fuyaoskyrocket.keyboard.ui.compose.KeyboardPreferences {
                                InitialRestore(backup) { restore ->
                                    FirstInstallScreen(installer, restore) { Content() }
                                }
                            }
                        }
                    }
                }
                combine(Profiles.revision, RimeUpdateService.manager.state) { _, update -> update }.first { update ->
                    Profiles.hasResources() || (update is UpdateState.Success && refreshInstalledProfiles())
                }
                install.isVisible = false
                install.disposeComposition()
            }
            val hasReport = backup.pendingReport()
            val host = findViewById<ComposeView>(R.id.settings_host)
            host.isVisible = true
            val preferences = appearanceStore()
            host.setContent {
                val controller = rememberNavController()
                FuyaoAppearanceHost(preferences, settingsCatalog, settingsDefaults) { appearance, change ->
                    FuyaoSystemBars(window)
                    FuyaoGlassNavigation {
                        val shared = SettingsPages(controller, preferences, settingsCatalog, appearance, change,
                            about = keyboardAbout(), appIcons = keyboardAppIcons())
                        FuyaoThemeReveal {
                            FuyaoNavHost(controller, SettingsRoute.Index) {
                                keyboardPages(this@MainActivity, controller, shared)
                            }
                        }
                    }
                }
                LaunchedEffect(controller) {
                    controller.currentBackStackEntryFlow.first()
                    lifecycle.withResumed {
                        navController = controller
                        if (hasReport && controller.currentDestination?.route == SettingsRoute.Index)
                            controller.navigate(SettingsRoute.Backup())
                        else if (hasPendingIntent || needsInstall) processIntent(intent)
                        hasPendingIntent = false
                        if (this@MainActivity !is ImeSettingsActivity && intent?.hasCategory(Intent.CATEGORY_LAUNCHER) == true) {
                            checkNotificationPermission()
                        }
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (::navController.isInitialized) processIntent(intent) else hasPendingIntent = true
    }

    private inline fun <reified T : SettingsRoute> hasEntry(): Boolean = try {
        navController.getBackStackEntry<T>()
        true
    } catch (_: IllegalArgumentException) {
        false
    }

    private fun hasGlassEditor(): Boolean = try {
        navController.getBackStackEntry("fuyaoui/glass")
        true
    } catch (_: IllegalArgumentException) {
        false
    }

    private fun returnToIndexIfSafe() {
        // A shortcut may already cover an editor. Keep the whole stack, including other drafts above it.
        if (hasEntry<SettingsRoute.NativeDictionary>() || hasEntry<SettingsRoute.Profile>() || hasEntry<SettingsRoute.RimeFile>() || hasEntry<SettingsRoute.Phrases>() ||
            hasEntry<SettingsRoute.Backup>() || hasEntry<SettingsRoute.LearningTransfer>() || hasGlassEditor()) return
        navController.popBackStack(SettingsRoute.Index, false)
    }

    private fun processIntent(intent: Intent?) {
        if (this is ImeSettingsActivity && intent?.action != InputMethodInfo.ACTION_IME_LANGUAGE_SETTINGS) {
            returnToIndexIfSafe()
            return
        }
        val action = intent?.action ?: return
        when (action) {
            Intent.ACTION_MAIN -> if (intent.hasCategory(Intent.CATEGORY_LAUNCHER) && SetupActivity.shouldShowUp()) {
                startActivity<SetupActivity>()
            }
            InputMethodInfo.ACTION_IME_LANGUAGE_SETTINGS -> {
                if (navController.currentDestination?.route == SettingsRoute.Index) {
                    navController.navigate(SettingsRoute.Profiles)
                }
            }
            Intent.ACTION_RUN -> {
                val route = runCatching { intent.parcelable<SettingsRoute>(EXTRA_SETTINGS_ROUTE) }.getOrNull() ?: return
                if (route is SettingsRoute.NativeDictionary) {
                    if (route.method !in ing.fuyaoskyrocket.keyboard.lm.wordLanguages) return
                    val current = navController.currentBackStackEntry
                    if (current == null || !current.destination.hasRoute<SettingsRoute.NativeDictionary>() ||
                        current.toRoute<SettingsRoute.NativeDictionary>() != route) navController.navigate(route)
                    return
                }
                if (route !is SettingsRoute.Phrases &&
                    route !in listOf(SettingsRoute.VirtualKeyboard, SettingsRoute.Typing, SettingsRoute.Rime, SettingsRoute.Profiles,
                        SettingsRoute.Voice, SettingsRoute.InputModel)) return
                val current = navController.currentBackStackEntry
                if (current != null && current.destination.hasRoute(route::class)) {
                    if (route !is SettingsRoute.Phrases) return
                    if (current.toRoute<SettingsRoute.Phrases>() == route) {
                        if (route.add || route.editKey != null) current.savedStateHandle[PhraseShortcut] = true
                        return
                    }
                }
                returnToIndexIfSafe()
                // A pinned Rime shortcut opens its resource tools within the profile hierarchy.
                if (route == SettingsRoute.Rime && navController.currentDestination?.route == SettingsRoute.Index) {
                    navController.navigate(SettingsRoute.Profiles)
                }
                navController.navigate(route)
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
