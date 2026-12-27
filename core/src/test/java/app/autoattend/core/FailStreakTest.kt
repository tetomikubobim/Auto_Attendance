package app.autoattend.core

import app.autoattend.core.data.CheckInHistory
import app.autoattend.core.data.CheckInHistory.Companion.failedStep
import app.autoattend.core.data.CheckInHistory.Companion.nextFailStreak
import app.autoattend.core.model.CheckInStatus
import app.autoattend.core.model.RunResult
import org.junit.Assert.assertEquals
import org.junit.Test

class FailStreakTest {
    private val step = failedStep("단계 3/7 누르기 [text=\"혜택\"] | [desc=\"혜택\"]: 못 찾음")

    @Test fun stepKeyDropsReason() = assertEquals("단계 3/7 누르기 [text=\"혜택\"] | [desc=\"혜택\"]", step)

    @Test fun firstFailure() = assertEquals(1, nextFailStreak(null, null, 0, "2026-12-11", step))

    @Test fun sameDayCountsOnce() = assertEquals(1, nextFailStreak("2026-12-11", step, 1, "2026-12-11", step))

    @Test fun nextRunDayIncrements() = assertEquals(2, nextFailStreak("2026-12-11", step, 1, "2026-12-13", step))

    @Test fun differentStepResets() =
        assertEquals(1, nextFailStreak("2026-12-11", step, 3, "2026-12-12", failedStep("단계 4/7 누르기 [x]: 못 찾음")))

    /** 전송할 때 길이를 줄여도 맨 뒤(막힌 단계·버전)는 남음 */
    @Test fun shortenKeepsBothEnds() {
        val text = "12/27 원스토어 실패\n" + "✓ 단계\n".repeat(300) + "✕ 9/9 못 찾음\nAndroid 16"
        val s = CheckInHistory.shorten(text, 700)
        assertEquals(700, s.length)
        assertEquals(true, s.startsWith("12/27 원스토어 실패") && s.endsWith("✕ 9/9 못 찾음\nAndroid 16"))
        assertEquals("짧음", CheckInHistory.shorten("짧음", 700))
    }

    /** 로그인·설치 문제는 스토어 화면이 바뀐 게 아님 */
    @Test fun userSideFailures() {
        assertEquals(true, CheckInHistory.isUserSide("단계 2/4 누르기 [\"스마트패스\"]: 못 찾음 → 원스토어에 로그인한 뒤 다시 실행하세요"))
        assertEquals(true, CheckInHistory.isUserSide("단계 1/4 앱 실행 a.b: 앱 실행 실패, 열 수 있는 화면이 없음"))
        assertEquals(false, CheckInHistory.isUserSide("단계 2/4 누르기 [\"스마트패스\"]: 못 찾음"))
    }

    @Test fun countsOnlyTodaysFailuresOfThatStore() {
        val now = 1_798_358_400_000L
        fun r(id: String, st: CheckInStatus, at: Long = now) = RunResult(id, st, "", at)
        val all = listOf(
            r("onestore", CheckInStatus.FAILED), r("onestore", CheckInStatus.FAILED), r("onestore", CheckInStatus.INTERRUPTED),
            r("galaxy", CheckInStatus.FAILED), r("onestore", CheckInStatus.FAILED, now - 86_400_000L),
        )
        assertEquals(2, CheckInHistory.countFails(all, "onestore", CheckInHistory.dateOf(now)))
    }
}
