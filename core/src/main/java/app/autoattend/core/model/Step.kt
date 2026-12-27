package app.autoattend.core.model

/**
 * 시나리오의 한 단계. JSON 의 "action" 값이 각 타입에 대응한다.
 * 새 동작이 필요하면: 여기 타입 추가 → ScenarioParser 에 파싱 추가 → ScenarioRunner 에 실행 추가.
 *
 * optional = true 면 실패해도 다음 단계로 넘어간다 (팝업 닫기처럼 있을 수도 없을 수도 있는 것).
 */
sealed interface Step {
    val optional: Boolean

    /** action: "launch" — 앱 실행. package 생략 시 시나리오의 targetPackage */
    data class Launch(val packageName: String, override val optional: Boolean = false) : Step

    /** action: "openUri" — 딥링크/URL 열기 */
    data class OpenUri(val uri: String, val packageName: String?, override val optional: Boolean = false) : Step

    /** action: "waitFor" — 요소가 나타날 때까지 대기 */
    data class WaitFor(val anyOf: List<Selector>, val timeoutMs: Long, override val optional: Boolean = false) : Step

    /** action: "click" — 요소가 나타나면 누름 */
    data class Click(val anyOf: List<Selector>, val timeoutMs: Long, override val optional: Boolean = false) : Step

    /** action: "scrollTo" — 보일 때까지 아래로 스크롤 */
    data class ScrollTo(val anyOf: List<Selector>, val maxScrolls: Int, override val optional: Boolean = false) : Step

    /** action: "delay" */
    data class Delay(val ms: Long, override val optional: Boolean = false) : Step

    /** action: "back" — 뒤로 가기 */
    data class Back(override val optional: Boolean = false) : Step

    /**
     * action: "outcome" — 결과 판정. 규칙 중 먼저 화면에 나타난 것의 status 로 시나리오가 끝난다.
     * timeout 안에 아무것도 안 보이면 실패.
     * counter (첫 그룹 = 숫자): 바로 앞 단계 전보다 정확히 1 늘었으면 문구를 놓쳤어도 SUCCESS.
     */
    data class Outcome(
        val rules: List<OutcomeRule>,
        val timeoutMs: Long,
        override val optional: Boolean = false,
        val counter: Regex? = null,
    ) : Step

    /**
     * action: "counterClick" — 숫자 칸을 누르는 출석판용 (끝 단계).
     *  1) 화면에서 counter 정규식에 맞는 글자를 찾아 숫자 n 을 읽음 (예: "8일/20일" → 8, 공백은 지우고 비교)
     *     두 번째 그룹이 있으면 전체 칸 수로 읽고, n 이 그 이상이면(다 채움) 누르지 않고 ALREADY_DONE 으로 끝냄
     *  2) target 의 {next}=n+1, {n}=n 을 채운 문구와 "정확히" 같은 칸을 누름 (예: "9일차"; "19일차" 는 안 눌림)
     *  3) 숫자가 늘면 SUCCESS, timeout 동안 그대로면 ifUnchanged (보통 이미 출석한 날)
     */
    /**
     * action: "ocrClick" — 글자·설명이 없는 그림 버튼용. 화면을 찍어 읽은 글자(OCR)에서 text 를 찾아
     * 그 자리를 덮는 눌리는 요소를 누름. 안 보이면 아래로 스크롤하며 찾음.
     */
    data class OcrClick(
        val text: String,
        val timeoutMs: Long,
        val maxScrolls: Int,
        override val optional: Boolean = false,
    ) : Step

    /**
     * action: "branch" — 화면에 먼저 보이는 경우를 골라 그 단계들을 실행 (화면 밖 노드 포함해서 찾음).
     * 예: 갤럭시 월요일엔 "참여하기"(약관 동의)가, 평소엔 "출석체크하기"가 있음. 단계가 빈 경우는 그냥 통과.
     * cases 는 순서대로 확인. timeout 안에 아무것도 안 보이면 실패.
     */
    data class Branch(val cases: List<BranchCase>, val timeoutMs: Long, override val optional: Boolean = false) : Step

    /**
     * action: "capture" — 지금 화면(그림 + 구조)을 dumps/captures/<날짜>/<name>.png/.txt 로 저장.
     * 일주일에 한 번 나오는 화면처럼 다시 보기 어려운 흐름을 기록하는 용도. 실패해도 계속 진행.
     */
    data class Capture(val name: String, override val optional: Boolean = true) : Step

    data class CounterClick(
        val counter: Regex,
        val target: String,
        val timeoutMs: Long,
        val ifUnchanged: CheckInStatus,
        override val optional: Boolean = false,
        /** 출석판이 매달 1일 초기화. 다 채우면 다음 달 1일까지 이 스토어를 쉬게 함 */
        val resetsMonthly: Boolean = false,
    ) : Step
}

data class BranchCase(val anyOf: List<Selector>, val steps: List<Step>)

data class OutcomeRule(val selector: Selector, val status: CheckInStatus)
