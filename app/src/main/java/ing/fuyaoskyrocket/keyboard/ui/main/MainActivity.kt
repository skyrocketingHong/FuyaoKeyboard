/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2025 Fcitx5 for Android Contributors
 */
package ing.fuyaoskyrocket.keyboard.ui.main

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.view.inputmethod.InputMethodInfo
import ing.fuyaoskyrocket.keyboard.ui.compose.drawBehindSystemBars
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import androidx.appcompat.app.AppCompatActivity
import androidx.navigation.NavController
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.fragment.NavHostFragment
import ing.fuyaoskyrocket.keyboard.BuildConfig
import ing.fuyaoskyrocket.keyboard.R
import ing.fuyaoskyrocket.keyboard.data.prefs.AppPrefs
import ing.fuyaoskyrocket.keyboard.ui.main.settings.SettingsRoute
import ing.fuyaoskyrocket.keyboard.ui.setup.SetupActivity
import ing.fuyaoskyrocket.keyboard.utils.navigateWithAnim
import ing.fuyaoskyrocket.keyboard.utils.parcelable
import ing.fuyaoskyrocket.keyboard.utils.startActivity

/** Android opens this component from the input method list without a launcher category. */
class ImeSettingsActivity : MainActivity()

open class MainActivity : AppCompatActivity() {

    private lateinit var navController: NavController

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        drawBehindSystemBars()
        setContentView(R.layout.activity_main)
        val host = supportFragmentManager.findFragmentById(R.id.nav_host_fragment) as NavHostFragment
        navController = host.navController
        navController.graph = SettingsRoute.createGraph(navController)
        if (savedInstanceState == null) processIntent(intent)
        if (this !is ImeSettingsActivity && intent?.hasCategory(Intent.CATEGORY_LAUNCHER) == true) checkNotificationPermission()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        processIntent(intent)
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
                if (route !in listOf(SettingsRoute.VirtualKeyboard, SettingsRoute.Rime)) return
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
            MaterialAlertDialogBuilder(this)
                .setIconAttribute(android.R.attr.alertDialogIcon)
                .setTitle(R.string.notification_permission_title)
                .setMessage(R.string.notification_permission_message)
                .setNegativeButton(R.string.i_do_not_need_it) { _, _ ->
                    // do not ask again if user denied the request
                    needNotifications = false
                }
                .setPositiveButton(R.string.grant_permission) { _, _ ->
                    requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 0)
                }
                .show()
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
