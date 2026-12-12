/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2026 Fcitx5 for Android Contributors
 */
package ing.fuyaoskyrocket.keyboard.utils

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.provider.Settings
import android.view.inputmethod.InputMethodInfo
import android.view.inputmethod.InputMethodSubtype
import android.widget.Toast
import ing.fuyaoskyrocket.keyboard.BuildConfig
import ing.fuyaoskyrocket.keyboard.R
import org.fcitx.fcitx5.android.input.FcitxInputMethodService
import timber.log.Timber

object InputMethodUtil {

    @JvmField
    val serviceName: String = FcitxInputMethodService::class.java.name

    @JvmField
    val componentName: String =
        ComponentName(appContext, FcitxInputMethodService::class.java).flattenToShortString()

    private fun enabledMethods(): List<InputMethodInfo> = try {
        appContext.inputMethodManager.enabledInputMethodList.filterNotNull()
    } catch (error: RuntimeException) {
        Timber.w(error, "Unable to query enabled keyboards")
        emptyList()
    }

    fun isEnabled() = enabledMethods().any {
        it.packageName == BuildConfig.APPLICATION_ID && it.serviceName == serviceName
    }

    fun isSelected(): Boolean {
        val active = try {
            appContext.inputMethodManager.currentInputMethodInfo
        } catch (error: RuntimeException) {
            Timber.w(error, "Unable to query current keyboard")
            null
        }
        if (active != null) return active.packageName == BuildConfig.APPLICATION_ID && active.serviceName == serviceName
        return try {
            Settings.Secure.getString(appContext.contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD) == componentName
        } catch (_: SecurityException) {
            false
        }
    }

    fun currentSubtypeOrNull(): InputMethodSubtype? = try {
        appContext.inputMethodManager.currentInputMethodSubtype
    } catch (error: RuntimeException) {
        Timber.w(error, "Unable to query current keyboard subtype")
        null
    }

    fun startSettingsActivity(context: Context) {
        try {
            context.startActivity(Intent(Settings.ACTION_INPUT_METHOD_SETTINGS).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            })
        } catch (error: RuntimeException) {
            Timber.w(error, "Input method settings unavailable")
            Toast.makeText(context, R.string.ime_settings_unavailable, Toast.LENGTH_SHORT).show()
        }
    }

    fun showPicker() {
        try {
            appContext.inputMethodManager.showInputMethodPicker()
        } catch (error: RuntimeException) {
            Timber.w(error, "Input method picker unavailable")
            startSettingsActivity(appContext)
        }
    }
}
