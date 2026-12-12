import com.android.build.api.artifact.SingleArtifact
import com.android.build.api.variant.ApplicationAndroidComponentsExtension
import com.android.build.api.variant.HostTestBuilder
import java.io.File
import java.util.zip.ZipFile

plugins {
    id("org.fcitx.fcitx5.android.app-convention")
    id("org.fcitx.fcitx5.android.native-app-convention")
    id("org.fcitx.fcitx5.android.build-metadata")
    id("org.fcitx.fcitx5.android.data-descriptor")
    id("org.fcitx.fcitx5.android.fcitx-component")
    alias(libs.plugins.kotlin.parcelize)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.compose.compiler)
    alias(libs.plugins.ksp)
}

android {
    namespace = "org.fcitx.fcitx5.android"

    defaultConfig {
        @Suppress("UnstableApiUsage")
        externalNativeBuild {
            cmake {
                targets(
                    // jni
                    "native-lib",
                    // copy fcitx5 built-in addon libraries
                    "copy-fcitx5-modules",
                    // android specific modules
                    "androidfrontend",
                    "androidkeyboard",
                    "androidnotification",
                    // rime addon, built as part of the app
                    "rime"
                )
            }
        }
    }

    // Keep the default app identity separate from the HyperOS-specific identity.
    flavorDimensions += "identity"
    productFlavors {
        create("fuyao") {
            dimension = "identity"
            applicationId = "ing.fuyaoskyrocket.keyboard"
        }
        create("miui") {
            dimension = "identity"
            applicationId = "com.baidu.input_mi"
        }
    }

    buildFeatures {
        viewBinding = true
        resValues = true
        compose = true
    }

    buildTypes {
        release {
            resValue("mipmap", "app_icon", "@mipmap/ic_launcher")
            resValue("mipmap", "app_icon_round", "@mipmap/ic_launcher_round")
            resValue("string", "app_name", "@string/app_name_release")
            proguardFile("proguard-rules.pro")
        }
        getByName("releaseUnsigned") {
            resValue("mipmap", "app_icon", "@mipmap/ic_launcher")
            resValue("mipmap", "app_icon_round", "@mipmap/ic_launcher_round")
            resValue("string", "app_name", "@string/app_name_release_unsigned")
            proguardFile("proguard-rules.pro")
        }
        debug {
            resValue("mipmap", "app_icon", "@mipmap/ic_launcher")
            resValue("mipmap", "app_icon_round", "@mipmap/ic_launcher_round")
            resValue("string", "app_name", "@string/app_name_debug")
        }
        getByName("debugUnsigned") {
            resValue("mipmap", "app_icon", "@mipmap/ic_launcher")
            resValue("mipmap", "app_icon_round", "@mipmap/ic_launcher_round")
            resValue("string", "app_name", "@string/app_name_debug_unsigned")
        }
    }

    androidResources {
        @Suppress("UnstableApiUsage")
        generateLocaleConfig = true
    }
}

generateDataDescriptor {
    symlinks.put("usr/share/rime-data/opencc", "usr/share/opencc")
}

fcitxComponent {
    includeLibs = listOf("fcitx5")
    excludePaths = listOf(
        "addon/quickphrase.conf", "addon/spell.conf", "addon/unicode.conf",
        "data/quickphrase.d", "spell", "unicode"
    ).map { "usr/share/fcitx5/$it" }
    installPrebuiltAssets = true
}

extensions.configure<ApplicationAndroidComponentsExtension> {
    beforeVariants(selector().withName("fuyaoRelease")) { variant ->
        variant.hostTests.getValue(HostTestBuilder.UNIT_TEST_TYPE).enable = true
    }

    onVariants { variant ->
        val apkDirectory = variant.artifacts.get(SingleArtifact.APK)
        val apkLoader = variant.artifacts.getBuiltArtifactsLoader()
        val variantName = variant.name.replaceFirstChar { it.uppercaseChar() }
        val verify = tasks.register("verify${variantName}NativeLibraries") {
            group = "verification"
            inputs.dir(apkDirectory)
            doLast {
                val apks = checkNotNull(apkLoader.load(apkDirectory.get())) {
                    "Could not read packaged APK metadata for $variantName"
                }.elements
                check(apks.isNotEmpty()) { "No packaged APKs for $variantName" }
                val required = listOf("libFcitx5Core.so", "libFcitx5Config.so", "libFcitx5Utils.so", "librime.so")
                for (apk in apks) {
                    val file = File(apk.outputFile)
                    ZipFile(file).use { contents ->
                        val entries = contents.entries().asSequence().filter {
                            it.name.startsWith("lib/") && it.name.endsWith("/libnative-lib.so")
                        }.toList()
                        check(entries.isNotEmpty()) { "${file.name} is missing libnative-lib.so" }
                        for (entry in entries) {
                            val directory = entry.name.substringBeforeLast('/')
                            val missing = required.filter { contents.getEntry("$directory/$it") == null }
                            check(missing.isEmpty()) {
                                "${file.name} $directory is missing ${missing.joinToString()}"
                            }
                        }
                    }
                }
            }
        }
        tasks.matching { it.name == "assemble$variantName" }.configureEach {
            dependsOn(verify)
        }
    }
}

ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
}

dependencies {
    ksp(project(":codegen"))
    implementation(project(":lib:fcitx5"))
    implementation(libs.kotlinx.coroutines)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.androidx.activity)
    implementation(libs.androidx.appcompat)
    implementation(libs.androidx.autofill)
    implementation(libs.androidx.constraintlayout)
    implementation(libs.androidx.coordinatorlayout)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.viewmodel)
    implementation(libs.androidx.lifecycle.livedata)
    implementation(libs.androidx.lifecycle.runtime)
    implementation(libs.androidx.lifecycle.common)
    implementation(libs.androidx.lifecycle.service)
    implementation(libs.androidx.navigation.fragment)
    implementation(libs.androidx.navigation.ui)
    // Compose versions come from the BOM
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.foundation)
    implementation(libs.compose.material3)
    implementation(libs.compose.material.icons.core)
    implementation(libs.activity.compose)
    implementation(libs.lifecycle.runtime.compose)
    implementation(libs.lifecycle.viewmodel.compose)
    implementation(libs.androidx.paging)
    implementation(libs.androidx.preference)
    implementation(libs.androidx.recyclerview)
    ksp(libs.androidx.room.compiler)
    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    implementation(libs.androidx.room.paging)
    implementation(libs.androidx.startup)
    implementation(libs.androidx.viewpager2)
    implementation(libs.material)
    implementation(libs.arrow.core)
    implementation(libs.arrow.functions)
    implementation(libs.imagecropper)
    implementation(libs.flexbox)
    implementation(libs.dependency)
    implementation(libs.timber)
    implementation(libs.splitties.bitflags)
    implementation(libs.splitties.dimensions)
    implementation(libs.splitties.resources)
    implementation(libs.splitties.views.dsl)
    implementation(libs.splitties.views.dsl.appcompat)
    implementation(libs.splitties.views.dsl.constraintlayout)
    implementation(libs.splitties.views.dsl.coordinatorlayout)
    implementation(libs.splitties.views.dsl.recyclerview)
    implementation(libs.splitties.views.recyclerview)
    implementation(libs.aboutlibraries.core)
    testImplementation(libs.junit)
}

configurations {
    all {
        // remove Baseline Profile Installer or whatever it is...
        exclude(group = "androidx.profileinstaller", module = "profileinstaller")
        // remove unwanted splitties libraries...
        exclude(group = "com.louiscad.splitties", module = "splitties-appctx")
        exclude(group = "com.louiscad.splitties", module = "splitties-systemservices")
    }
}
