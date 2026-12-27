package app.autoattend.core.scenario

import java.util.concurrent.atomic.AtomicBoolean

/**
 * 실행 중 사용자 조작 (화면 위 재생/멈춤/리트라이 버튼).
 *  - 멈춤: 다음 누르기·스크롤 전에 멈춰서 기다림. 멈춘 동안은 단계 제한 시간이 흐르지 않음
 *  - 재생: 멈춘 자리에서 이어서
 *  - 리트라이: 지금 스토어를 처음(앱 실행)부터 다시. 보상 교환 버튼을 누른 뒤엔 막힘 (두 번 누르지 않게)
 * 버튼은 다른 스레드(화면)에서 누르므로 값은 전부 volatile/atomic.
 */
class RunControl {
    @Volatile var paused = false
        private set

    @Volatile var retryEnabled = true
        set(value) { field = value; changed() }

    private val retry = AtomicBoolean(false)

    /** 상태가 바뀌면 호출 (버튼 모양 갱신용) */
    @Volatile var onChange: (() -> Unit)? = null

    fun pause() { paused = true; changed() }
    fun resume() { paused = false; changed() }

    fun requestRetry() {
        if (!retryEnabled) return
        retry.set(true)
        paused = false
        changed()
    }

    /** 리트라이 요청이 있었으면 true 를 한 번만 돌려줌 */
    fun takeRetry(): Boolean = retryEnabled && retry.getAndSet(false)

    /** 스토어 하나를 새로 시작할 때 */
    fun reset() {
        paused = false
        retry.set(false)
        retryEnabled = true
    }

    private fun changed() { onChange?.invoke() }
}

/** 사용자가 리트라이를 누름 → 지금 스토어를 처음부터 다시 */
class RetryRequested : Exception("사용자가 리트라이를 누름")
