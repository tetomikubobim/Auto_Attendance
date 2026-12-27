package app.autoattend.ui

import android.Manifest
import android.app.AlertDialog
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import app.autoattend.automation.AttendanceService
import app.autoattend.automation.trigger.CheckInNotifier
import app.autoattend.automation.trigger.CheckInScheduler
import app.autoattend.automation.update.UpdateChecker
import app.autoattend.core.data.AppSettings
import app.autoattend.core.data.CheckInHistory
import app.autoattend.core.model.CheckInStatus
import app.autoattend.core.model.RunResult
import app.autoattend.core.scenario.ScenarioSource
import app.autoattend.core.store.StorePlugin
import app.autoattend.core.store.StoreRegistryProvider
import kotlinx.coroutines.delay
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

    override fun onResume() {
        super.onResume()
        UpdateChecker.checkIfDue(this)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleRunPending(intent)
    }

    /** "출석체크 대기 중"·"멈췄어요" 알림을 눌러 (잠금을 풀고) 들어온 경우 */
    private fun handleRunPending(intent: Intent?) {
        if (intent?.getBooleanExtra(CheckInNotifier.EXTRA_RUN_PENDING, false) != true) return
        intent.removeExtra(CheckInNotifier.EXTRA_RUN_PENDING)
        val s = AttendanceService.instance ?: return toast("접근성 서비스를 먼저 켜 주세요")
        if (s.hasPending()) s.requestRun(force = false)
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

        LazyColumn(
            Modifier.fillMaxSize().safeDrawingPadding().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item { Text("자동 출석체크", style = MaterialTheme.typography.headlineSmall) }
            tick.let { UpdateChecker.available(this@MainActivity) }?.let { v -> item { UpdateCard(v) } }
            if (!serviceOn) item { ServiceOffCard() }
            items(stores, key = { it.id }) { store ->
                tick.let { StoreCard(store, settings, history) }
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
            item { SettingsCard(settings, themeMode, onThemeMode) }

            val recent = tick.let { history.recent().take(if (showAllLogs) MAX_LOG_ROWS else LOG_ROWS) }
            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("최근 기록", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                    TextButton(onClick = { showAllLogs = !showAllLogs }) { Text(if (showAllLogs) "접기" else "더 보기") }
                }
            }
            if (recent.isEmpty()) item { Text("없음", color = Color.Gray) }
            items(recent) { r -> LogRow(r, stores) }
            item {
                TextButton(
                    onClick = {
                        val s = AttendanceService.instance ?: return@TextButton toast("접근성 서비스를 먼저 켜 주세요")
                        s.scheduleDump(5_000)
                        toast("5초 안에 저장할 화면으로 이동하세요")
                    },
                    enabled = serviceOn,
                ) { Text("화면 구조 저장", color = Color.Gray) }
            }
            item {
                TextButton(
                    onClick = {
                        val s = AttendanceService.instance ?: return@TextButton toast("접근성 서비스를 먼저 켜 주세요")
                        s.scheduleExchangeCheck(5_000)
                        toast("5초 안에 갤럭시 출석 페이지로 이동하세요 (누르지 않음)")
                    },
                    enabled = serviceOn,
                ) { Text("교환 점검 (안 누름)", color = Color.Gray) }
            }
        }
    }

    @Composable
    private fun UpdateCard(version: String) = Card(Modifier.fillMaxWidth()) {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("새 버전 $version", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
            Button(onClick = {
                runCatching { startActivity(UpdateChecker.downloadPage()) }.onFailure { toast("브라우저를 열지 못했어요") }
            }) { Text("받기") }
        }
    }

    @Composable
    private fun ServiceOffCard() = Card(Modifier.fillMaxWidth()) {
        val c = LocalStatus.current
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("접근성 서비스 꺼짐", color = c.red, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
            Button(onClick = { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }) { Text("켜기") }
        }
    }

    @Composable
    private fun SettingsCard(settings: AppSettings, themeMode: Int, onThemeMode: (Int) -> Unit) = Card(Modifier.fillMaxWidth()) {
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
                })
            }
            if (on) {
                SwitchRow("폰 사용 중에도 바로 실행", whileInUse) { whileInUse = it; settings.runWhileInUse = it }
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
        }
    }

    @Composable
    private fun SwitchRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) =
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(label, modifier = Modifier.weight(1f))
            Switch(checked, onCheckedChange = onChange)
        }

    @Composable
    private fun StoreCard(store: StorePlugin, settings: AppSettings, history: CheckInHistory) =
        Card(Modifier.fillMaxWidth()) {
            var enabled by remember { mutableStateOf(settings.isStoreEnabled(store.id)) }
            val done = history.isDoneToday(store.id)
            var startDay by remember { mutableIntStateOf(settings.startDay(store.id)) }
            var showStart by remember { mutableStateOf(false) }
            if (showStart) StartDayDialog(startDay, onDismiss = { showStart = false }) {
                showStart = false
                settings.setStartDay(store.id, it)
                startDay = settings.startDay(store.id)
            }
            val nextStart = startDay.let { settings.nextStartDate(store.id) }   // 매 갱신마다 (자정 넘김 반영)
            val failDays = history.failStreak(store.id)
            val c = LocalStatus.current
            Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 4.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(store.displayName, style = MaterialTheme.typography.titleMedium)
                        val (status, color) = when {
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
                    TextButton(onClick = { run(force = true, onlyStoreId = store.id) }) { Text("실행") }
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
        Column {
            Text("${time(r.timestamp)}  $name  ${r.status.label}", color = color, style = MaterialTheme.typography.bodyMedium)
            // 실패·중단일 때만 이유 한 줄
            if (r.message.isNotBlank() && r.status in DETAIL_STATUSES) {
                Text(r.message, style = MaterialTheme.typography.bodySmall, color = Color.Gray,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }

    private fun run(force: Boolean, onlyStoreId: String? = null) {
        val s = AttendanceService.instance ?: return toast("접근성 서비스를 먼저 켜 주세요")
        if (!s.requestRun(force, onlyStoreId)) toast("이미 실행 중입니다")
    }

    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()

    private fun time(ms: Long) = SimpleDateFormat("MM/dd HH:mm", Locale.KOREA).format(Date(ms))

    private companion object {
        /** 기록에 이유(메시지) 한 줄을 같이 보여 줄 상태 */
        val DETAIL_STATUSES = setOf(
            CheckInStatus.FAILED, CheckInStatus.INTERRUPTED,
            CheckInStatus.EXCHANGED, CheckInStatus.EXCHANGE_SKIPPED, CheckInStatus.EXCHANGE_UNSURE,
        )
        const val LOG_ROWS = 5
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
