package app.autoattend.automation

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.app.KeyguardManager
import android.content.Intent
import android.graphics.Path
import android.graphics.Rect
import android.net.Uri
import android.os.PowerManager
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import app.autoattend.core.ui.ScreenText
import app.autoattend.core.ui.UiDriver
import app.autoattend.core.ui.UiNode
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

/** 접근성 서비스로 구현한 UiDriver */
internal class AccessibilityUiDriver(private val service: AccessibilityService) : UiDriver {

    /** 실행 중 버튼 막대. 화면을 찍을 땐 숨김 */
    var overlay: ControlOverlay? = null

    private suspend fun <T> unobstructed(block: suspend () -> T): T = overlay?.hiddenWhile(block) ?: block()

    override fun roots(): List<UiNode> {
        // 앱 창(팝업 포함)만. 상태바·키보드 등 시스템 창의 글자에 잘못 반응하지 않게
        val appRoots = service.windows
            .filter { it.type == AccessibilityWindowInfo.TYPE_APPLICATION }
            .mapNotNull { it.root }
        val roots = appRoots.ifEmpty { listOfNotNull(service.rootInActiveWindow) }
        return roots.map(::A11yNode)
    }

    override var launchError: String? = null
        private set

    override suspend fun launch(packageName: String): Boolean {
        launchError = null
        val intent = service.packageManager.getLaunchIntentForPackage(packageName)
        if (intent == null) {
            val off = runCatching { !service.packageManager.getApplicationInfo(packageName, 0).enabled }.getOrDefault(false)
            launchError = if (off) "앱이 \"사용 안 함\" 상태" else "열 수 있는 화면이 없음 (스토어 앱을 최신 버전으로 설치하세요)"
            return false
        }
        // 이전에 보던 화면이 아니라 항상 첫 화면부터 (시나리오가 첫 화면을 전제로 함)
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
        return start(intent)
    }

    override suspend fun openUri(uri: String, packageName: String?): Boolean {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(uri)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        packageName?.let { intent.setPackage(it) }
        return start(intent)
    }

    private suspend fun start(intent: Intent): Boolean {
        try {
            service.startActivity(intent)
        } catch (e: Exception) {   // ActivityNotFound 등. 취소(CancellationException)는 삼키지 않게 delay 는 밖에서
            launchError = "${e.javaClass.simpleName}: ${e.message.orEmpty().take(150)}"
            return false
        }
        delay(2_500)   // 앱이 처음부터 뜰 시간
        return true
    }

    override suspend fun click(node: UiNode): Boolean {
        val info = (node as A11yNode).info
        // 글자 자체는 눌리지 않고 감싼 부모가 눌리는 경우가 대부분 → 눌리는 조상까지 올라감
        var target: AccessibilityNodeInfo? = info
        while (target != null && !target.isClickable) target = target.parent
        if (target != null && target.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
            delay(500)
            return true
        }
        // 그래도 안 되면 (WebView 등) 화면 좌표를 직접 탭
        val r = Rect().also { info.getBoundsInScreen(it) }
        if (r.isEmpty) return false
        return tap(r.exactCenterX(), r.exactCenterY()).also { if (it) delay(500) }
    }

    override suspend fun scrollForward(): Boolean {
        val scrollable = findScrollable()
        if (scrollable != null && scrollable.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)) return true
        val dm = service.resources.displayMetrics
        val x = dm.widthPixels / 2f
        return swipe(x, dm.heightPixels * 0.75f, x, dm.heightPixels * 0.30f)
    }

    /** 가장 큰 스크롤 가능한 영역 (보통 본문 목록) */
    private fun findScrollable(): AccessibilityNodeInfo? {
        var best: AccessibilityNodeInfo? = null
        var bestArea = 0
        val queue = ArrayDeque(roots().map { (it as A11yNode).info })
        val r = Rect()
        while (queue.isNotEmpty()) {
            val n = queue.removeFirst()
            if (n.isScrollable && n.isVisibleToUser) {
                n.getBoundsInScreen(r)
                val area = r.width() * r.height()
                if (area > bestArea) { best = n; bestArea = area }
            }
            for (i in 0 until n.childCount) n.getChild(i)?.let(queue::add)
        }
        return best
    }

    override fun foregroundPackage(): String? {
        val ws = service.windows
        // 사용자가 마지막으로 만진/포커스 가진 창. 알림창을 내리면 systemui 가 나온다
        val active = ws.firstOrNull { it.isActive } ?: ws.firstOrNull { it.isFocused } ?: return null
        if (active.type == AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY) return null
        return active.root?.packageName?.toString()
    }

    override fun isScreenUsable(): Boolean {
        val pm = service.getSystemService(PowerManager::class.java)
        val km = service.getSystemService(KeyguardManager::class.java)
        return pm.isInteractive && !km.isKeyguardLocked
    }

    override suspend fun readScreenText(saveAs: String?): List<ScreenText>? =
        unobstructed { ScreenReader.read(service, saveAs) }

    /** dumps/captures/<날짜>/<시각>_<name>.png + .txt (덮어쓰지 않음 — 주마다 비교할 수 있게. 30일 지난 날짜는 지움) */
    override suspend fun capture(name: String): Boolean {
        val now = java.time.ZonedDateTime.now(java.time.ZoneId.of("Asia/Seoul"))
        val captures = (service.getExternalFilesDir("dumps") ?: service.filesDir).resolve("captures")
        runCatching { CaptureCleaner.clean(captures, now.toLocalDate()) }
        val base = captures.resolve(now.toLocalDate().toString())
        val stem = now.format(java.time.format.DateTimeFormatter.ofPattern("HHmmss")) + "_" + name
        val roots = service.windows.filter { it.type == AccessibilityWindowInfo.TYPE_APPLICATION }
            .mapNotNull { it.root }.ifEmpty { listOfNotNull(service.rootInActiveWindow) }
        val tree = runCatching { NodeDumper.dumpTo(base.resolve("$stem.txt"), roots, "$name $now") }.isSuccess
        val shot = unobstructed { ScreenReader.saveShot(service, base.resolve("$stem.png").also { it.parentFile?.mkdirs() }) }
        return tree || shot
    }

    /**
     * 요소가 화면 위쪽 1/3 쯤 오도록 스크롤. 웹페이지(WebView)는 SHOW_ON_SCREEN 이 안 먹을 때가 있어서
     * 위치를 보고 천천히 끌어 맞춘다 (빠르게 밀면 관성으로 지나침).
     */
    override suspend fun reveal(node: UiNode): Boolean {
        val info = (node as A11yNode).info
        info.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SHOW_ON_SCREEN.id)
        delay(500)
        val h = service.resources.displayMetrics.heightPixels
        val x = service.resources.displayMetrics.widthPixels / 2f
        val r = Rect()
        repeat(6) {
            info.refresh()
            info.getBoundsInScreen(r)
            val ok = info.isVisibleToUser && !r.isEmpty && r.top >= h * 0.12 && r.bottom <= h * 0.65
            if (ok) return true
            // 너무 아래(또는 화면 밖)면 위로 끌고, 너무 위면 아래로. 한 번에 화면 절반까지만
            val wantY = h * 0.30f
            val curY = if (r.isEmpty) h * 1.2f else r.exactCenterY()
            val dy = (curY - wantY).coerceIn(-h * 0.5f, h * 0.5f)
            val y1 = if (dy > 0) h * 0.80f else h * 0.25f
            slowSwipe(x, y1, x, y1 - dy)
            delay(700)
        }
        info.refresh()
        info.getBoundsInScreen(r)
        return info.isVisibleToUser && !r.isEmpty && r.top >= 0 && r.bottom <= h
    }

    private suspend fun slowSwipe(x1: Float, y1: Float, x2: Float, y2: Float) =
        gesture(Path().apply { moveTo(x1, y1); lineTo(x2, y2) }, 1_200)

    override fun back() = service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK)
    override fun home() = service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME)

    private suspend fun tap(x: Float, y: Float) =
        gesture(Path().apply { moveTo(x, y) }, 60)

    private suspend fun swipe(x1: Float, y1: Float, x2: Float, y2: Float) =
        gesture(Path().apply { moveTo(x1, y1); lineTo(x2, y2) }, 350)

    private suspend fun gesture(path: Path, durationMs: Long): Boolean = suspendCancellableCoroutine { cont ->
        val g = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, durationMs))
            .build()
        val ok = service.dispatchGesture(g, object : AccessibilityService.GestureResultCallback() {
            override fun onCompleted(d: GestureDescription?) { if (cont.isActive) cont.resume(true) }
            override fun onCancelled(d: GestureDescription?) { if (cont.isActive) cont.resume(false) }
        }, null)
        if (!ok && cont.isActive) cont.resume(false)
    }
}
