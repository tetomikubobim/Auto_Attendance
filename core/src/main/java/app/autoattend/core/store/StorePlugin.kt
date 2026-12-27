package app.autoattend.core.store

import android.content.Context

/**
 * 스토어 하나의 정의. 스토어마다 모듈 하나(stores/xxx)에 구현체를 둔다.
 * 실제 "어디를 누를지"는 코드가 아니라 시나리오 JSON(scenarioAsset)에 있다.
 * → 스토어 앱 화면이 바뀌면 대개 JSON 만 고치면 된다.
 */
interface StorePlugin {
    /** 고유 ID. 저장 키·시나리오 덮어쓰기 파일 이름에 쓰이므로 바꾸지 말 것 */
    val id: String
    val displayName: String
    /** 출석체크할 스토어 앱의 패키지 이름 */
    val packageName: String
    /** 통신사마다 패키지 이름이 다른 스토어면 전부 (앞에 적은 것부터 고름). 매니페스트 queries 에도 있어야 보임 */
    val packageNames: List<String> get() = listOf(packageName)
    /** 모듈 assets 안의 시나리오 경로. 모든 모듈 assets 가 합쳐지므로 경로가 겹치면 안 됨 */
    val scenarioAsset: String get() = "scenarios/$id.json"
}

/** 이 폰에서 쓸 패키지. 안 깔려 있으면 null */
fun StorePlugin.installedPackage(context: Context): String? {
    val pm = context.packageManager
    return pickPackage(
        packageNames,
        canOpen = { pm.getLaunchIntentForPackage(it) != null },
        installed = { runCatching { pm.getPackageInfo(it, 0) }.isSuccess },
    )
}

/** 깔려 있는 이 스토어의 앱 전부와 버전 (기록 복사·전송용). 없으면 "없음" */
fun StorePlugin.installedSummary(context: Context): String {
    val pm = context.packageManager
    return packageNames.mapNotNull { name ->
        val version = runCatching { pm.getPackageInfo(name, 0).versionName }.getOrElse { return@mapNotNull null }
        "$name $version" + if (pm.getLaunchIntentForPackage(name) == null) " (열 수 없음)" else ""
    }.ifEmpty { listOf("없음") }.joinToString(", ")
}

/** 열 수 있는 것 먼저. LG U+ 폰에는 열 화면이 없는 SKT용 껍데기가 같이 있기도 함 (사용자 로그, 2026-12-27) */
internal fun pickPackage(names: List<String>, canOpen: (String) -> Boolean, installed: (String) -> Boolean): String? =
    names.firstOrNull(canOpen) ?: names.firstOrNull(installed)

class StoreRegistry(val all: List<StorePlugin>) {
    init {
        val dup = all.groupBy { it.id }.filterValues { it.size > 1 }.keys
        require(dup.isEmpty()) { "스토어 id 중복: $dup" }
    }
    fun byId(id: String): StorePlugin? = all.firstOrNull { it.id == id }
}

/** Application 이 구현. 서비스·화면이 스토어 목록을 얻는 단일 통로 */
interface StoreRegistryProvider {
    val storeRegistry: StoreRegistry
}
