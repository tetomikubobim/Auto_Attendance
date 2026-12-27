package app.autoattend.automation.trigger

import app.autoattend.automation.trigger.ScheduleReceiver.Companion.decide
import app.autoattend.automation.trigger.ScheduleReceiver.FireAction
import org.junit.Assert.assertEquals
import org.junit.Test

class ScheduleDecisionTest {

    @Test fun screenOffButNotLockedWakes() {
        // 자동 잠금 시간 전 (잠금 화면도 아직 없음)
        assertEquals(FireAction.WAKE, decide(interactive = false, keyguardLocked = false, deviceLocked = false, runWhileInUse = false))
        // 밀기 잠금, 또는 "잠금 해제 유지" 중 (잠금 화면은 있지만 PIN 은 필요 없음)
        assertEquals(FireAction.WAKE, decide(interactive = false, keyguardLocked = true, deviceLocked = false, runWhileInUse = false))
    }

    @Test fun lockedOnlyNotifies() {
        assertEquals(FireAction.NOTIFY, decide(interactive = false, keyguardLocked = true, deviceLocked = true, runWhileInUse = true))
        assertEquals(FireAction.NOTIFY, decide(interactive = true, keyguardLocked = true, deviceLocked = true, runWhileInUse = true))
    }

    @Test fun inUseFollowsSetting() {
        assertEquals(FireAction.NOTIFY, decide(interactive = true, keyguardLocked = false, deviceLocked = false, runWhileInUse = false))
        assertEquals(FireAction.RUN, decide(interactive = true, keyguardLocked = false, deviceLocked = false, runWhileInUse = true))
    }
}
