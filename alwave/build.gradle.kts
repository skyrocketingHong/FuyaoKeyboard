plugins {
    id("com.android.library")
    id("org.jetbrains.kotlin.plugin.compose")
    `maven-publish`
}

group = "ing.fuyaoskyrocket"
version = "0.0.0-SNAPSHOT"

android {
    namespace = "ing.fuyaoskyrocket.alwave"
    compileSdk = 37
    compileSdkMinor = 2
    defaultConfig { minSdk = 24 }
    buildFeatures { compose = true }
    publishing { singleVariant("release") { withSourcesJar() } }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
}

dependencies {
    compileOnly(platform("androidx.compose:compose-bom:2026.12.00"))
    compileOnly("androidx.compose.ui:ui")
    compileOnly("androidx.lifecycle:lifecycle-runtime-compose:2.11.1")
    testCompileOnly(platform("androidx.compose:compose-bom:2026.12.00"))
    testCompileOnly("androidx.compose.runtime:runtime")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.11.0")
}

publishing {
    publications {
        register<MavenPublication>("release") {
            artifactId = "alwave"
            afterEvaluate { from(components["release"]) }
            pom {
                name.set("AlwaveKotlin")
                description.set("Kotlin PCM capsule spectrum with an optional Compose adapter")
                licenses { license { name.set("MIT"); url.set("https://opensource.org/license/mit") } }
            }
        }
    }
    repositories {
        maven {
            name = "localTest"
            url = layout.buildDirectory.dir("maven").get().asFile.toURI()
        }
    }
}

androidComponents {
    beforeVariants(selector().withBuildType("release")) {
        it.hostTests.getValue(com.android.build.api.variant.HostTestBuilder.UNIT_TEST_TYPE).enable = true
    }
}
