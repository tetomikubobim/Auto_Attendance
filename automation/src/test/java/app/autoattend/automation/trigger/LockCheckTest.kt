package app.autoattend.automation.trigger

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LockCheckTest {

    private fun check(wasUnlocked: Boolean = true, on: Boolean = false, locked: Boolean = true, elapsed: Long = 1_500, delay: Long = 600_000) =
        LockCheck.instantLock(wasUnlocked, on, locked, elapsed, delay)

    @Test fun lockedRightAfterScreenOff() = assertTrue(check())

    @Test fun notLockedOrExtendUnlock() = assertFalse(check(locked = false))

    @Test fun lockScreenTurnedOffAgain() = assertFalse(check(wasUnlocked = false))

    @Test fun screenAlreadyBackOn() = assertFalse(check(on = true))

    /** 폰이 잠들었다 깨서 늦게 확인 → 자동 잠금 시간이 지난 것일 수 있음 */
    @Test fun checkedTooLate() = assertFalse(check(elapsed = 60_000))

    @Test fun autoLockImmediately() = assertFalse(check(delay = 0))
}
