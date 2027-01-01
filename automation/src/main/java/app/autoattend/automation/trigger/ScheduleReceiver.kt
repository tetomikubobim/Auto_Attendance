package app.autoattend.automation.trigger

import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.PowerManager
import app.autoattend.automation.AttendanceService
import app.autoattend.core.data.AppSettings

/**
 * 예약 알람 처리.
 *
 * 알람이 울렸을 때:
 *  - 오늘 할 게 없으면 끝
 *  - 지금 폰을 쓰는 중(화면 켜짐·잠금 풀림)이면: "쓰는 중이어도 바로 실행" 켜짐 → 바로 실행, 꺼짐(기본) → 알림
 *  - 화면이 꺼졌어도 지금 잠겨 있지 않으면 화면을 켜고(WakeActivity) 실행 뒤 다시 끔.
 *    잠금 없음·밀기, 또는 보안 잠금이지만 아직 안 잠긴 때(잠금 해제 유지 중, 자동 잠금 시간 전)
 *  - PIN·패턴·지문을 넣어야 풀리는 상태면 앱이 풀 수 없으므로 "대기 중" 알림 → 사용자가 알림을 누르면 실행
 */
class ScheduleReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            ACTION_FIRE -> onFire(context)
            ACTION_SCREEN_OFF_FIRE -> onScreenOffFire(context)
        }
    }

    /** 화면을 끄고 정한 시간이 지남 (ScreenOffTimer) */
    private fun onScreenOffFire(context: Context) {
        val settings = AppSettings(context)
        val service = AttendanceService.instance ?: return
        if (!settings.screenOffEnabled || settings.stoppedToday || service.isRunning || !service.shouldRunByItself()) return
        if (ScreenOffTimer.inCall(context)) return
        val pm = context.getSystemService(PowerManager::class.java)
        val km = context.getSystemService(KeyguardManager::class.java)
        when (ScreenOffTimer.decide(pm.isInteractive, km.isKeyguardLocked, km.isDeviceLocked, settings.lockedNoticeToday)) {
            ScreenOffTimer.OffAction.WAKE -> wake(context)
            ScreenOffTimer.OffAction.NOTIFY -> {
                settings.lockedNoticeToday = true
                LockCheck.atSchedule(context, locked = true)
                notifyPending(context, locked = true)
            }
            ScreenOffTimer.OffAction.SKIP -> Unit
        }
    }

    private fun wake(context: Context) {
        LockCheck.atSchedule(context, locked = false)
        context.startActivity(Intent(context, WakeActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    private fun onFire(context: Context) {
        CheckInScheduler.sync(context)   // 내일 것 먼저 걸어 둠

        val service = AttendanceService.instance
        if (service == null) {
            CheckInNotifier.showServiceOff(context)
            return
        }
        if (!service.hasPending()) return

        val pm = context.getSystemService(PowerManager::class.java)
        val km = context.getSystemService(KeyguardManager::class.java)
        when (decide(pm.isInteractive, km.isKeyguardLocked, km.isDeviceLocked, AppSettings(context).runWhileInUse)) {
            FireAction.RUN -> service.requestRun(force = false)
            FireAction.WAKE -> wake(context)
            FireAction.NOTIFY -> {
                if (km.isDeviceLocked) LockCheck.atSchedule(context, locked = true)
                notifyPending(context, km.isDeviceLocked)
            }
        }
    }

    internal enum class FireAction { RUN, WAKE, NOTIFY }

    companion object {
        const val ACTION_FIRE = "app.autoattend.action.SCHEDULE_FIRE"
        const val ACTION_SCREEN_OFF_FIRE = "app.autoattend.action.SCREEN_OFF_FIRE"

        /**
         * keyguardLocked: 잠금 화면이 떠 있음(밀기 포함) / deviceLocked: PIN·패턴·지문이 있어야 풀림.
         * "보안 잠금이 설정돼 있는지"가 아니라 "지금 잠겨 있는지"로 정함 (사용자 결정 2026-12-27)
         */
        internal fun decide(
            interactive: Boolean, keyguardLocked: Boolean, deviceLocked: Boolean, runWhileInUse: Boolean,
        ): FireAction = when {
            interactive && !keyguardLocked -> if (runWhileInUse) FireAction.RUN else FireAction.NOTIFY
            !deviceLocked -> FireAction.WAKE
            else -> FireAction.NOTIFY
        }

        fun notifyPending(context: Context, locked: Boolean = false) {
            CheckInNotifier.showPending(context, locked)
        }
    }
}

/** 재부팅·앱 업데이트·시간 변경 때 알람이 사라지거나 어긋나므로 다시 건다 */
class RescheduleReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action in ACTIONS) CheckInScheduler.sync(context)   // 아무 방송에나 반응하지 않게
    }

    private companion object {
        val ACTIONS = setOf(
            Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED,
            Intent.ACTION_TIME_CHANGED, Intent.ACTION_TIMEZONE_CHANGED,
        )
    }
}
