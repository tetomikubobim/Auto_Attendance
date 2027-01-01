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
    /**
     * 화면을 덮는 동의·권유 창의 거절 버튼. dismiss 와 달리 찾는 버튼이 보여도 먼저 닫는다
     * (밑에 깔린 버튼이 읽히지만 눌러도 안 먹음). 본문에 없을 문구만 적을 것.
     */
    val closeFirst: List<Selector> = emptyList(),
    /** 출석 뒤 보상 교환 (설정에서 켠 경우만). 없으면 null */
    val exchange: ExchangeSpec? = null,
    /** 스토어가 같이 쓰는 도우미 앱 (로그인 화면 등). 이 앱이 맨 앞이어도 "다른 앱으로 이동"이 아님 */
    val helperPackages: List<String> = emptyList(),
    /** 막혔을 때 이 화면이면 이유로 보여 줄 말 (첫 실행 안내, 로그인 등 사용자가 직접 해야 하는 것) */
    val setup: List<SetupHint> = emptyList(),
) {
    /** 같은 스토어의 다른 패키지(통신사별)로 바꿈 */
    fun withPackage(name: String): Scenario = if (name == targetPackage) this else copy(
        targetPackage = name,
        steps = steps.map {
            when {
                it is Step.Launch && it.packageName == targetPackage -> it.copy(packageName = name)
                it is Step.OpenUri && it.packageName == targetPackage -> it.copy(packageName = name)
                else -> it
            }
        },
    )
}

/** waitMs > 0: 사용자가 할 일이 아니라 기다리면 풀리는 화면(접속 지연). 그만큼 기다렸다가 처음부터 다시 함 */
data class SetupHint(val selector: Selector, val message: String, val waitMs: Long = 0)
