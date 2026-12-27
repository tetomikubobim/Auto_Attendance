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
 *  - 보안 잠금이 없으면 화면을 켜고(WakeActivity) 실행 뒤 다시 끔
 *  - 보안 잠금이면 앱이 풀 수 없으므로 "대기 중" 알림 → 사용자가 알림을 누르면 실행
 */
class ScheduleReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == ACTION_FIRE) onFire(context)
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
        when {
            pm.isInteractive && !km.isKeyguardLocked ->
                if (AppSettings(context).runWhileInUse) service.requestRun(force = false) else notifyPending(context)
            !km.isDeviceSecure -> context.startActivity(
                Intent(context, WakeActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
            else -> notifyPending(context)
        }
    }

    companion object {
        const val ACTION_FIRE = "app.autoattend.action.SCHEDULE_FIRE"

        fun notifyPending(context: Context) {
            CheckInNotifier.showPending(context)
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
