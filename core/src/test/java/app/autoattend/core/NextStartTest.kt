package app.autoattend.core

import app.autoattend.core.data.AppSettings.Companion.nextStart
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate

class NextStartTest {
    private fun d(m: Int, day: Int) = LocalDate.of(if (m == 1) 2027 else 2026, m, day)

    @Test fun everyDayByDefault() = assertNull(nextStart(d(12, 5), null, 1))

    @Test fun beforeStartDayWaits() = assertEquals(d(12, 11), nextStart(d(12, 5), null, 11))

    @Test fun onOrAfterStartDayRuns() {
        assertNull(nextStart(d(12, 11), null, 11))
        assertNull(nextStart(d(12, 25), null, 11))
    }

    @Test fun fullBoardWaitsForNextMonthStartDay() {
        // 판 다 채움 → 1/1 부터, 매달 11일 시작 → 1/11
        assertEquals(d(1, 11), nextStart(d(12, 30), d(1, 1), 11))
        assertEquals(d(1, 1), nextStart(d(12, 30), d(1, 1), 1))
    }
}
