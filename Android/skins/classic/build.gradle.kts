plugins {
    alias(libs.plugins.android.library)
    id("ing.fuyaoskyrocket.keyboard.android-base")
}

android {
    namespace = "ing.fuyaoskyrocket.keyboard.skins.classic"
}

dependencies {
    implementation(project(":skins:core"))
    implementation(libs.splitties.dimensions)
}
