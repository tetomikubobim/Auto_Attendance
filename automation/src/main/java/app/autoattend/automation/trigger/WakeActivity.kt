package app.autoattend.automation.trigger

import android.app.Activity
import android.app.KeyguardManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.WindowManager
import app.autoattend.automation.AttendanceService

/**
 * 보안 잠금이 없을 때만 쓰는 투명 화면. 알람 앱처럼 화면을 켜고 잠금 화면(스와이프)을 넘긴 뒤
 * 출석체크를 시키고 바로 사라진다. 출석체크가 끝나면 서비스가 화면을 다시 끈다.
 */
class WakeActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val km = getSystemService(KeyguardManager::class.java)
        if (km.isDeviceSecure) {   // 그 사이 잠금을 설정했으면 화면을 켜지 않고 알림으로
            ScheduleReceiver.notifyPending(this)
            finish()
            return
        }
        if (Build.VERSION.SDK_INT >= 27) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        } else {   // Android 8.0 (26) 에는 위 함수가 없어 그대로 부르면 앱이 죽음
            @Suppress("DEPRECATION")
            window.addFlags(WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON)
        }
        km.requestDismissKeyguard(this, object : KeyguardManager.KeyguardDismissCallback() {
            override fun onDismissSucceeded() = start()
            override fun onDismissError() = fallback()
            override fun onDismissCancelled() = fallback()
        })
    }

    private fun start() {
        // 잠금 화면이 완전히 사라지고 나서
        Handler(Looper.getMainLooper()).postDelayed({
            val service = AttendanceService.instance
            if (service == null || !service.requestRun(force = false, lockAfter = true)) {
                // 이미 잠금해제 감지로 실행 중이면 그쪽이 끝나고 화면을 끄게
                service?.lockAfterCurrentRun()
            }
            finish()
        }, 1_000)
    }

    private fun fallback() {
        ScheduleReceiver.notifyPending(this)
        finish()
    }
}
