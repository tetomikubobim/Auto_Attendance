package app.autoattend.core.store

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
    /** 모듈 assets 안의 시나리오 경로. 모든 모듈 assets 가 합쳐지므로 경로가 겹치면 안 됨 */
    val scenarioAsset: String get() = "scenarios/$id.json"
}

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
