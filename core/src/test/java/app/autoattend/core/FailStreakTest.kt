package app.autoattend.core

import app.autoattend.core.data.CheckInHistory.Companion.failedStep
import app.autoattend.core.data.CheckInHistory.Companion.nextFailStreak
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
}
