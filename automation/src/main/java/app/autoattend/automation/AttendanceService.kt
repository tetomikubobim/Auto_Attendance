package app.autoattend.automation

import android.accessibilityservice.AccessibilityService
import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityWindowInfo
import android.widget.Toast
import androidx.core.content.ContextCompat
import app.autoattend.automation.trigger.CheckInNotifier
import app.autoattend.automation.trigger.LockCheck
import app.autoattend.automation.trigger.ScreenOffTimer
import app.autoattend.automation.update.UpdateChecker
import app.autoattend.core.data.AppSettings
import app.autoattend.core.data.CheckInHistory
import app.autoattend.core.model.CheckInStatus
import app.autoattend.core.model.RunResult
import app.autoattend.core.store.StoreRegistryProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 시스템이 켜 두는 접근성 서비스. 하는 일:
 *  - 잠금 해제(USER_PRESENT) 때 오늘 안 한 출석체크 자동 실행
 *  - 화면(앱)에서 요청한 즉시 실행
 * 화면이 꺼져 있거나 잠겨 있으면 다른 앱을 누를 수 없으므로 실행하지 않는다.
 */
class AttendanceService : AccessibilityService() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private lateinit var orchestrator: CheckInOrchestrator
    private lateinit var driver: AccessibilityUiDriver
    private lateinit var overlay: ControlOverlay

    private val unlockReceiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            if (i.action == Intent.ACTION_SCREEN_OFF) return onScreenOff()
            screenOffByUs = false   // 이미 꺼진 화면을 끄려 했으면 표시가 남아, 다음에 사용자가 끈 걸 우리가 끈 걸로 봄
            markUnlocked()
            if (i.action != Intent.ACTION_USER_PRESENT) return
            UpdateChecker.checkIfDue(c)   // 하루 한 번
            onUnlocked()
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        val registry = (application as StoreRegistryProvider).storeRegistry
        driver = AccessibilityUiDriver(this)
        orchestrator = CheckInOrchestrator(applicationContext, registry, driver, dumpScreen = { name, header ->
            runCatching { NodeDumper.dump(this, appRoots(), name, header).name }.getOrNull()
        })
        overlay = ControlOverlay(this, orchestrator.control)
        // USER_PRESENT 는 시스템 방송이라 NOT_EXPORTED 여도 받는다
        ContextCompat.registerReceiver(
            this, unlockReceiver, IntentFilter(Intent.ACTION_USER_PRESENT).apply {
                addAction(Intent.ACTION_SCREEN_OFF)
                addAction(Intent.ACTION_SCREEN_ON)
            },
            ContextCompat.RECEIVER_NOT_EXPORTED
        )
        instance = this
        // 서비스가 켜진 시점에 이미 잠금 해제 상태일 수 있음 (설정에서 방금 켠 경우 등)
        if (isUsable()) {
            markUnlocked()
            onUnlocked()
        }
    }

    /** 화면 끈 뒤 실행 알람을 걸고, 끄자마자 잠기는지 봄 (잠금 안내용) */
    private fun onScreenOff() {
        val at = SystemClock.elapsedRealtime()
        val wasUnlocked = unlocked
        unlocked = false
        if (screenOffByUs) { screenOffByUs = false; return }   // 우리가 끈 건 원래 바로 잠김
        if (wasUnlocked) ScreenOffTimer.start(this)   // 잠금 화면만 켜졌다 꺼진 거면 걸려 있던 알람을 그대로 둠
        scope.launch {
            delay(LockCheck.CHECK_AFTER_MS)
            LockCheck.afterScreenOff(this@AttendanceService, wasUnlocked, SystemClock.elapsedRealtime() - at)
        }
    }

    @Volatile private var screenOffByUs = false

    /** 화면이 켜진 뒤 잠금이 풀렸는지 (메인 스레드에서만 씀) */
    private var unlocked = false

    private fun markUnlocked() {
        if (!isUsable()) return
        unlocked = true
        ScreenOffTimer.cancel(this)   // 폰을 다시 쓰는 중
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit
    override fun onInterrupt() = Unit

    override fun onDestroy() {
        instance = null
        if (::overlay.isInitialized) overlay.hide()
        runCatching { unregisterReceiver(unlockReceiver) }
        ScreenOffTimer.cancel(this)
        scope.cancel()
        super.onDestroy()
    }

    /**
     * 잠금 해제됨. 사용자가 "잠금 해제 시 자동 실행" 을 직접 켠 경우에만 실행.
     * (예약·중단 뒤에는 알림만 남기고, 사용자가 알림을 눌러야 실행한다)
     */
    private fun onUnlocked() {
        if (!AppSettings(this).autoOnUnlock) return
        if (orchestrator.pending(force = false).isEmpty()) {
            CheckInNotifier.cancelPending(this)
            return
        }
        if (AppSettings(this).stoppedToday || !orchestrator.shouldRunOnUnlock()) return
        scope.launch {
            delay(UNLOCK_DELAY_MS)   // 잠금 화면 애니메이션이 끝나고 홈이 뜰 때까지
            if (isUsable()) runCheckIn(force = false)
        }
    }

    /**
     * 화면 앱·예약 알람에서 호출. false = 이미 실행 중 또는 실행 불가(화면 꺼짐/잠김)
     * lockAfter: 끝나면 화면을 다시 끔 (예약 시간에 우리가 화면을 켠 경우)
     */
    fun requestRun(force: Boolean, onlyStoreId: String? = null, lockAfter: Boolean = false): Boolean {
        if (orchestrator.isRunning || !isUsable()) return false
        if (lockAfter) lockAfterRun = true
        scope.launch { runCheckIn(force, onlyStoreId) }
        return true
    }

    /** 이미 돌고 있는 실행이 끝나면 화면을 끔 (예약으로 화면을 켰는데 잠금해제 감지가 먼저 실행을 시작한 경우). 도는 게 없으면 false */
    fun lockAfterCurrentRun(): Boolean {
        if (!orchestrator.isRunning) return false
        lockAfterRun = true
        return true
    }

    @Volatile private var lockAfterRun = false

    private suspend fun runCheckIn(force: Boolean, onlyStoreId: String? = null) {
        // 실행하는 동안만 재생/멈춤/리트라이 버튼을 띄움. 이미 다른 실행이 돌고 있어 시작을 못 했으면 그쪽 버튼을 건드리지 않음
        var started = false
        val results = try {
            orchestrator.run(force, onlyStoreId, onProgress = { toast(it) }, onStart = {
                started = true
                overlay.show(); driver.overlay = overlay
            })
        } finally {
            if (started) {
                driver.overlay = null
                overlay.hide()
            }
        } ?: return
        val interrupted = results.any { it.status == CheckInStatus.INTERRUPTED }
        val failed = results.filter { it.status == CheckInStatus.FAILED }
        if (failed.isNotEmpty()) notifyFailures(failed)
        notifyExchange(results)
        notifyBoardFull(results)
        if (lockAfterRun) {
            lockAfterRun = false
            // 사용자가 다른 앱을 쓰러 간 거면 화면을 끄면 안 됨 (화면이 꺼져 중단된 거면 이미 꺼져 있음)
            // 화면 끄기 동작은 Android 9(28)부터. 8.x 에서는 시스템 화면 꺼짐 시간에 맡김
            if (!interrupted && Build.VERSION.SDK_INT >= 28) {
                screenOffByUs = true
                if (!performGlobalAction(GLOBAL_ACTION_LOCK_SCREEN)) screenOffByUs = false
            }
        }
        if (interrupted) {
            AppSettings(this).stoppedToday = true
            // 저절로 다시 시작하지 않음. 알림을 남기고, 사용자가 누르면 이어서
            if (orchestrator.pending(force = false).isNotEmpty()) {
                CheckInNotifier.showInterrupted(this)
                toast("출석체크를 멈췄어요. 알림을 누르면 이어서 해요")
            } else {
                toast("출석체크를 멈췄어요")   // 강제 실행이었고 오늘 몫은 이미 끝남
            }
            return
        }
        if (orchestrator.pending(force = false).isEmpty()) {
            CheckInNotifier.cancelPending(this)
            // 오늘 몫을 다 했으면 지난 실패 알림은 의미 없음 (이번 실행이 실패했으면 남김: 강제 실행 실패 등)
            if (failed.isEmpty()) CheckInNotifier.cancelFailed(this)
        }
        if (results.isEmpty()) return
        results.singleOrNull()?.takeIf { it.status == CheckInStatus.SKIPPED }?.let {
            return toast("${orchestrator.displayName(it.storeId)}: ${it.message}")
        }
        val ok = results.count { it.status.countsAsDone }
        val fail = results.count { it.status == CheckInStatus.FAILED }
        toast("출석체크 끝: 성공 $ok" + if (fail > 0) ", 실패 $fail (앱에서 기록 확인)" else "")
    }

    val isRunning: Boolean get() = orchestrator.isRunning

    /** 오늘 할 출석체크가 남아 있는지 (예약 알람이 확인용으로 씀) */
    fun hasPending(): Boolean = orchestrator.pending(force = false).isNotEmpty()

    /** 저절로 돌려도 되는지: 할 게 남았고, 오늘 여러 번 실패한 것만 남은 게 아님 */
    fun shouldRunByItself(): Boolean = orchestrator.shouldRunOnUnlock()

    /** 앱 창들 (팝업 포함). 없으면 활성 창 */
    private fun appRoots() = windows.filter { it.type == AccessibilityWindowInfo.TYPE_APPLICATION }
        .mapNotNull { it.root }
        .ifEmpty { listOfNotNull(rootInActiveWindow) }

    /** 재시도까지 실패한 스토어 알림. 같은 단계에서 FAIL_DAYS_UI_CHANGED 일 이상 실패면 화면 변경 의심 */
    private fun notifyFailures(failed: List<RunResult>) {
        val history = CheckInHistory(this)
        var uiChanged = false
        val lines = failed.map { r ->
            val days = history.failStreak(r.storeId)
            if (days >= FAIL_DAYS_UI_CHANGED) uiChanged = true
            buildString {
                append(orchestrator.displayName(r.storeId)).append(": ").append(r.message)
                if (days >= FAIL_DAYS_UI_CHANGED) append(" (같은 단계 ${days}일째)")
            }
        }
        val files = failed.joinToString(", ") { CheckInOrchestrator.failDumpName(it.storeId) }
        CheckInNotifier.showFailed(this, uiChanged, lines + "실패 화면: Android/data/$packageName/files/dumps/$files")
    }

    /** 보상 교환을 시도했으면 결과 알림 (받은 보상 / 안 한 이유) */
    private fun notifyExchange(results: List<RunResult>) {
        for (r in results) {
            val store = orchestrator.displayName(r.storeId)
            val dump = "Android/data/$packageName/files/dumps/${CheckInOrchestrator.EXCHANGE_DUMP}"
            when (r.status) {
                CheckInStatus.EXCHANGED -> CheckInNotifier.showExchange(this, "$store 보상 교환 완료", r.message)
                CheckInStatus.EXCHANGE_UNSURE ->
                    CheckInNotifier.showExchange(this, "$store 교환 결과 확인 필요", "${r.message}\n쿠폰함을 확인해 주세요 (다시 누르지 않음)")
                CheckInStatus.EXCHANGE_SKIPPED ->
                    CheckInNotifier.showExchange(this, "$store 교환 안 함", "${r.message}\n화면: $dump")
                else -> Unit
            }
        }
    }

    /** 이번 달 출석판을 다 채워 쉬기 시작했으면 알림 */
    private fun notifyBoardFull(results: List<RunResult>) {
        for (r in results) {
            if (r.resumeOn == null) continue
            val next = AppSettings(this).nextStartDate(r.storeId) ?: continue   // 매달 시작일 설정까지 반영
            CheckInNotifier.showBoardFull(
                this, "${orchestrator.displayName(r.storeId)} 이번 달 출석을 다 채웠어요",
                "${next.monthValue}월 ${next.dayOfMonth}일부터 다시 출석해요",
            )
        }
    }

    private fun isUsable(): Boolean {
        val pm = getSystemService(PowerManager::class.java)
        val km = getSystemService(KeyguardManager::class.java)
        return pm.isInteractive && !km.isKeyguardLocked
    }

    private suspend fun toast(msg: String) = withContext(Dispatchers.Main) {
        Toast.makeText(this@AttendanceService, msg, Toast.LENGTH_SHORT).show()
    }

    companion object {
        private const val UNLOCK_DELAY_MS = 2_500L
        private const val FAIL_DAYS_UI_CHANGED = 2

        /** 서비스가 켜져 있을 때만 non-null */
        @Volatile
        var instance: AttendanceService? = null
            private set

        /** 설정 > 접근성 에서 이 서비스가 켜져 있는지 */
        fun isEnabled(context: Context): Boolean {
            val me = ComponentName(context, AttendanceService::class.java)
            val enabled = Settings.Secure.getString(
                context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
            ) ?: return false
            return enabled.split(':').any { ComponentName.unflattenFromString(it) == me }
        }
    }
}
