package app.autoattend.automation.trigger

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.os.SystemClock
import app.autoattend.core.data.AppSettings

/**
 * "화면 끄고 N분 뒤 자동 출석" 알람. 폰을 쓰다가 화면을 끄면 걸고, 다시 쓰면(잠금이 풀리면) 지운다.
 * 알림 때문에 잠금 화면만 켜졌다 꺼진 건 쓴 게 아니므로 그대로 둠 (안 그러면 시간이 계속 밀림).
 * 울리면 ScheduleReceiver 가 받는다. 매일 예약(CheckInScheduler)과는 다른 알람.
 */
object ScreenOffTimer {

    fun start(context: Context) {
        val settings = AppSettings(context)
        if (!settings.screenOffEnabled) return cancel(context)
        val am = context.getSystemService(AlarmManager::class.java)
        val at = SystemClock.elapsedRealtime() + settings.screenOffMinutes * 60_000L
        val pi = pendingIntent(context)
        if (CheckInScheduler.canExact(context)) am.setExactAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, at, pi)
        else am.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, at, pi)
    }

    fun cancel(context: Context) =
        context.getSystemService(AlarmManager::class.java).cancel(pendingIntent(context))

    /** 통화 중이거나 벨이 울리는 중 */
    fun inCall(context: Context) =
        context.getSystemService(AudioManager::class.java).mode != AudioManager.MODE_NORMAL

    internal enum class OffAction { WAKE, NOTIFY, SKIP }

    /** 쓰는 중이면 아무것도 안 함. 잠겨 있으면 앱이 못 푸니 알림만, 하루 한 번 (화면을 끌 때마다 오면 귀찮으므로) */
    internal fun decide(interactive: Boolean, keyguardLocked: Boolean, deviceLocked: Boolean, notifiedToday: Boolean): OffAction = when {
        interactive && !keyguardLocked -> OffAction.SKIP
        !deviceLocked -> OffAction.WAKE
        notifiedToday -> OffAction.SKIP
        else -> OffAction.NOTIFY
    }

    private fun pendingIntent(context: Context): PendingIntent = PendingIntent.getBroadcast(
        context, 1,
        Intent(context, ScheduleReceiver::class.java).setAction(ScheduleReceiver.ACTION_SCREEN_OFF_FIRE),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )
}
