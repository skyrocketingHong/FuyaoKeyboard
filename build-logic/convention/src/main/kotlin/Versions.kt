/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2026 Fcitx5 for Android Contributors
 */

import org.gradle.api.JavaVersion

object Versions {

    val java = JavaVersion.VERSION_11
    const val compileSdk = 37
    const val compileSdkMinor = 2
    const val minSdk = 37
    const val targetSdk = 37

    const val defaultCMake = "3.31.6"
    const val defaultNDK = "28.2.13676358"
    const val defaultBuildTools = "37.0.0"

    // Product version in Y.M.P form: Y is the year tag, M the major and P the patch.
    // NOTE: change baseVersionName to bump version name and version code
    const val baseVersionName = "27.0.0"

    // Version shown to users: the patch segment is dropped while it is 0.
    val displayVersionName: String
        get() {
            val segments = baseVersionName.split('.')
            return if (segments.size == 3 && segments.last() == "0") {
                segments.take(2).joinToString(".")
            } else {
                baseVersionName
            }
        }

    val supportedABIs = setOf("arm64-v8a")
    const val fallbackABI = "arm64-v8a"

    fun calculateVersionCode(abi: String = fallbackABI): Int {
        val (year, major, patch) = baseVersionName.split('.').map { it.toInt() }
        return year * 1_000_000 + major * 10_000 + patch
    }
}
