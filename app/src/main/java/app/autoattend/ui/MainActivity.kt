package app.autoattend.ui

import android.Manifest
import android.app.AlertDialog
import android.app.KeyguardManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.lightColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.lifecycleScope
import app.autoattend.automation.AttendanceService
import app.autoattend.automation.trigger.CheckInNotifier
import app.autoattend.automation.trigger.CheckInScheduler
import app.autoattend.automation.trigger.ScreenOffTimer
import app.autoattend.automation.trigger.LockCheck
import app.autoattend.automation.trigger.LockTip
import app.autoattend.automation.update.UpdateChecker
import app.autoattend.automation.update.UpdateInstaller
import app.autoattend.core.data.AppSettings
import app.autoattend.core.data.CheckInHistory
import app.autoattend.core.model.CheckInStatus
import app.autoattend.core.model.RunResult
import app.autoattend.core.scenario.ScenarioSource
import app.autoattend.core.store.StorePlugin
import app.autoattend.core.store.installedPackage
import app.autoattend.core.store.StoreRegistryProvider
import app.autoattend.core.store.installedSummary
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : ComponentActivity() {

    private val notifPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { }
    private val settings by lazy { AppSettings(this) }

    /** 지금 어두운 테마인지. 테마 고르기 대화상자도 같은 테마로 띄우려고 */
    private var darkNow = false

    private fun dialogTheme() =
        if (darkNow) android.R.style.Theme_Material_Dialog_Alert else android.R.style.Theme_Material_Light_Dialog_Alert

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        // 최근 앱 목록에서 다시 열면 예전 알림의 실행 표시가 그대로 딸려 옴 → 방금 누른 알림이 아니므로 실행하지 않음
        val replayed = savedInstanceState != null || intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0
        if (!replayed) handleRunPending(intent)
        if (Build.VERSION.SDK_INT >= 33 && !settings.askedNotification) {
            settings.askedNotification = true
            notifPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
        val stores = (application as StoreRegistryProvider).storeRegistry.all
        setContent {
            var themeMode by remember { mutableIntStateOf(settings.themeMode) }
            val dark = when (themeMode) {
                AppSettings.THEME_LIGHT -> false
                AppSettings.THEME_DARK -> true
                else -> isSystemInDarkTheme()
            }
            darkNow = dark
            LaunchedEffect(dark) {
                // 상태바·내비게이션 바 글자색도 고른 테마에 맞춤
                val t = android.graphics.Color.TRANSPARENT
                val style = if (dark) SystemBarStyle.dark(t) else SystemBarStyle.light(t, t)
                enableEdgeToEdge(statusBarStyle = style, navigationBarStyle = style)
            }
            MaterialTheme(colorScheme = if (dark) darkColorScheme() else lightColorScheme()) {
                CompositionLocalProvider(LocalStatus provides if (dark) DarkStatus else LightStatus) {
                    Surface(Modifier.fillMaxSize()) {
                        MainScreen(stores, themeMode) { themeMode = it; settings.themeMode = it }
                    }
                }
            }
        }
    }

    /** 업데이트 버튼 상태. null = 가만히, 아니면 버튼에 보여 줄 말 ("확인 중…", "받는 중 30%") */
    private var updateBusy by mutableStateOf<String?>(null)

    private fun checkUpdate() {
        if (updateBusy != null) return
        updateBusy = "확인 중…"
        lifecycleScope.launch {
            try {
                toast(when (UpdateChecker.checkNow(this@MainActivity)) {
                    UpdateChecker.Result.NEW -> "새 버전이 있어요. 업데이트를 눌러 주세요"
                    UpdateChecker.Result.LATEST -> "최신 버전이에요"
                    UpdateChecker.Result.FAILED -> "확인하지 못했어요. 인터넷 연결을 봐 주세요"
                })
            } finally {
                updateBusy = null
            }
        }
    }

    /** 새 버전을 받아 설치 창을 띄움 */
    private fun startUpdate() {
        if (updateBusy != null) return
        if (!UpdateInstaller.allowed(this)) {
            toast("이 앱의 설치를 허용한 뒤 돌아와서 다시 눌러 주세요")
            runCatching { startActivity(UpdateInstaller.permissionPage(this)) }.onFailure { openDownloadPage() }
            return
        }
        updateBusy = "받는 중…"
        lifecycleScope.launch {
            try {
                val file = UpdateInstaller.download(this@MainActivity) { p -> runOnUiThread { if (updateBusy != null) updateBusy = "받는 중 $p%" } }
                // 받는 동안 다른 앱으로 갔으면 갑자기 설치 창을 띄우지 않음
                if (lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) {
                    startActivity(UpdateInstaller.installPage(this@MainActivity, file))
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                android.util.Log.w("AutoAttend", "업데이트 받기 실패", e)
                toast("받지 못했어요. 내려받기 페이지를 열게요")
                openDownloadPage()
            } finally {
                updateBusy = null
            }
        }
    }

    private fun openDownloadPage() {
        runCatching { startActivity(UpdateChecker.downloadPage()) }.onFailure { toast("브라우저를 열지 못했어요") }
    }

    override fun onResume() {
        super.onResume()
        UpdateChecker.checkIfDue(this)
        // 알림을 눌러 바로 실행하러 온 거면 스토어로 넘어가니 다음에 앱을 열 때 보여 줌
        if (!startedRun && AttendanceService.instance?.isRunning != true) LockCheck.take(this)?.let(::showLockTip)
        startedRun = false
        if (wentToAccessibility) {
            wentToAccessibility = false
            // "제한된 설정" 은 Android 13 부터. 켜고 돌아왔으면 안내 안 함
            if (Build.VERSION.SDK_INT >= 33 && !AttendanceService.isEnabled(this)) showGuide("접근성이 안 켜졌어요", ACCESS_GUIDE)
        }
    }

    /** "켜기"를 눌러 접근성 설정에 다녀오는 중 */
    private var wentToAccessibility = false

    /** 방금 알림을 눌러 실행을 시작했는지 */
    private var startedRun = false

    /** 폰이 잠겨서 자동 출석이 안 된(안 될) 이유와 방법 */
    private fun showLockTip(tip: LockTip) {
        val why = when (tip) {
            LockTip.LOCKED_AT_SCHEDULE -> "폰이 잠겨 있어서 자동으로 못 하고 알림만 보냈어요."
            LockTip.INSTANT_LOCK -> "화면을 끄자마자 폰이 잠겼어요. 이러면 자동으로 못 하고 알림만 와요. \"측면 버튼으로 바로 잠금\"이 해제되지 않은 것 같아요."
        }
        lockDialog("자동 출석이 안 될 수 있어요", why)
            .setNeutralButton("다시 보지 않기") { _, _ -> settings.lockTipMuted = true }
            .show()
    }

    /** 방법마다 바로 밑에 그 설정으로 가는 버튼을 둠. 버튼을 눌러도 창은 안 닫혀서 돌아와 다음 것을 할 수 있음 */
    private fun lockDialog(title: String, intro: String): AlertDialog.Builder {
        val builder = AlertDialog.Builder(this, dialogTheme()).setTitle(title).setNegativeButton("닫기", null)
        val ctx = builder.context
        val dp = resources.displayMetrics.density
        val box = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding((24 * dp).toInt(), (12 * dp).toInt(), (24 * dp).toInt(), 0)
        }
        fun text(t: String) = TextView(ctx, null, 0, android.R.style.TextAppearance_Material_Subhead).apply { text = t }.also(box::addView)
        fun button(t: String, key: String) = box.addView(
            android.widget.Button(ctx, null, android.R.attr.buttonBarButtonStyle).apply {
                text = t
                setOnClickListener { openLockSetting(key) }
            },
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT)
                .apply { gravity = Gravity.END; bottomMargin = (8 * dp).toInt() },
        )
        text("$intro\n")
        text(LOCK_PLACE)
        button("잠금 해제 유지로 이동", "lockscreen_trust_agent")
        text(LOCK_SIDE_KEY)
        button("보안 잠금 상세설정으로 이동", "secured_lock_settings")
        text(LOCK_CAUTION)
        return builder.setView(ScrollView(ctx).apply { addView(box) })
    }

    /**
     * 갤럭시 "잠금화면 및 AOD" 를 열고 key 항목을 강조. 그 안쪽 화면은 다른 앱이 바로 못 엶 (S23 실측).
     * 다른 폰엔 이 화면이 없을 수 있어 보안 설정으로.
     */
    private fun openLockSetting(key: String) {
        val item = Bundle().apply { putString(":settings:fragment_args_key", key) }
        val lock = Intent("android.settings.LOCK_SCREEN_SETTINGS")
            .putExtra(":settings:fragment_args_key", key).putExtra(":settings:show_fragment_args", item)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)   // 열려 있던 설정 화면이 그대로 나오지 않게
        runCatching { startActivity(lock) }
            .recoverCatching { startActivity(Intent(Settings.ACTION_SECURITY_SETTINGS)) }
            .onFailure { toast("설정을 열지 못했어요") }
    }

    private fun lockGuide() = lockDialog("잠금 때문에 안 될 때", LOCK_INTRO).show()

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleRunPending(intent)
    }

    /** "출석체크 대기 중"·"멈췄어요" 알림을 눌러 (잠금을 풀고) 들어온 경우 */
    private fun handleRunPending(intent: Intent?) {
        if (intent?.getBooleanExtra(CheckInNotifier.EXTRA_RUN_PENDING, false) != true) return
        intent.removeExtra(CheckInNotifier.EXTRA_RUN_PENDING)
        val s = AttendanceService.instance ?: return toast("접근성 서비스를 먼저 켜 주세요")
        if (s.hasPending()) startedRun = s.requestRun(force = false)
    }

    @Composable
    private fun MainScreen(stores: List<StorePlugin>, themeMode: Int, onThemeMode: (Int) -> Unit) {
        val history = remember { CheckInHistory(this) }
        // 기록은 서비스가 바꾸므로 화면이 보이는 동안 주기적으로 다시 읽는다
        var tick by remember { mutableIntStateOf(0) }
        var serviceOn by remember { mutableStateOf(false) }
        var showAllLogs by remember { mutableStateOf(false) }
        LifecycleResumeEffect(Unit) {
            serviceOn = AttendanceService.isEnabled(this@MainActivity)
            tick++
            onPauseOrDispose { }
        }
        LaunchedEffect(Unit) {
            while (true) { delay(1_500); tick++; serviceOn = AttendanceService.isEnabled(this@MainActivity) }
        }

        val newVersion = remember(tick, updateBusy) { UpdateChecker.available(this) }
        LazyColumn(
            Modifier.fillMaxSize().safeDrawingPadding().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item { Text("자동 출석체크", style = MaterialTheme.typography.headlineSmall) }
            if (newVersion != null) item { UpdateCard(newVersion) }
            if (!serviceOn) item { ServiceOffCard() }
            items(stores, key = { it.id }) { store ->
                StoreCard(store, settings, history, tick)
            }
            item {
                Button(onClick = {
                    // 오늘 이미 한 스토어는 다시 안 돌림 (강제로 다시 하려면 스토어 카드의 "실행")
                    val s = AttendanceService.instance ?: return@Button toast("접근성 서비스를 먼저 켜 주세요")
                    if (!s.hasPending()) toast("오늘 할 출석체크를 다 했어요") else run(force = false)
                }, enabled = serviceOn, modifier = Modifier.fillMaxWidth()) {
                    Text("전체 실행")
                }
            }
            item { SettingsCard(settings, themeMode, onThemeMode, newVersion) }

            val recent = tick.let { history.recent().take(if (showAllLogs) MAX_LOG_ROWS else LOG_ROWS) }
            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("최근 기록", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                    TextButton(onClick = { showAllLogs = !showAllLogs }) { Text(if (showAllLogs) "접기" else "더 보기") }
                }
            }
            if (recent.isEmpty()) item { Text("없음", color = Color.Gray) }
            items(recent) { r -> LogRow(r, stores) }
        }
    }

    @Composable
    private fun UpdateCard(version: String) = Card(Modifier.fillMaxWidth()) {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("새 버전 $version", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
            Button(onClick = { startUpdate() }, enabled = updateBusy == null) { Text(updateBusy ?: "업데이트") }
        }
    }

    @Composable
    private fun ServiceOffCard() = Card(Modifier.fillMaxWidth()) {
        val c = LocalStatus.current
        Row(Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("접근성 서비스 꺼짐", color = c.red, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
            Button(onClick = { wentToAccessibility = true; startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }) { Text("켜기") }
        }
        TextButton(onClick = { showGuide("접근성이 안 켜질 때", ACCESS_GUIDE) }, modifier = Modifier.padding(horizontal = 4.dp)) { Text("안 켜지나요?") }
    }

    @Composable
    private fun SettingsCard(settings: AppSettings, themeMode: Int, onThemeMode: (Int) -> Unit, newVersion: String?) = Card(Modifier.fillMaxWidth()) {
        var auto by remember { mutableStateOf(settings.autoOnUnlock) }
        var on by remember { mutableStateOf(settings.scheduleEnabled) }
        var minute by remember { mutableIntStateOf(settings.scheduleMinuteOfDay) }
        var whileInUse by remember { mutableStateOf(settings.runWhileInUse) }
        var exchange by remember { mutableStateOf(settings.autoExchange) }
        var showTime by remember { mutableStateOf(false) }
        if (showTime) TimePickDialog(minute, onDismiss = { showTime = false }) {
            showTime = false
            minute = it
            settings.scheduleMinuteOfDay = it
            CheckInScheduler.sync(this@MainActivity)
        }
        var offOn by remember { mutableStateOf(settings.screenOffEnabled) }
        var offMinutes by remember { mutableIntStateOf(settings.screenOffMinutes) }
        var showOff by remember { mutableStateOf(false) }
        val secure = getSystemService(KeyguardManager::class.java).isDeviceSecure
        if (showOff) DurationPickDialog(offMinutes, secure, onDismiss = { showOff = false }) {
            showOff = false
            offMinutes = it
            settings.screenOffMinutes = it   // 다음에 화면을 끌 때부터
        }
        Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
            SwitchRow("잠금 해제 시 자동 실행", auto) { auto = it; settings.autoOnUnlock = it }
            SwitchRow("갤럭시 개근상 자동 교환 (스탬프 7개일 때)", exchange) { exchange = it; settings.autoExchange = it }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("예약 실행 (매일)", modifier = Modifier.weight(1f))
                TextButton(onClick = { showTime = true }) { Text("%02d:%02d".format(minute / 60, minute % 60)) }
                Switch(on, onCheckedChange = {
                    on = it
                    settings.scheduleEnabled = it
                    if (it && Build.VERSION.SDK_INT >= 33) notifPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
                    CheckInScheduler.sync(this@MainActivity)
                    if (it && getSystemService(KeyguardManager::class.java).isDeviceSecure) lockGuide()
                })
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("화면 끄면 실행", modifier = Modifier.weight(1f))
                TextButton(onClick = { showOff = true }) { Text("${durationText(offMinutes)} 뒤") }
                Switch(offOn, onCheckedChange = {
                    offOn = it
                    settings.screenOffEnabled = it
                    if (it && Build.VERSION.SDK_INT >= 33) notifPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
                    if (!it) ScreenOffTimer.cancel(this@MainActivity)
                    if (it && secure) lockGuide()
                })
            }
            if (on || offOn) {
                if (secure) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("폰이 잠겨 있으면 자동으로 못 하고 알림만 와요", style = MaterialTheme.typography.bodySmall,
                            color = Color.Gray, modifier = Modifier.weight(1f))
                        TextButton(onClick = { lockGuide() }) { Text("방법 보기") }
                    }
                }
                if (on) SwitchRow("예약 시간에 폰 사용 중에도 바로 실행", whileInUse) { whileInUse = it; settings.runWhileInUse = it }
                if (!CheckInScheduler.canExact(this@MainActivity)) {
                    Text("정확한 알람 권한 없음 (몇 분 늦을 수 있음)", style = MaterialTheme.typography.bodySmall, color = Color.Gray)
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("화면 테마", modifier = Modifier.weight(1f))
                TextButton(onClick = {
                    AlertDialog.Builder(this@MainActivity, dialogTheme())
                        .setTitle("화면 테마")
                        .setSingleChoiceItems(THEME_LABELS, themeMode) { d, which -> onThemeMode(which); d.dismiss() }
                        .show()
                }) { Text(THEME_LABELS[themeMode]) }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("버전 ${remember { UpdateChecker.installed(this@MainActivity) }}", modifier = Modifier.weight(1f))
                TextButton(onClick = { if (newVersion != null) startUpdate() else checkUpdate() }, enabled = updateBusy == null) {
                    Text(updateBusy ?: if (newVersion != null) "$newVersion 업데이트" else "업데이트 확인")
                }
            }
        }
    }

    @Composable
    private fun SwitchRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) =
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(label, modifier = Modifier.weight(1f))
            Switch(checked, onCheckedChange = onChange)
        }

    /** tick 이 바뀔 때마다 상태를 다시 읽음. 값으로 넘기지 않으면 Compose 가 "바뀐 게 없다"고 카드를 건너뛰어 옛 상태가 남음 */
    @Composable
    private fun StoreCard(store: StorePlugin, settings: AppSettings, history: CheckInHistory, tick: Int) =
        Card(Modifier.fillMaxWidth()) {
            var enabled by remember { mutableStateOf(settings.isStoreEnabled(store.id)) }
            val done = remember(tick) { history.isDoneToday(store.id) }
            val installed = remember(tick) { store.installedPackage(this@MainActivity) != null }
            var startDay by remember { mutableIntStateOf(settings.startDay(store.id)) }
            var showStart by remember { mutableStateOf(false) }
            if (showStart) StartDayDialog(startDay, onDismiss = { showStart = false }) {
                showStart = false
                settings.setStartDay(store.id, it)
                startDay = settings.startDay(store.id)
            }
            val nextStart = remember(tick, startDay) { settings.nextStartDate(store.id) }   // 매 갱신마다 (자정 넘김 반영)
            val failDays = remember(tick) { history.failStreak(store.id) }
            val c = LocalStatus.current
            Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 4.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(store.displayName, style = MaterialTheme.typography.titleMedium)
                        val (status, color) = when {
                            !installed -> "설치 안 됨" to Color.Gray
                            !enabled -> "꺼짐" to Color.Gray
                            failDays >= 2 -> "${failDays}일째 실패 · 화면이 바뀐 듯" to c.red
                            nextStart != null -> "${nextStart.monthValue}/${nextStart.dayOfMonth}부터 시작" to c.orange
                            done -> "오늘 완료" to c.green
                            else -> "오늘 아직" to Color.Gray
                        }
                        Text(status, color = color, style = MaterialTheme.typography.bodyMedium)
                    }
                    Switch(enabled, onCheckedChange = { enabled = it; settings.setStoreEnabled(store.id, it) })
                }
                Row {
                    TextButton(onClick = { run(force = true, onlyStoreId = store.id) }, enabled = installed) { Text("실행") }
                    TextButton(onClick = { showStart = true }) { Text(if (startDay == 1) "시작일: 매일" else "시작일: 매달 ${startDay}일") }
                    if (ScenarioSource.isOverridden(this@MainActivity, store)) {
                        Text("사용자 시나리오", style = MaterialTheme.typography.labelSmall, color = c.blue,
                            modifier = Modifier.align(Alignment.CenterVertically))
                    }
                }
            }
        }

    @Composable
    private fun LogRow(r: RunResult, stores: List<StorePlugin>) {
        val name = stores.firstOrNull { it.id == r.storeId }?.displayName ?: r.storeId
        val c = LocalStatus.current
        val color = when (r.status) {
            CheckInStatus.FAILED -> c.red
            CheckInStatus.SKIPPED -> Color.Gray
            CheckInStatus.INTERRUPTED, CheckInStatus.EXCHANGE_SKIPPED, CheckInStatus.EXCHANGE_UNSURE -> c.orange
            else -> c.green
        }
        val store = stores.firstOrNull { it.id == r.storeId }
        Column(Modifier.fillMaxWidth().clickable { showLog(r, name, store) }) {
            // 실패·중단이면 어느 단계에서 왜 막혔는지 전부. 성공한 기록의 단계는 눌러서 보거나 복사·전송하면 나옴
            val detail = if (r.status in DETAIL_STATUSES) r.steps.ifBlank { r.message } else ""
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("${time(r.timestamp)}  $name  ${r.status.label}", color = color, style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.weight(1f))
                val small = Modifier.defaultMinSize(minWidth = 1.dp)   // 기본 폭이면 제목이 두 줄이 됨
                val pad = PaddingValues(horizontal = 10.dp)
                TextButton(onClick = { copyLog(logText(r, name, store)) }, modifier = small, contentPadding = pad) { Text("복사") }
                TextButton(onClick = { sendLog("$name ${r.status.label}", logText(r, name, store)) }, modifier = small, contentPadding = pad) { Text("전송") }
            }
            if (detail.isNotBlank()) {
                Text(detail, style = MaterialTheme.typography.bodySmall, color = Color.Gray)
            }
        }
    }

    /** 기록 전체 + 원인 찾는 데 필요한 버전들. 복사해서 문의에 붙일 수 있게 (개인정보는 안 넣음) */
    private fun logText(r: RunResult, name: String, store: StorePlugin?): String {
        return listOf(
            "${time(r.timestamp)}  $name  ${r.status.label}",
            r.message.takeIf { it.isNotBlank() && r.status != CheckInStatus.FAILED && r.status != CheckInStatus.INTERRUPTED || r.steps.isBlank() }.orEmpty(),
            r.steps,
            "",
            "앱 ${UpdateChecker.installed(this)} · $name: ${store?.installedSummary(this) ?: "없음"}",
            "${Build.MANUFACTURER} ${Build.MODEL} · Android ${Build.VERSION.RELEASE}",
        ).filterIndexed { i, line -> i !in 1..2 || line.isNotBlank() }.joinToString("\n")
    }

    private fun copyLog(text: String) {
        getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("기록", text))
        if (Build.VERSION.SDK_INT < 33) toast("복사했어요")   // 13+ 는 시스템이 알려 줌
    }

    private fun showLog(r: RunResult, name: String, store: StorePlugin?) {
        val text = logText(r, name, store)
        val dialog = AlertDialog.Builder(this, dialogTheme()).setTitle("기록").setMessage(text)
            .setPositiveButton("복사") { _, _ -> copyLog(text) }
            .setNeutralButton("전송") { _, _ -> sendLog("$name ${r.status.label}", text) }
            .setNegativeButton("닫기", null).show()
        dialog.findViewById<TextView>(android.R.id.message)?.setTextIsSelectable(true)
    }

    /** 내용이 채워진 이슈 작성 화면을 엶. 저절로 보내지 않고, 사용자가 보고 직접 등록 */
    private fun sendLog(title: String, text: String) {
        val page = Uri.parse("https://github.com/tetomikubobim/Auto_Attendance/issues/new").buildUpon()
            .appendQueryParameter("title", title)
            .appendQueryParameter("body", "```\n${CheckInHistory.shorten(text, MAX_ISSUE_TEXT)}\n```\n\n")
            .build()
        runCatching { startActivity(Intent(Intent.ACTION_VIEW, page)) }
            .onSuccess { Toast.makeText(this, "GitHub 로그인이 필요하고, 올리면 누구나 볼 수 있어요", Toast.LENGTH_LONG).show() }
            .onFailure { toast("브라우저를 열지 못했어요. 복사해서 보내 주세요") }
    }

    private fun run(force: Boolean, onlyStoreId: String? = null) {
        val s = AttendanceService.instance ?: return toast("접근성 서비스를 먼저 켜 주세요")
        if (!s.requestRun(force, onlyStoreId)) toast("이미 실행 중입니다")
    }

    private fun showGuide(title: String, text: String) {
        AlertDialog.Builder(this, dialogTheme()).setTitle(title).setMessage(text).setPositiveButton("닫기", null).show()
    }

    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()

    private fun time(ms: Long) = SimpleDateFormat("MM/dd HH:mm", Locale.KOREA).format(Date(ms))

    private companion object {
        /** 기록에 단계·이유를 같이 보여 줄 상태 */
        val DETAIL_STATUSES = setOf(
            CheckInStatus.FAILED, CheckInStatus.INTERRUPTED, CheckInStatus.SKIPPED,
            CheckInStatus.EXCHANGED, CheckInStatus.EXCHANGE_SKIPPED, CheckInStatus.EXCHANGE_UNSURE,
        )
        const val LOG_ROWS = 5
        /** 한글은 주소에서 9배로 길어짐. GitHub 이 받는 주소 길이(약 8천 자)를 안 넘게 */
        const val MAX_ISSUE_TEXT = 700
        // 메뉴 이름은 One UI 8.5 (S23) 기준
        const val LOCK_INTRO = "화면이 꺼져 있어도, 아직 잠기지 않았으면 화면을 켜고 출석해요. 잠겨 있으면 앱이 풀 수 없어서 알림만 보내요."
        // 측면 버튼은 신뢰할 수 있는 장소에서도 똑같이 바로 잠금 → 장소와 상관없이 둘 다 추천. 자동 잠금 시간만 장소 밖 이야기
        val LOCK_PLACE = """
            1. 신뢰할 수 있는 장소 추가 (추천)
            "잠금 해제 유지"에서 집처럼 자주 있는 곳을 추가하세요. 단, 4시간 동안 폰을 안 쓰거나 껐다 켜면 잠겨요.
        """.trimIndent()
        val LOCK_SIDE_KEY = """
            2. 측면 버튼으로 바로 잠금 해제 (추천)
            이 설정이 켜져 있으면 신뢰할 수 있는 장소에서도 측면 버튼으로 화면을 끌 때 바로 잠겨요. "보안 잠금 상세설정"에서 끄세요.
        """.trimIndent()
        const val LOCK_CAUTION = "신뢰할 수 있는 장소 밖에서는 둘 다 해도 \"자동 잠금\" 시간이 지나면 잠겨요.\n\n잠기지 않는 동안은 다른 사람도 폰을 열 수 있어요."
        val ACCESS_GUIDE = """
            "제한된 설정"이라며 막히면 한 번만 허용해 주세요.

            1. 켜기를 눌러 한 번 시도하기 (막힌 뒤에야 메뉴가 생겨요)
            2. 설정 → 애플리케이션 → 자동 출석체크
            3. 오른쪽 위 ⋮ → 제한된 설정 허용
            4. 다시 켜기를 눌러 자동 출석체크 켜기
        """.trimIndent()
        const val MAX_LOG_ROWS = 30
        /** AppSettings.THEME_* 순서와 같게 */
        val THEME_LABELS = arrayOf("폰 설정", "밝게", "어둡게")
    }
}

/** 상태 글자색. 다크 모드에선 어두운 배경에서 잘 보이게 밝은 톤 */
private data class StatusColors(val red: Color, val green: Color, val orange: Color, val blue: Color)

private val LightStatus = StatusColors(Color(0xFFC62828), Color(0xFF2E7D32), Color(0xFFEF6C00), Color(0xFF1565C0))
private val DarkStatus = StatusColors(Color(0xFFEF9A9A), Color(0xFF81C784), Color(0xFFFFB74D), Color(0xFF90CAF9))
private val LocalStatus = staticCompositionLocalOf { LightStatus }
