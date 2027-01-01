package app.autoattend.automation.trigger

import android.app.KeyguardManager
import android.content.Context
import android.os.PowerManager
import android.provider.Settings
import app.autoattend.core.data.AppSettings

/** 앱을 열 때 띄울 잠금 안내 */
enum class LockTip {
    /** 예약 시간(또는 화면 끄고 정한 시간 뒤)에 폰이 잠겨 있어서 알림만 보냄 */
    LOCKED_AT_SCHEDULE,
    /** 화면을 끄자마자 잠김 → "측면 버튼으로 바로 잠금" 이 켜진 듯 */
    INSTANT_LOCK,
}

/**
 * 측면 버튼 설정값은 일반 앱이 읽을 수 없음 → 화면을 끈 직후 폰이 실제로 잠기는지를 보고 안내한다.
 * 안내는 예약 실행이나 화면 끈 뒤 실행을 켠 사람에게만, 앱을 열 때 창으로 한 번.
 */
object LockCheck {

    /** 화면이 꺼지고 이만큼 뒤에 잠겼는지 봄 */
    const val CHECK_AFTER_MS = 1_500L
    /** 폰이 잠들어 늦게 확인하면 자동 잠금 시간이 지난 것과 구분이 안 되므로 버림 */
    private const val TOO_LATE_MS = 4_000L
    /** 자동 잠금 시간을 못 읽으면 "즉시" 가 아니라고 봄 (안드로이드 기본 5초) */
    private const val UNKNOWN_DELAY = 5_000L

    fun atSchedule(context: Context, locked: Boolean) {
        val s = AppSettings(context)
        if (!locked) s.pendingLockTip = null   // 잘 됐으니 옛 안내는 필요 없음
        else if (!s.lockTipMuted) s.pendingLockTip = LockTip.LOCKED_AT_SCHEDULE.name
    }

    /** 화면이 꺼지고 잠시 뒤에 부름. wasUnlocked: 꺼지기 전에 잠금이 풀려 있었는지 (이미 잠긴 화면이 꺼진 건 상관없음) */
    fun afterScreenOff(context: Context, wasUnlocked: Boolean, elapsedMs: Long) {
        val s = AppSettings(context)
        if (!s.wakesScreen || s.lockTipMuted || s.sawInstantLock) return
        val on = context.getSystemService(PowerManager::class.java).isInteractive
        val locked = context.getSystemService(KeyguardManager::class.java).isDeviceLocked
        val delay = runCatching {
            Settings.Secure.getLong(context.contentResolver, "lock_screen_lock_after_timeout", UNKNOWN_DELAY)
        }.getOrDefault(UNKNOWN_DELAY)
        if (!instantLock(wasUnlocked, on, locked, elapsedMs, delay)) return
        s.sawInstantLock = true
        if (s.pendingLockTip == null) s.pendingLockTip = LockTip.INSTANT_LOCK.name
    }

    /**
     * 잠금 해제 유지가 되고 있으면 deviceLocked 가 false 라 안내하지 않음.
     * 자동 잠금이 "즉시" 면 측면 버튼 때문인지 알 수 없어 안내하지 않음.
     */
    internal fun instantLock(wasUnlocked: Boolean, screenOn: Boolean, deviceLocked: Boolean, elapsedMs: Long, autoLockDelayMs: Long): Boolean =
        wasUnlocked && !screenOn && deviceLocked && elapsedMs <= TOO_LATE_MS && autoLockDelayMs > TOO_LATE_MS

    /** 보여 줄 안내를 꺼냄 (한 번만) */
    fun take(context: Context): LockTip? {
        val s = AppSettings(context)
        val name = s.pendingLockTip ?: return null
        s.pendingLockTip = null
        if (!s.wakesScreen || s.lockTipMuted) return null
        if (!context.getSystemService(KeyguardManager::class.java).isDeviceSecure) return null   // 그 사이 잠금을 없앰
        return LockTip.entries.firstOrNull { it.name == name }
    }
}
