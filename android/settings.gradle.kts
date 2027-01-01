pluginManagement {
    includeBuild("build-logic")
    repositories {
        exclusiveContent {
            forRepository {
                maven {
                    url = uri(providers.gradleProperty("fuyaoRepository").orNull
                        ?: rootDir.resolve("../../FuyaoUI/build/repository"))
                }
            }
            filter {
                includeModule("ing.fuyaoskyrocket.ui.apk", "ing.fuyaoskyrocket.ui.apk.gradle.plugin")
                includeModule("ing.fuyaoskyrocket.ui", "fuyao-apk")
            }
        }
        gradlePluginPortal()
        google()
        mavenCentral()
    }
}

@Suppress("UnstableApiUsage")
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        exclusiveContent {
            forRepository {
                maven {
                    url = uri(providers.gradleProperty("fuyaoRepository").orNull
                        ?: rootDir.resolve("../../FuyaoUI/build/repository"))
                }
            }
            filter { includeGroup("ing.fuyaoskyrocket.ui") }
        }

        google()
        mavenCentral()
    }
}

rootProject.name = "FuyaoKeyboard"

include(":codegen")
include(":app")
include(":skins:core", ":skins:classic", ":skins:gboard-pro", ":skins:apple")
