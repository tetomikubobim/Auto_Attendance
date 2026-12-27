package app.autoattend.automation.update

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Log
import app.autoattend.automation.trigger.CheckInNotifier
import app.autoattend.core.update.ReleaseVersion
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread

/**
 * GitHub 최신 릴리스를 하루 한 번 확인해 새 버전이면 알림 (버전마다 한 번) + 앱 화면에 카드.
 * 앱을 열 때와 잠금을 풀 때 부른다. 내려받기·설치는 사용자가 직접.
 */
object UpdateChecker {

    private const val TAG = "AutoAttend"
    private const val REPO = "tetomikubobim/Auto_Attendance"
    private const val DAY_MS = 24 * 60 * 60 * 1000L
    private const val RETRY_MS = 60 * 60 * 1000L   // 실패하면 한 시간 뒤
    private const val TIMEOUT_MS = 10_000

    private val running = AtomicBoolean(false)

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences("update", Context.MODE_PRIVATE)

    fun downloadPage() = Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/$REPO/releases/latest"))

    /** 지금 깔린 것보다 새 버전이 있으면 그 태그, 없으면 null (마지막 확인 결과 기준) */
    fun available(context: Context): String? =
        prefs(context).getString("latest", null)?.takeIf { ReleaseVersion.isNewer(it, installed(context)) }

    fun checkIfDue(context: Context) {
        val app = context.applicationContext
        val now = System.currentTimeMillis()
        // 폰 시계를 뒤로 돌린 경우 오래 막히지 않게, 하루 넘게 남았으면 그냥 확인
        if (prefs(app).getLong("next_at", 0) - now in 1..DAY_MS) return
        if (!running.compareAndSet(false, true)) return
        thread(name = "update-check") {
            try {
                check(app, now)
            } catch (e: Exception) {
                Log.w(TAG, "업데이트 확인 실패", e)
            } finally {
                running.set(false)
            }
        }
    }

    private fun check(app: Context, now: Long) {
        prefs(app).edit().putLong("next_at", now + RETRY_MS).apply()
        val tag = ReleaseVersion.tagOf(fetch()) ?: return
        prefs(app).edit().putString("latest", tag).putLong("next_at", now + DAY_MS).apply()
        if (available(app) == null || prefs(app).getString("notified", null) == tag) return
        if (CheckInNotifier.showUpdate(app, tag, downloadPage())) {
            prefs(app).edit().putString("notified", tag).apply()
        }
    }

    private fun fetch(): String {
        val c = URL("https://api.github.com/repos/$REPO/releases/latest").openConnection() as HttpURLConnection
        try {
            c.connectTimeout = TIMEOUT_MS
            c.readTimeout = TIMEOUT_MS
            c.setRequestProperty("Accept", "application/vnd.github+json")
            c.setRequestProperty("User-Agent", "AutoAttendance")
            if (c.responseCode != 200) error("HTTP ${c.responseCode}")
            return c.inputStream.bufferedReader().use { it.readText() }
        } finally {
            c.disconnect()
        }
    }

    private fun installed(context: Context): String =
        context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: ""
}
