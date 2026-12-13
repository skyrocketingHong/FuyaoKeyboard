pluginManagement {
    includeBuild("build-logic")
    repositories {
        gradlePluginPortal()
        google()
        mavenCentral()
    }
}

@Suppress("UnstableApiUsage")
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
    }
}

rootProject.name = "FuyaoKeyboard"

include(":codegen")
include(":app")
include(":skins:core", ":skins:classic", ":skins:gboard-pro", ":skins:apple")
include(":alwave")
project(":alwave").projectDir = file("../AppleLikeWavesKotlin")
