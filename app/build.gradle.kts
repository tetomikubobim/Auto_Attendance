import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
}

// 배포 서명: keystore/keystore.properties (저장소에 안 올림 — 키를 잃으면 업데이트를 못 냄, 따로 백업)
val ksFile: File = rootProject.file("keystore/keystore.properties")
val ks = Properties().apply { if (ksFile.exists()) ksFile.inputStream().use { this.load(it) } }

android {
    namespace = "app.autoattend"

    defaultConfig {
        applicationId = "app.autoattend"
        versionCode = 104        // 주*10000 + 부*100 + 수
        versionName = "0.1.4"
        // 글자 인식(ML Kit) 네이티브 라이브러리는 휴대폰 CPU 것만 (에뮬레이터용 x86 제외 → APK 크기 절반 이하)
        ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a") }
    }
    signingConfigs {
        if (ksFile.exists()) create("release") {
            storeFile = rootProject.file("keystore/" + ks.getProperty("storeFile"))
            storePassword = ks.getProperty("storePassword")
            keyAlias = ks.getProperty("keyAlias")
            keyPassword = ks.getProperty("keyPassword")
        }
    }
    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.findByName("release")   // 키가 없으면 서명 안 된 APK
        }
    }
    buildFeatures { compose = true }
}

dependencies {
    implementation(project(":automation"))
    // ↓ 스토어 추가 시 여기 한 줄 + AutoAttendApp 의 목록에 한 줄
    implementation(project(":stores:galaxy"))
    implementation(project(":stores:onestore"))

    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.material3)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.core.ktx)
}
