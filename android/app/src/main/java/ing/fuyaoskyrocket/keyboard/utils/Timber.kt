/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2025 Fcitx5 for Android Contributors
 */

package ing.fuyaoskyrocket.keyboard.utils

import android.util.Log
import timber.log.Timber
import ing.fuyaoskyrocket.keyboard.data.prefs.AppPrefs

class VerboseTree : Timber.DebugTree() {
    override fun log(priority: Int, tag: String?, message: String, t: Throwable?) {
        if (AppPrefs.getInstance().internal.liveLog.getValue())
            Log.println(priority, "FuyaoKeyboard", safeEvent(message, t != null))
    }
}

class ConciseTree : Timber.Tree() {
    // "tag" is only available when calling with Timber.tag().log(), which we didn't
    override fun log(priority: Int, tag: String?, message: String, t: Throwable?) {
        if (priority < Log.INFO) return
        if (AppPrefs.getInstance().internal.liveLog.getValue())
            Log.println(priority, "FuyaoKeyboard", safeEvent(message, t != null))
    }
}

fun Timber.Forest.setupForest(verbose: Boolean) {
    if (treeCount > 0) {
        uprootAll()
    }
    plant(if (verbose) VerboseTree() else ConciseTree())
}
