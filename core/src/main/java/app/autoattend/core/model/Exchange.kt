package app.autoattend.core.model

/**
 * 시나리오 "exchange" — 출석 뒤 모은 스탬프로 보상 교환 (갤럭시 스토어 위클리 출석 개근상).
 * 출석이 끝난 같은 화면에서 이어서 실행한다. 사용자가 설정에서 켠 경우에만.
 *
 * 안전장치 (하나라도 어긋나면 안 누름):
 *  - counter 로 읽은 스탬프 수가 정확히 need 일 때만
 *  - 글자·설명이 없는 버튼이 정확히 slots 개 나란히 있는 줄이 화면에 딱 하나
 *  - 화면을 찍어 읽은(OCR) 글자로 보상판 확인: 칸마다 slotTexts, 화면 어딘가에 screenTexts
 * 누른 뒤엔 then 단계들(확인·결과 보기)을 하고, 새로 뜬 글자에서 rewards 로 받은 보상 이름을 찾는다.
 */
data class ExchangeSpec(
    /** 알림·기록에 쓰는 이름 (예: "개근상") */
    val name: String,
    /** 스탬프 수. 여러 글자 칸에 나뉘어 있어도 되도록 요소 안 글자를 이어 붙여(공백 제거) 비교. 첫 괄호 = 숫자 */
    val counter: Regex,
    val need: Int,
    /** 교환 버튼 줄의 버튼 수, 누를 버튼 (1부터, 왼쪽부터) */
    val slots: Int,
    val slot: Int,
    /** 칸(버튼 영역)마다 OCR 글자에 모두 들어 있어야 할 문구. 비우면 그 칸은 확인 안 함 */
    val slotTexts: List<List<String>>,
    /** 화면 어딘가에 OCR 로 보여야 할 문구 (보상 내용 표 등) */
    val screenTexts: List<String>,
    /**
     * 교환 버튼을 누른 뒤 이어서 할 단계 (확인 페이지의 "받기", 즉석 당첨 카드 터치 등).
     * 마지막 단계 직전에 화면을 찍어 두고, 끝난 뒤 새로 생긴 글자에서 받은 보상을 찾는다.
     */
    val then: List<Step>,
    val rewards: List<RewardRule>,
    val timeoutMs: Long,
) {
    init {
        require(need > 0) { "need 는 1 이상" }
        require(slot in 1..slots) { "slot 은 1..slots" }
        require(slotTexts.size <= slots) { "slotTexts 가 slots 보다 많음" }
    }
}

/** 교환 뒤 새로 뜬 글자에 keyword 가 있으면 받은 보상 = name */
data class RewardRule(val keyword: String, val name: String)

enum class ExchangeStatus {
    EXCHANGED,      // 교환함 (스탬프 줄어듦 또는 결과 문구 확인)
    NOT_FULL,       // 스탬프가 need 가 아님 → 안 누름
    BOARD_CHANGED,  // 버튼 줄·보상판 글자가 예상과 다름 → 안 누름
    UNSURE,         // 눌렀지만 스탬프도 결과 문구도 확인 못 함 (다시 누르지 않음)
    FAILED,         // 누르기 전 단계에서 실패 (스탬프 못 읽음, OCR 불가 등) → 안 누름
    INTERRUPTED,
    READY,          // 점검 모드: 확인을 다 통과했고 누르지는 않음
}

data class ExchangeResult(
    val status: ExchangeStatus,
    val message: String,
    /** 받은 보상 이름 (못 읽었으면 null) */
    val reward: String? = null,
    /** 누르기까지 했는지 (다시 누르면 안 됨) */
    val clicked: Boolean = false,
)
