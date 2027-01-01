package app.autoattend.automation.trigger

import app.autoattend.automation.trigger.ScreenOffTimer.OffAction
import app.autoattend.automation.trigger.ScreenOffTimer.decide
import org.junit.Assert.assertEquals
import org.junit.Test

class ScreenOffTimerTest {

    @Test fun offAndNotLockedWakes() {
        assertEquals(OffAction.WAKE, decide(interactive = false, keyguardLocked = false, deviceLocked = false, notifiedToday = false))
        // 잠금 해제 유지 중. 잠겨서 알림을 보냈던 날이어도 지금 안 잠겼으면 실행
        assertEquals(OffAction.WAKE, decide(interactive = false, keyguardLocked = true, deviceLocked = false, notifiedToday = true))
    }

    @Test fun inUseDoesNothing() =
        assertEquals(OffAction.SKIP, decide(interactive = true, keyguardLocked = false, deviceLocked = false, notifiedToday = false))

    @Test fun lockedNotifiesOnceADay() {
        assertEquals(OffAction.NOTIFY, decide(interactive = false, keyguardLocked = true, deviceLocked = true, notifiedToday = false))
        assertEquals(OffAction.SKIP, decide(interactive = false, keyguardLocked = true, deviceLocked = true, notifiedToday = true))
    }
}
