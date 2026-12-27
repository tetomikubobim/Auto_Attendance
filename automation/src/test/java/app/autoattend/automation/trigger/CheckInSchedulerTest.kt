package app.autoattend.automation.trigger

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime

class CheckInSchedulerTest {
    private val kst = ZoneId.of("Asia/Seoul")
    private fun at(h: Int, m: Int) = ZonedDateTime.of(2026, 12, 9, h, m, 30, 0, kst)

    @Test fun laterTodayStaysToday() =
        assertEquals(ZonedDateTime.of(2026, 12, 9, 7, 0, 0, 0, kst), CheckInScheduler.nextTrigger(7 * 60, at(6, 59)))

    @Test fun passedTimeMovesToTomorrow() =
        assertEquals(ZonedDateTime.of(2026, 12, 10, 7, 0, 0, 0, kst), CheckInScheduler.nextTrigger(7 * 60, at(7, 0)))

    @Test fun midnight() =
        assertEquals(ZonedDateTime.of(2026, 12, 10, 0, 0, 0, 0, kst), CheckInScheduler.nextTrigger(0, at(23, 59)))
}
