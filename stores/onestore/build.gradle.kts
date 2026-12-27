plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.android)
}

android {
    namespace = "app.autoattend.store.onestore"
}

dependencies {
    implementation(project(":core"))
}
