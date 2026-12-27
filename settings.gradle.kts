pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
    }
}
rootProject.name = "AutoAttendance"

include(":app")          // 화면(UI) + 스토어 목록 조립
include(":core")         // 모델·시나리오 해석·실행 로직 (안드로이드 화면과 무관, 단위 테스트 대상)
include(":automation")   // 접근성 서비스: 실제로 화면을 읽고 누르는 부분
// 스토어는 하나에 모듈 하나. 새 스토어 = 모듈 추가 + 여기 한 줄 + AutoAttendApp 에 한 줄
include(":stores:galaxy")
include(":stores:onestore")
