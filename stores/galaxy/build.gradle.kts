plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.android)
}

android {
    namespace = "app.autoattend.store.galaxy"
}

dependencies {
    implementation(project(":core"))
}
