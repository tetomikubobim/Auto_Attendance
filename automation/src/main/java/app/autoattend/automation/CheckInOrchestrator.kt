package app.autoattend.automation

import android.content.Context
import android.content.pm.PackageManager
import android.util.Log
import app.autoattend.core.data.AppSettings
import app.autoattend.core.data.CheckInHistory
import app.autoattend.core.model.CheckInStatus
import app.autoattend.core.model.ExchangeStatus
import app.autoattend.core.model.RunResult
import app.autoattend.core.model.Scenario
import app.autoattend.core.scenario.RetryRequested
import app.autoattend.core.scenario.RunControl
import app.autoattend.core.scenario.ScenarioRunner
import app.autoattend.core.scenario.ScenarioSource
import app.autoattend.core.store.StorePlugin
import app.autoattend.core.store.StoreRegistry
import app.autoattend.core.ui.UiDriver
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex

/** 어떤 스토어를 돌릴지 고르고, 실행·재시도·기록까지 */
internal class CheckInOrchestrator(
    private val context: Context,
    private val registry: StoreRegistry,
    private val driver: UiDriver,
    /** 지금 화면을 fileName 으로 저장, 저장한 파일 이름 반환 (실패 시 null) */
    private val dumpScreen: (fileName: String, header: String) -> String? = { _, _ -> null },
) {
    private val history = CheckInHistory(context)
    private val settings = AppSettings(context)
    private val mutex = Mutex()

    /** 화면 위 재생/멈춤/리트라이 버튼이 바꾸는 값 */
    val control = RunControl()

    val isRunning get() = mutex.isLocked

    fun displayName(storeId: String) = registry.all.firstOrNull { it.id == storeId }?.displayName ?: storeId

    /**
     * 실행할 대상: 켜져 있고, 시작일 전(매달 N일부터·판 다 채움)이 아니고, force 가 아니면 오늘 아직 안 한 것.
     * 스토어 앱이 안 깔려 있으면 뺌 (안 빼면 영원히 "안 함"이라 알림·자동 실행이 매번 반복됨).
     * onlyStoreId("이것만 실행")는 사용자가 콕 집은 것이므로 꺼짐·시작일 전이어도 실행.
     */
    fun pending(force: Boolean, onlyStoreId: String? = null): List<StorePlugin> =
        if (onlyStoreId != null) {
            registry.all.filter { it.id == onlyStoreId && (force || !history.isDoneToday(it.id)) }
        } else {
            registry.all.filter {
                settings.isStoreEnabled(it.id) && isInstalled(it.packageName) &&
                    settings.nextStartDate(it.id) == null && (force || !history.isDoneToday(it.id))
            }
        }

    /** 이미 실행 중이면 null */
    suspend fun run(
        force: Boolean,
        onlyStoreId: String? = null,
        onProgress: suspend (String) -> Unit = {},
        /** 실제로 할 게 있어 시작할 때 (버튼 막대 띄우기) */
        onStart: () -> Unit = {},
    ): List<RunResult>? {
        if (!mutex.tryLock()) return null
        try {
            val targets = pending(force, onlyStoreId)
            if (targets.isNotEmpty()) onStart()
            val results = mutableListOf<RunResult>()
            for (store in targets) {
                // 리트라이 버튼 → 이 스토어를 처음부터. 출석 결과는 한 번만 기록 (교환 중 리트라이로 두 번 남지 않게)
                var recorded = false
                while (true) {
                    control.reset()
                    try {
                        onProgress("${store.displayName} 출석체크 중…")
                        val (r, scenario) = runStore(store)
                        if (!recorded || !r.status.countsAsDone) {
                            history.record(r)
                            r.resumeOn?.let { settings.setResumeDate(store.id, it) }
                            results += r
                            recorded = true
                        }
                        // 사용자가 끼어들었으면 남은 스토어도 멈추고, 사용자를 홈으로 보내지도 않음
                        if (r.status == CheckInStatus.INTERRUPTED) return results
                        // 출석이 된 화면에서 이어서 보상 교환 (설정에서 켰고, 이번 주에 아직 안 눌렀을 때만)
                        if (r.status.countsAsDone && scenario?.exchange != null && settings.autoExchange &&
                            !settings.exchangedThisWeek(store.id)
                        ) {
                            val xs = runExchange(store, scenario)
                            for (x in xs) { history.record(x); results += x }
                            if (xs.any { it.status == CheckInStatus.INTERRUPTED }) return results
                        }
                        break
                    } catch (e: RetryRequested) {
                        Log.d(TAG, "[${store.id}] 리트라이 — 처음부터 다시")
                        onProgress("${store.displayName} 처음부터 다시")
                    }
                }
            }
            if (targets.isNotEmpty()) driver.home()
            return results
        } finally {
            mutex.unlock()
        }
    }

    /** 점검: 지금 화면에서 교환 확인만 하고 누르지 않음. 결과 문구 반환 */
    suspend fun checkExchange(): String {
        if (!mutex.tryLock()) return "실행 중이라 점검 못 함"
        try {
            val store = registry.all.firstOrNull { s ->
                runCatching { ScenarioSource.load(context, s).exchange != null }.getOrDefault(false) &&
                    driver.foregroundPackage() == s.packageName
            } ?: return "교환 페이지가 맨 앞에 없음"
            val scenario = ScenarioSource.load(context, store)
            val runner = ScenarioRunner(driver, log = { Log.d(TAG, "[${store.id}] 점검 $it") })
            val x = runner.runExchange(scenario, scenario.exchange!!, dryRun = true)
            Log.d(TAG, "[${store.id}] 교환 점검: $x")
            if (x.status != ExchangeStatus.READY) dumpScreen(EXCHANGE_DUMP, "${store.displayName} 교환 점검\n${x.message}")
            return "${x.status}: ${x.message}"
        } finally {
            mutex.unlock()
        }
    }

    /**
     * 보상 교환. 기록·알림할 결과들을 돌려주고, 스탬프가 모자란 평범한 날은 비어 있음 (기록 안 함).
     * 버튼을 눌렀으면(결과를 확인 못 했어도) 이번 주엔 다시 누르지 않는다.
     */
    private suspend fun runExchange(store: StorePlugin, scenario: Scenario): List<RunResult> {
        val spec = scenario.exchange ?: return emptyList()
        val runner = ScenarioRunner(driver, log = { Log.d(TAG, "[${store.id}] $it") }, control = control)
        val x = runner.runExchange(scenario, spec)
        Log.d(TAG, "[${store.id}] 교환 결과: $x")
        if (x.clicked) settings.markExchanged(store.id)
        val name = spec.name
        val result = when (x.status) {
            ExchangeStatus.NOT_FULL -> null
            ExchangeStatus.EXCHANGED -> RunResult(store.id, CheckInStatus.EXCHANGED,
                "$name 교환: " + (x.reward ?: "받은 보상 못 읽음 (쿠폰함 확인)"))
            ExchangeStatus.UNSURE -> {
                dumpScreen(EXCHANGE_DUMP, "${store.displayName} 교환 확인 못 함\n${x.message}")
                RunResult(store.id, CheckInStatus.EXCHANGE_UNSURE, "$name: ${x.message}")
            }
            ExchangeStatus.READY -> null
            ExchangeStatus.INTERRUPTED -> {
                val stop = RunResult(store.id, CheckInStatus.INTERRUPTED, "$name 교환 중: ${x.message}")
                // 이미 누른 뒤 끊겼으면 쿠폰함을 확인하라고 따로 알림
                if (x.clicked) return listOf(
                    RunResult(store.id, CheckInStatus.EXCHANGE_UNSURE, "$name: 교환 버튼을 누른 뒤 중단됨 (${x.message})"), stop,
                )
                stop
            }
            ExchangeStatus.BOARD_CHANGED, ExchangeStatus.FAILED -> {
                dumpScreen(EXCHANGE_DUMP, "${store.displayName} 교환 안 함\n${x.message}")
                RunResult(store.id, CheckInStatus.EXCHANGE_SKIPPED, "$name: ${x.message}")
            }
        }
        return listOfNotNull(result)
    }

    private suspend fun runStore(store: StorePlugin): Pair<RunResult, Scenario?> {
        if (!isInstalled(store.packageName)) {
            return RunResult(store.id, CheckInStatus.SKIPPED, "앱이 설치되어 있지 않음") to null
        }
        val scenario = try {
            ScenarioSource.load(context, store)
        } catch (e: Exception) {
            return RunResult(store.id, CheckInStatus.FAILED, "시나리오 오류: ${e.message}") to null
        }
        val runner = ScenarioRunner(driver, log = { Log.d(TAG, "[${store.id}] $it") }, control = control)
        var result = RunResult(store.id, CheckInStatus.FAILED)
        for (attempt in 1..MAX_ATTEMPTS) {
            result = try {
                runner.run(scenario)
            } catch (e: CancellationException) {
                throw e
            } catch (e: RetryRequested) {
                throw e
            } catch (e: Exception) {
                RunResult(store.id, CheckInStatus.FAILED, "예외: ${e.message}")
            }
            if (result.status != CheckInStatus.FAILED) break   // INTERRUPTED 도 재시도 안 함
            Log.w(TAG, "[${store.id}] 시도 $attempt 실패: ${result.message}")
            // 시도마다 막힌 화면 그림+구조 (dumps/captures/<날짜>/, 덮어쓰지 않음). 1차만 실패하고 2차에 되면 원인이 안 남아서
            runCatching { driver.capture("fail_${store.id}_try$attempt") }
            if (attempt == MAX_ATTEMPTS) {
                // 홈으로 나가기 전에, 막힌 화면 그대로 저장 (스토어당 1개 덮어쓰기)
                val header = "${store.displayName} 실패 ${java.time.ZonedDateTime.now(CheckInHistory.ZONE)}\n${result.message}"
                dumpScreen(failDumpName(store.id), header)?.let { Log.w(TAG, "[${store.id}] 실패 화면 저장: $it") }
            }
            // 재시도 전에 홈으로 나가지 않음: 홈 직후엔 시스템이 앱 띄우기를 막아서(실기기 S23 확인) 재시도가 항상 실패했음.
            // launch 가 CLEAR_TASK 로 첫 화면부터 다시 띄우므로 홈은 필요 없다.
        }
        return result to scenario
    }

    private fun isInstalled(pkg: String) = try {
        context.packageManager.getPackageInfo(pkg, 0); true
    } catch (e: PackageManager.NameNotFoundException) {
        false
    }

    companion object {
        private const val TAG = "AutoAttend"
        private const val MAX_ATTEMPTS = 2

        fun failDumpName(storeId: String) = "fail_$storeId.txt"
        const val EXCHANGE_DUMP = "exchange.txt"
    }
}
