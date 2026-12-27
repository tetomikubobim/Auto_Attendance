package app.autoattend.core.model

enum class CheckInStatus(val label: String, val countsAsDone: Boolean) {
    SUCCESS("출석 완료", true),
    ALREADY_DONE("이미 출석함", true),
    UNVERIFIED("실행함(결과 미확인)", true),   // outcome 단계 없는 시나리오
    FAILED("실패", false),
    SKIPPED("건너뜀", false),
    INTERRUPTED("중단됨", false),   // 실행 중 화면 꺼짐·다른 앱으로 이동. 재시도하지 않고 다음 잠금 해제 때 다시
    // ↓ 보상 교환 기록용 (출석 결과가 아님). 기록에만 남고 "오늘 했는지"·실패 횟수에는 안 씀
    EXCHANGED("보상 교환", false),
    EXCHANGE_SKIPPED("교환 안 함", false),
    EXCHANGE_UNSURE("교환 확인 못 함", false),

}

data class RunResult(
    val storeId: String,
    val status: CheckInStatus,
    val message: String = "",
    val timestamp: Long = System.currentTimeMillis(),
    /** 이 날까지 쉬라는 뜻 (예: 출석판 다 채움 → 다음 달 1일). 기록에는 안 남고 실행 직후 설정에 반영 */
    val resumeOn: java.time.LocalDate? = null,
    /** 단계별 진행 (✓ 됨 / – 없어도 되는 단계라 넘어감 / ✕ 막힘 + 이유). 기록 화면에 보여 줌 */
    val steps: String = "",
)
