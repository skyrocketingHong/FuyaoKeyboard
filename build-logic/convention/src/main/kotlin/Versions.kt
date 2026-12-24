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

    // Canonical product version. The shared APK plugin derives display and build identifiers.
    const val baseVersionName = "27.2.0"

    val supportedABIs = setOf("arm64-v8a", "armeabi-v7a", "x86", "x86_64")
}
