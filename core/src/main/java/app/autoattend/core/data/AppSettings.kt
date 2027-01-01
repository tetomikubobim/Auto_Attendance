package app.autoattend.core.data

import android.content.Context
import java.time.LocalDate

class AppSettings(context: Context) {

    private val prefs = context.applicationContext.getSharedPreferences("settings", Context.MODE_PRIVATE)

    /**
     * 잠금 해제할 때 오늘 안 한 출석체크를 자동으로 실행. 사용자가 직접 켜야 함 (기본 꺼짐):
     * 잠금을 풀자마자 다른 앱이 저절로 움직이면 당황스러우므로. 꺼져 있으면 알림을 눌러 실행.
     */
    var autoOnUnlock: Boolean
        get() = prefs.getBoolean("auto_on_unlock", false)
        set(v) = prefs.edit().putBoolean("auto_on_unlock", v).apply()

    /** 정해진 시간에 실행 (잠금 없음: 화면 켜고 실행 / 보안 잠금: 알림만, 눌러서 실행) */
    var scheduleEnabled: Boolean
        get() = prefs.getBoolean("schedule_enabled", false)
        set(v) = prefs.edit().putBoolean("schedule_enabled", v).apply()

    /** 화면을 끄고 screenOffMinutes 분 뒤 실행 (잠겨 있으면 알림만). 기본 꺼짐 */
    var screenOffEnabled: Boolean
        get() = prefs.getBoolean("screen_off_enabled", false)
        set(v) = prefs.edit().putBoolean("screen_off_enabled", v).apply()

    var screenOffMinutes: Int
        get() = prefs.getInt("screen_off_minutes", 5).coerceIn(1, MAX_SCREEN_OFF_MINUTES)
        set(v) = prefs.edit().putInt("screen_off_minutes", v.coerceIn(1, MAX_SCREEN_OFF_MINUTES)).apply()

    /** 꺼진 화면을 켜서 실행하는 설정을 하나라도 켰는지 (잠금 안내 대상) */
    val wakesScreen: Boolean get() = scheduleEnabled || screenOffEnabled

    /** 화면 끈 뒤 실행이 잠금 때문에 안 돼서 오늘 이미 알림을 보냈는지 */
    var lockedNoticeToday: Boolean
        get() = prefs.getString("locked_notice_on", null) == CheckInHistory.today().toString()
        set(v) = prefs.edit().putString("locked_notice_on", if (v) CheckInHistory.today().toString() else null).apply()

    /** 오늘 실행 중에 사용자가 멈췄는지. 그날은 화면을 끄거나 잠금을 풀어도 저절로 다시 안 함 (알림을 눌러 이어서) */
    var stoppedToday: Boolean
        get() = prefs.getString("stopped_on", null) == CheckInHistory.today().toString()
        set(v) = prefs.edit().putString("stopped_on", if (v) CheckInHistory.today().toString() else null).apply()

    /**
     * 예약 시간에 폰을 쓰는 중(화면 켜짐·잠금 풀림)이면 바로 실행. 기본 꺼짐:
     * 보던 화면을 갑자기 가져가므로, 꺼져 있으면 "대기 중" 알림만 주고 눌러야 실행.
     */
    var runWhileInUse: Boolean
        get() = prefs.getBoolean("run_while_in_use", false)
        set(v) = prefs.edit().putBoolean("run_while_in_use", v).apply()

    /**
     * 출석 뒤 보상 자동 교환 (갤럭시 스토어 위클리 출석: 스탬프 7개면 개근상). 기본 꺼짐 —
     * 사용자의 스탬프를 쓰는 일이라 직접 켜야 함.
     */
    var autoExchange: Boolean
        get() = prefs.getBoolean("auto_exchange", false)
        set(v) = prefs.edit().putBoolean("auto_exchange", v).apply()

    /** 이번 주(월요일 시작)에 이미 교환 버튼을 눌렀는지. 눌렀으면 같은 주엔 다시 안 누름 */
    fun exchangedThisWeek(storeId: String): Boolean =
        prefs.getString("exchanged_week_$storeId", null) == weekStart(CheckInHistory.today()).toString()

    fun markExchanged(storeId: String) =
        prefs.edit().putString("exchanged_week_$storeId", weekStart(CheckInHistory.today()).toString()).apply()

    /** 화면 테마: THEME_SYSTEM(폰 설정 따라감, 기본) / THEME_LIGHT / THEME_DARK */
    var themeMode: Int
        get() = prefs.getInt("theme_mode", THEME_SYSTEM).coerceIn(THEME_SYSTEM, THEME_DARK)
        set(v) = prefs.edit().putInt("theme_mode", v.coerceIn(THEME_SYSTEM, THEME_DARK)).apply()

    /** 앱을 열 때 보여 줄 잠금 안내 (LockTip 이름). 없으면 null */
    var pendingLockTip: String?
        get() = prefs.getString("lock_tip", null)
        set(v) = prefs.edit().putString("lock_tip", v).apply()

    /** 잠금 안내 창 "다시 보지 않기" */
    var lockTipMuted: Boolean
        get() = prefs.getBoolean("lock_tip_muted", false)
        set(v) = prefs.edit().putBoolean("lock_tip_muted", v).apply()

    /** 화면을 끄자마자 잠기는 걸 본 적 있는지 (그 안내는 한 번만) */
    var sawInstantLock: Boolean
        get() = prefs.getBoolean("saw_instant_lock", false)
        set(v) = prefs.edit().putBoolean("saw_instant_lock", v).apply()

    /** 알림 권한(Android 13+)을 처음 켰을 때 한 번 물어봤는지 */
    var askedNotification: Boolean
        get() = prefs.getBoolean("asked_notification", false)
        set(v) = prefs.edit().putBoolean("asked_notification", v).apply()

    /** 하루 중 분 단위 (기본 07:00) */
    var scheduleMinuteOfDay: Int
        get() = prefs.getInt("schedule_minute", 7 * 60)
        set(v) = prefs.edit().putInt("schedule_minute", v.coerceIn(0, 24 * 60 - 1)).apply()

    fun isStoreEnabled(storeId: String): Boolean = prefs.getBoolean("store_$storeId", true)

    fun setStoreEnabled(storeId: String, enabled: Boolean) =
        prefs.edit().putBoolean("store_$storeId", enabled).apply()

    /** 매달 이 날부터 실행 (1~28, 기본 1 = 매일). 그 전 날짜엔 자동·전체 실행에서 빠짐 */
    fun startDay(storeId: String): Int = prefs.getInt("start_day_$storeId", 1).coerceIn(1, MAX_START_DAY)

    fun setStartDay(storeId: String, day: Int) =
        prefs.edit().putInt("start_day_$storeId", day.coerceIn(1, MAX_START_DAY)).apply()

    /** 오늘 실행 대상이 아니면 언제부터 다시 도는지, 오늘 돌 수 있으면 null */
    fun nextStartDate(storeId: String): LocalDate? =
        nextStart(CheckInHistory.today(), resumeDate(storeId), startDay(storeId))

    /**
     * 이 날부터 다시 실행 (그 전날까지는 빠짐). 날짜가 지났으면 null.
     * 사용자가 정하는 게 아니라 원스토어 출석판을 다 채웠을 때 다음 달 1일로 자동 설정됨.
     */
    fun resumeDate(storeId: String): LocalDate? {
        val d = prefs.getString("resume_$storeId", null)?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
            ?: return null
        if (!d.isAfter(CheckInHistory.today())) {   // 그날이 됨 → 쉬기 끝
            prefs.edit().remove("resume_$storeId").apply()
            return null
        }
        return d
    }

    fun setResumeDate(storeId: String, date: LocalDate?) = prefs.edit().apply {
        if (date == null) remove("resume_$storeId") else putString("resume_$storeId", date.toString())
    }.apply()

    companion object {
        /** 2월에도 있는 날까지만 */
        const val MAX_START_DAY = 28

        /** 12시간 59분 (고르는 휠의 끝) */
        const val MAX_SCREEN_OFF_MINUTES = 12 * 60 + 59

        const val THEME_SYSTEM = 0
        const val THEME_LIGHT = 1
        const val THEME_DARK = 2

        fun weekStart(d: LocalDate): LocalDate = d.with(java.time.temporal.TemporalAdjusters.previousOrSame(java.time.DayOfWeek.MONDAY))

        /** 판 다 채움(resume) 과 매달 시작일(startDay) 을 합쳐 다음 실행일. 오늘이면 null */
        fun nextStart(today: LocalDate, resume: LocalDate?, startDay: Int): LocalDate? {
            var d = if (resume != null && resume.isAfter(today)) resume else today
            if (d.dayOfMonth < startDay) d = d.withDayOfMonth(startDay)
            return if (d == today) null else d
        }
    }
}
