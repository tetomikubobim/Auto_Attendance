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
 * 지금 잠겨 있지 않을 때만 쓰는 투명 화면 (잠금 없음·밀기, 또는 보안 잠금이지만 아직 풀려 있는 때). 알람 앱처럼 화면을 켜고 잠금 화면(스와이프)을 넘긴 뒤
 * 출석체크를 시키고 바로 사라진다. 출석체크가 끝나면 서비스가 화면을 다시 끈다.
 */
class WakeActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val km = getSystemService(KeyguardManager::class.java)
        if (km.isDeviceLocked) {   // 그 사이 잠겼으면 PIN 화면을 띄우지 않고 알림으로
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
            // 넘길 잠금 화면이 없을 때도 오류로 옴 (잠금 없음, 자동 잠금 시간 전) → 풀려 있으면 그냥 실행
            override fun onDismissError() = if (km.isKeyguardLocked) fallback() else start()
            override fun onDismissCancelled() = fallback()
        })
    }

    private fun start() {
        // 잠금 화면이 완전히 사라지고 나서
        Handler(Looper.getMainLooper()).postDelayed({
            val service = AttendanceService.instance
            if (service == null || !service.requestRun(force = false, lockAfter = true)) {
                // 이미 잠금해제 감지로 실행 중이면 그쪽이 끝나고 화면을 끄게. 그것도 아니면 못 한 것이므로 알림
                if (service?.lockAfterCurrentRun() != true) ScheduleReceiver.notifyPending(this)
            }
            finish()
        }, 1_000)
    }

    private fun fallback() {
        ScheduleReceiver.notifyPending(this)
        finish()
    }
}
