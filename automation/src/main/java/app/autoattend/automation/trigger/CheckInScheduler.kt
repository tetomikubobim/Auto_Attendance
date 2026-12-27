package app.autoattend.automation.trigger

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import app.autoattend.core.data.AppSettings
import app.autoattend.core.data.CheckInHistory
import java.time.LocalTime
import java.time.ZonedDateTime

/** 매일 정해진 시간 알람 등록/해제. 알람이 울리면 ScheduleReceiver 가 받는다 */
object CheckInScheduler {

    /** 설정대로 다음 알람을 건다 (꺼져 있으면 해제). 설정 바꿀 때·부팅 때·알람 울린 뒤 호출 */
    fun sync(context: Context) {
        val settings = AppSettings(context)
        val am = context.getSystemService(AlarmManager::class.java)
        val pi = pendingIntent(context)
        am.cancel(pi)
        if (!settings.scheduleEnabled) return

        val at = nextTrigger(settings.scheduleMinuteOfDay).toInstant().toEpochMilli()
        if (canExact(am)) am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
        else am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)   // 권한 없으면 몇 분 늦을 수 있음
    }

    fun canExact(context: Context) = canExact(context.getSystemService(AlarmManager::class.java))

    private fun canExact(am: AlarmManager) =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.S || am.canScheduleExactAlarms()

    fun nextTrigger(minuteOfDay: Int, now: ZonedDateTime = ZonedDateTime.now(CheckInHistory.ZONE)): ZonedDateTime {
        val today = now.with(LocalTime.of(minuteOfDay / 60, minuteOfDay % 60)).withSecond(0).withNano(0)
        return if (today.isAfter(now)) today else today.plusDays(1)
    }

    private fun pendingIntent(context: Context): PendingIntent = PendingIntent.getBroadcast(
        context, 0,
        Intent(context, ScheduleReceiver::class.java).setAction(ScheduleReceiver.ACTION_FIRE),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )
}
