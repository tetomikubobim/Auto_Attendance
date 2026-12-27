package app.autoattend.core.model

/** 스토어 하나의 출석체크 절차. assets/scenarios/<storeId>.json 에서 읽는다. */
data class Scenario(
    val storeId: String,
    val version: Int,
    val targetPackage: String,
    val steps: List<Step>,
    /**
     * 언제 뜰지 모르는 광고·공지 팝업의 닫기 버튼. 단계가 찾는 요소를 기다리는 동안
     * 그게 안 보이고 이게 보이면 누른다 (실행 한 번에 최대 몇 번까지만).
     */
    val dismiss: List<Selector> = emptyList(),
    /** 출석 뒤 보상 교환 (설정에서 켠 경우만). 없으면 null */
    val exchange: ExchangeSpec? = null,
)
