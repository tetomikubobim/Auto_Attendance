plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.android)
}

android {
    namespace = "app.autoattend.automation"
}

dependencies {
    api(project(":core"))
    implementation(libs.androidx.core.ktx)
    implementation(libs.kotlinx.coroutines.android)
    // 화면 글자 인식 (기기 안에서, 한국어 모델 포함). 글자 없는 그림 버튼(갤럭시 출석 보상판) 확인용
    implementation(libs.mlkit.text.korean)

    testImplementation(libs.junit)
}
