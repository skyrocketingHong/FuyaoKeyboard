import com.android.build.api.artifact.SingleArtifact
import com.android.build.api.variant.ApplicationAndroidComponentsExtension
import com.android.build.api.variant.HostTestBuilder
import java.io.File
import java.util.zip.ZipFile

plugins {
    id("ing.fuyaoskyrocket.keyboard.app-convention")
    id("ing.fuyaoskyrocket.keyboard.native-app-convention")
    id("ing.fuyaoskyrocket.keyboard.build-metadata")
    id("ing.fuyaoskyrocket.keyboard.data-descriptor")
    alias(libs.plugins.kotlin.parcelize)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.compose.compiler)
    alias(libs.plugins.ksp)
    id("ing.fuyaoskyrocket.ui.apk") version "27.0.0"
}

fuyaoApk {
    val metadata = project.extensions.getByType<BuildMetadataPlugin.BuildMetadata>()
    revision.set(metadata.commitHash)
    timestamp.set(metadata.timestamp)
    marketingVersion.set(Versions.displayVersionName)
    train.set("1A")
    codeBase.set(270)
    // Installed 27.0 binaries use 27000000. Keep the first train above that value.
    sequenceWidth.set(5)
}

val htpLibraries = file("voice-pack/jniLibs/arm64-v8a")
val textHtp = htpLibraries.resolve("libQnnHtp.so").isFile &&
    htpLibraries.resolve("libQnnHtpPrepare.so").isFile && file("voice-pack/include/QNN/QnnInterface.h").isFile

android {
    namespace = "ing.fuyaoskyrocket.keyboard"

    defaultConfig {
        buildConfigField("String", "MARKETING_VERSION", "\"${Versions.displayVersionName}\"")
        buildConfigField("String", "MIUIX_VERSION", "\"${libs.versions.miuix.get()}\"")
        @Suppress("UnstableApiUsage")
        externalNativeBuild {
            cmake {
                targets("fuyao-rime", "fuyao-text", "fuyao-projection")
                arguments("-DFUYAO_QNN_HTP=${if (textHtp) "ON" else "OFF"}")
            }
        }
    }

    // Keep the default app identity separate from the HyperOS-specific identity.
    flavorDimensions += listOf("identity", "voiceDelivery")
    productFlavors {
        create("lite") { dimension = "voiceDelivery" }
        create("universal") { dimension = "voiceDelivery" }
        create("fuyao") {
            dimension = "identity"
            applicationId = "ing.fuyaoskyrocket.keyboard"
        }
        create("miui") {
            dimension = "identity"
            applicationId = "com.baidu.input_mi"
        }
    }

    sourceSets["main"].apply {
        jniLibs.srcDir("voice-pack/jniLibs")
        assets.srcDir("voice-pack/assets")
        assets.srcDir("src/voice/assets")
    }
    // Qualcomm DSP skels are Hexagon objects and the model digest covers its original bytes.
    packaging.jniLibs.keepDebugSymbols += setOf("**/libQnn*.so", "**/libmodel.so")
    buildFeatures {
        aidl = true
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

// Stage only data consumed by librime. Sync removes stale RimeEngine assets from existing checkouts.
val prepareRimeAssets by tasks.registering(Sync::class) {
    into("src/main/assets/usr")
    into("share/rime-data") {
        from("src/main/cpp/rime") { include("default.yaml") }
        from("src/main/cpp/rime/rime-prelude") { include("*.yaml") }
    }
    from("src/main/cpp/prebuilt/opencc/data") { into("share/opencc") }
}

tasks.named("generateDataDescriptor") { dependsOn(prepareRimeAssets) }
// The shared copy lint scans packaged JSON, including the generated asset index.
tasks.named("lintFuyaoCopy") { dependsOn("generateDataDescriptor") }

extensions.configure<ApplicationAndroidComponentsExtension> {
    // A checkout without the optional signed delivery inputs can still build Lite for CPU.
    val pack = htpLibraries
    val hasRuntime = pack.resolve("libQnnHtp.so").isFile
    val hasModel = pack.resolve("libmodel.so").isFile
    beforeVariants(selector().withFlavor("voiceDelivery" to "universal")) {
        it.enable = hasRuntime && hasModel
    }
    beforeVariants(selector().withName("fuyaoLiteRelease")) { variant ->
        variant.hostTests.getValue(HostTestBuilder.UNIT_TEST_TYPE).enable = true
    }

    onVariants { variant ->
        val lite = ("voiceDelivery" to "lite") in variant.productFlavors
        if (lite) {
            variant.packaging.jniLibs.excludes.add("**/libmodel.so")
            if (!textHtp) variant.packaging.jniLibs.excludes.add("**/libQnnHtpPrepare.so")
        }
        val apkDirectory = variant.artifacts.get(SingleArtifact.APK)
        val apkLoader = variant.artifacts.getBuiltArtifactsLoader()
        val variantName = variant.name.replaceFirstChar { it.uppercaseChar() }
        val verify = tasks.register("verify${variantName}NativeLibraries") {
            group = "verification"
            inputs.dir(apkDirectory)
            inputs.property("hasRuntime", hasRuntime)
            inputs.property("textHtp", textHtp)
            doLast {
                val apks = checkNotNull(apkLoader.load(apkDirectory.get())) {
                    "Could not read packaged APK metadata for $variantName"
                }.elements
                check(apks.isNotEmpty()) { "No packaged APKs for $variantName" }
                val required = listOf("libc++_shared.so", "libfuyao-text.so", "libfuyao-projection.so",
                    "libsherpa-onnx-jni.so", "libonnxruntime.so")
                for (apk in apks) {
                    val file = File(apk.outputFile)
                    ZipFile(file).use { contents ->
                        val abi = "lib/arm64-v8a/"
                        val arm64 = contents.getEntry(abi + "libfuyao-rime.so") != null
                        check((contents.getEntry(abi + "libmodel.so") != null) == (!lite && arm64)) {
                            "Incorrect voice delivery in ${file.name}"
                        }
                        check((contents.getEntry(abi + "libQnnHtpPrepare.so") != null) == (arm64 && (!lite || textHtp))) {
                            "Incorrect QNN graph compiler in ${file.name}"
                        }
                        check(contents.entries().asSequence().none {
                            it.name.endsWith(".onnx") || it.name.endsWith("/model.bin") ||
                                it.name == "assets/voice/tokens.txt"
                        }) { "Downloadable model data in ${file.name}" }
                        if (hasRuntime && arm64) {
                            val qnn = listOf("libQnnHtp.so", "libQnnSystem.so") +
                                listOf(68, 69, 73, 75, 79, 81).flatMap { listOf("libQnnHtpV${it}Stub.so", "libQnnHtpV${it}Skel.so") }
                            check(qnn.all { contents.getEntry(abi + it) != null }) { "Incomplete QNN runtime in ${file.name}" }
                        }
                        check(contents.entries().asSequence().none { it.name.contains("/libFcitx5") }) {
                            "${file.name} still contains the legacy engine"
                        }
                        check(contents.entries().asSequence().none {
                            it.name.startsWith("assets/") && (it.name.endsWith(".schema.yaml") ||
                                it.name.endsWith(".dict.yaml") || it.name.endsWith("/essay.txt"))
                        }) { "${file.name} contains a bundled Rime schema or dictionary" }
                        for (asset in listOf("rime-data/default.yaml", "rime-data/punctuation.yaml", "opencc/t2s.json")) {
                            check(contents.getEntry("assets/usr/share/$asset") != null) { "${file.name} is missing $asset" }
                        }
                        val entries = contents.entries().asSequence().filter {
                            it.name.startsWith("lib/") && it.name.endsWith("/libfuyao-rime.so")
                        }.toList()
                        val split = apk.filters.firstOrNull { it.filterType.name == "ABI" }?.identifier
                        val expected = split?.let { setOf(it) } ?: Versions.supportedABIs
                        check(entries.map { it.name.split('/')[1] }.toSet() == expected) {
                            "Unexpected Rime architectures in ${file.name}"
                        }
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
    debugImplementation("ing.fuyaoskyrocket.ui:diagnostics:27.0.0")
    add("debugUnsignedImplementation", "ing.fuyaoskyrocket.ui:diagnostics:27.0.0")
    implementation("ing.fuyaoskyrocket.ui:liquidglass:27.0.0")
    implementation("ing.fuyaoskyrocket.ui:alwave:27.0.0")
    implementation(project(":skins:core"))
    implementation(project(":skins:classic"))
    implementation(project(":skins:gboard-pro"))
    implementation(project(":skins:apple"))
    implementation(libs.commons.compress)
    ksp(project(":codegen"))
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
    implementation(libs.miuix.ui)
    implementation(libs.miuix.preference)
    implementation(libs.miuix.blur)
    implementation(libs.miuix.material)
    implementation(libs.miuix.glass)
    implementation(libs.miuix.icons.symbol)
    implementation(libs.activity.compose)
    implementation(libs.lifecycle.runtime.compose)
    implementation(libs.lifecycle.viewmodel.compose)
    implementation(libs.androidx.paging)
    implementation(libs.androidx.fragment)
    implementation(libs.androidx.recyclerview)
    ksp(libs.androidx.room.compiler)
    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    implementation(libs.androidx.room.paging)
    implementation(libs.androidx.startup)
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


// Preserve the original identity-level build commands.
tasks.register("testFuyaoReleaseUnitTest") { dependsOn("testFuyaoLiteReleaseUnitTest") }
listOf("Fuyao", "Miui").forEach { identity ->
    tasks.register("assemble${identity}Release") {
        dependsOn(tasks.matching { it.name == "assemble${identity}LiteRelease" || it.name == "assemble${identity}UniversalRelease" })
    }
}
