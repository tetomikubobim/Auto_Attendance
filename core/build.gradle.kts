plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.android)
}

android {
    namespace = "app.autoattend.core"
}

dependencies {
    implementation(libs.kotlinx.coroutines.android)

    testImplementation(libs.junit)
    testImplementation(libs.org.json)               // 안드로이드 밖(JVM)에서 org.json 실제 구현
    testImplementation(libs.kotlinx.coroutines.test)
}
