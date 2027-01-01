import org.gradle.accessors.dm.LibrariesForLibs

plugins {
    `kotlin-dsl`
    kotlin("plugin.serialization") version embeddedKotlinVersion
    `java-gradle-plugin`
}

group = "ing.fuyaoskyrocket.keyboard.build_logic"

dependencies {
    compileOnly(libs.android.gradlePlugin)
    compileOnly(libs.kotlin.gradlePlugin)
    compileOnly(libs.aboutlibraries.plugin)
    implementation(libs.kotlinx.serialization.json)
    // A workaround to enable version catalog usage in the convention plugin,
    // see https://github.com/gradle/gradle/issues/15383#issuecomment-779893192
    implementation(files(LibrariesForLibs::class.java.protectionDomain.codeSource.location))
}

gradlePlugin {
    plugins {
        register("androidBaseConvention") {
            id = "ing.fuyaoskyrocket.keyboard.android-base"
            implementationClass = "AndroidBaseConventionPlugin"
        }
        register("androidAppConvention") {
            id = "ing.fuyaoskyrocket.keyboard.app-convention"
            implementationClass = "AndroidAppConventionPlugin"
        }
        register("buildMetadata") {
            id = "ing.fuyaoskyrocket.keyboard.build-metadata"
            implementationClass = "BuildMetadataPlugin"
        }
        register("dataDescriptor") {
            id = "ing.fuyaoskyrocket.keyboard.data-descriptor"
            implementationClass = "DataDescriptorPlugin"
        }
        register("nativeAppConvention") {
            id = "ing.fuyaoskyrocket.keyboard.native-app-convention"
            implementationClass = "NativeAppConventionPlugin"
        }
    }
}
