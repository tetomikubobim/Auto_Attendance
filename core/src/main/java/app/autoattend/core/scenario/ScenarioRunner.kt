package app.autoattend.core.scenario

import app.autoattend.core.data.CheckInHistory
import app.autoattend.core.model.CheckInStatus
import app.autoattend.core.model.ExchangeResult
import app.autoattend.core.model.ExchangeSpec
import app.autoattend.core.model.ExchangeStatus
import app.autoattend.core.model.RunResult
import app.autoattend.core.model.Scenario
import app.autoattend.core.model.Selector
import app.autoattend.core.model.SetupHint
import app.autoattend.core.model.Step
import app.autoattend.core.ui.Box
import app.autoattend.core.ui.NodeMatcher
import app.autoattend.core.ui.ScreenText
import app.autoattend.core.ui.UiDriver
import app.autoattend.core.ui.UiNode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import java.time.LocalDate

/** 시나리오를 단계별로 실행한다. 화면 조작은 전부 UiDriver 에 맡긴다. */
class ScenarioRunner(
    private val driver: UiDriver,
    private val pollMs: Long = 300,
    private val log: (String) -> Unit = {},
    private val now: () -> Long = System::currentTimeMillis,   // 테스트에서 가상 시계로 바꿔 끼움
    /** 화면 위 재생/멈춤/리트라이 버튼. null 이면 사용자 조작 없음 */
    private val control: RunControl? = null,
    /** 접속 지연으로 기다리기 시작할 때 사용자에게 알릴 말 */
    private val onWait: suspend (String) -> Unit = {},
) {
    private sealed interface StepResult {
        data object Ok : StepResult
        data class Done(val status: CheckInStatus, val detail: String, val resumeOn: LocalDate? = null) : StepResult
        data class Fail(val reason: String) : StepResult
    }

    /** 실행 중 사용자가 끼어듦 (화면 꺼짐·다른 앱). 선택 단계여도 즉시 중단 */
    private class Interrupted(val reason: String) : Exception(reason)

    /** 멈춤 버튼으로 멈춰 있던 시간. 단계 제한 시간은 이걸 뺀 시계로 잼 */
    private var pausedMs = 0L
    private fun clock() = now() - pausedMs

    /** 시나리오가 다루는 앱들. 이 밖의 앱 화면은 읽지도 누르지도 않는다 */
    private var allowed: Set<String> = emptySet()

    /** 앱을 띄운 뒤부터 맨 앞 앱을 감시 (띄우기 전엔 홈/우리 앱이 맨 앞인 게 정상) */
    private var guardPackage = false

    private var dismiss: List<Selector> = emptyList()
    private var dismissed = 0
    private var closeFirst: List<Selector> = emptyList()
    private var closedFirst = 0
    private var setup: List<SetupHint> = emptyList()

    /** 막힌 화면이 첫 실행 안내·로그인이면 뭘 해야 하는지. 아니면 빈 글자 */
    private fun setupHint(): String {
        blocked = setup.firstOrNull { NodeMatcher.findFirst(roots(), listOf(it.selector)) != null }
        return blocked?.let { " → ${it.message}" }.orEmpty()
    }

    /** 이번에 막힌 화면 (setup 중 하나) */
    private var blocked: SetupHint? = null

    /** 접속 지연으로 기다린 횟수. 재시도 때 또 처음부터 세지 않게 run 마다 지우지 않음 */
    private var busyWaits = 0

    /**
     * 막힌 순간 맨 위 창의 버튼 이름들 (어떤 창이 덮었는지 알려고). 기록이 공개 게시판에 올라가므로
     * 화면의 다른 글자는 안 넣고, 계정·이메일·금액일 수 있는 것(@, 숫자)도 뺌.
     */
    private fun visibleButtons(): String? {
        val top = roots().firstOrNull() ?: return null
        val names = LinkedHashSet<String>()
        NodeMatcher.find(listOf(top)) { n ->
            val name = (n.text?.ifBlank { null } ?: n.desc)?.trim().orEmpty()
            if (n.className?.endsWith("Button") == true && name.length in 1..MAX_BUTTON_NAME && name.none { it == '@' || it.isDigit() }) names += name
            names.size >= MAX_BUTTONS
        }
        return names.joinToString(", ").ifEmpty { null }
    }

    /** 맨 앞에 다른 앱이 있을 때 붙일 말. 권한·설정 화면이면 사용자가 직접 끝내야 함 */
    private fun away(pkg: String?): String =
        "($pkg)" + if (pkg != null && SYSTEM_SETUP.any { pkg.endsWith(it) }) " → 권한·설정 화면이 떠 있어요. 스토어를 직접 열어 끝낸 뒤 다시 실행하세요" else ""

    /** 결과 판정 바로 앞 단계를 하기 전의 숫자 (Outcome.counter). 못 읽었으면 null */
    private var counterBefore: Int? = null

    /** 교환 버튼을 실제로 눌렀는지. 그 뒤에 중단·예외가 나도 다시 누르지 않게 결과에 실어 보냄 */
    private var exchangePressed = false

    private fun prepare(scenario: Scenario) {
        allowed = buildSet {
            add(scenario.targetPackage)
            addAll(scenario.helperPackages)
            for (s in scenario.steps) when (s) {
                is Step.Launch -> add(s.packageName)
                is Step.OpenUri -> s.packageName?.let(::add)
                else -> Unit
            }
        }
        guardPackage = false
        dismiss = scenario.dismiss
        setup = scenario.setup
        dismissed = 0
        closeFirst = scenario.closeFirst
        closedFirst = 0
        counterBefore = null
        exchangePressed = false
    }

    /** 이번 실행의 단계별 진행 (RunResult.steps) */
    private val trace = mutableListOf<String>()

    suspend fun run(scenario: Scenario): RunResult {
        trace.clear()
        while (true) {
            blocked = null
            var r = runSteps(scenario)
            val waitMs = blocked?.waitMs ?: 0
            if (r.status == CheckInStatus.FAILED && waitMs > 0 && busyWaits < MAX_BUSY_WAITS) {
                busyWaits++
                trace += "· 접속 지연, ${waitMs / 1_000}초 뒤 처음부터 다시 ($busyWaits/$MAX_BUSY_WAITS)"
                try {
                    waitBusy(waitMs)
                    continue
                } catch (e: Interrupted) {
                    trace += "✕ 기다리는 중 중단됨, ${e.reason}"
                    r = RunResult(scenario.storeId, CheckInStatus.INTERRUPTED, "접속 지연으로 기다리는 중: ${e.reason}")
                }
            }
            return r.copy(steps = trace.joinToString("\n"))
        }
    }

    /** 아무것도 안 누르고 기다림. 멈춤·리트라이 버튼과 사용자가 나가는 것은 평소처럼 봄 */
    private suspend fun waitBusy(ms: Long) {
        log("  접속 지연, ${ms / 1_000}초 기다림 ($busyWaits/$MAX_BUSY_WAITS)")
        onWait("접속이 밀려 있어요. ${ms / 1_000}초 뒤 다시 해요 ($busyWaits/$MAX_BUSY_WAITS)")
        val end = clock() + ms
        while (clock() < end) {
            guard()
            delay(pollMs)
        }
    }

    private suspend fun runSteps(scenario: Scenario): RunResult {
        prepare(scenario)
        for ((i, step) in scenario.steps.withIndex()) {
            val label = "단계 ${i + 1}/${scenario.steps.size} ${describe(step)}"
            val short = label.removePrefix("단계 ")
            val next = scenario.steps.getOrNull(i + 1)
            log(label)
            val r = try {
                if (step !is Step.Launch && step !is Step.OpenUri) guard()
                // 다음이 결과 판정이면, 누르기 전 숫자(스탬프 수)를 적어 둠
                (next as? Step.Outcome)?.counter?.let { counterBefore = readJoinedCounter(it) }
                executeOrRepress(step, scenario.steps.getOrNull(i - 1)).also {
                    if (it == StepResult.Ok) when (step) {
                        is Step.Launch -> guardPackage = true
                        // 패키지 없이 연 링크는 어느 앱(브라우저 등)으로 열릴지 모름 → 앱 감시 끔
                        is Step.OpenUri -> guardPackage = step.packageName != null
                        else -> Unit
                    }
                }
            } catch (e: Interrupted) {
                log("  중단: ${e.reason}")
                trace += "✕ $short: 중단됨, ${e.reason}"
                return RunResult(scenario.storeId, CheckInStatus.INTERRUPTED, "$label: ${e.reason}")
            } catch (e: CancellationException) {
                throw e
            } catch (e: RetryRequested) {
                throw e
            } catch (e: Exception) {
                StepResult.Fail(e.message ?: e.javaClass.simpleName)
            }
            when (r) {
                // 다음 화면이 자리 잡을 시간. 결과 문구는 1~2초만 떴다 사라지므로 판정 앞에선 안 쉼
                StepResult.Ok -> {
                    trace += "✓ $short"
                    if (next !is Step.Outcome) delay(STEP_GAP_MS)
                }
                is StepResult.Done -> {
                    trace += "✓ $short: ${r.status.label}"
                    return RunResult(scenario.storeId, r.status, r.detail, resumeOn = r.resumeOn)
                }
                is StepResult.Fail ->
                    if (step.optional) {
                        log("  (선택 단계 실패, 계속) ${r.reason}")
                        trace += "– $short: ${r.reason} (넘어감)"
                    } else {
                        val reason = r.reason + setupHint()
                        trace += "✕ $short: $reason"
                        visibleButtons()?.let { trace += "· 보이는 버튼: $it" }
                        return RunResult(scenario.storeId, CheckInStatus.FAILED, "$label: $reason")
                    }
            }
        }
        return RunResult(scenario.storeId, CheckInStatus.UNVERIFIED, "결과 판정(outcome) 단계 없음")
    }

    /**
     * 화면이 꺼졌거나(잠김) 사용자가 다른 앱으로 갔으면 Interrupted.
     * 앱 전환 애니메이션·잠깐 뜨는 시스템 창은 봐 주도록 AWAY_GRACE_MS 동안은 기다려 본다 (그동안 아무것도 안 누름).
     */
    private suspend fun guard() {
        control?.let { waitWhilePaused(it) }
        val start = clock()
        while (true) {
            if (!driver.isScreenUsable()) throw Interrupted("화면이 꺼지거나 잠김")
            if (!guardPackage) return
            val fg = driver.foregroundPackage()
            if (fg == null || fg in allowed) return
            if (clock() - start >= AWAY_GRACE_MS) throw Interrupted("다른 앱으로 이동함 ${away(fg)}")
            delay(pollMs)
        }
    }

    /**
     * 멈춤 버튼이 눌려 있으면 풀릴 때까지 아무것도 안 누르고 기다림. 리트라이면 RetryRequested.
     * 멈춘 채로 화면을 끄거나 다른 앱으로 오래 가 있으면 중단 (= 멈춤 → 홈 버튼이 "그만하기").
     */
    private suspend fun waitWhilePaused(c: RunControl) {
        if (c.takeRetry()) throw RetryRequested()
        if (!c.paused) return
        log("  멈춤")
        val t0 = now()
        var awaySince: Long? = null
        try {
            while (c.paused) {
                if (!driver.isScreenUsable()) throw Interrupted("멈춘 동안 화면이 꺼지거나 잠김")
                if (c.takeRetry()) throw RetryRequested()
                val fg = if (guardPackage) driver.foregroundPackage() else null
                if (fg != null && fg !in allowed) {
                    val since = awaySince ?: now().also { awaySince = it }
                    if (now() - since >= PAUSED_AWAY_MS) throw Interrupted("멈춘 채로 다른 앱으로 이동함 ($fg)")
                } else {
                    awaySince = null
                }
                delay(pollMs)
            }
        } finally {
            pausedMs += now() - t0
        }
        log("  다시 재생")
        if (c.takeRetry()) throw RetryRequested()
    }

    /**
     * 띄운 앱이 실제로 맨 앞에 올 때까지 기다림. 홈 버튼 직후 몇 초간은 시스템이 앱 띄우기를 미루므로
     * (재시도 때 홈 → 실행), 이걸 안 하면 아직 맨 앞인 런처를 보고 "사용자가 나갔다"고 오판한다.
     */
    private suspend fun awaitForeground(): Boolean {
        val deadline = clock() + LAUNCH_WAIT_MS
        while (true) {
            if (!driver.isScreenUsable()) throw Interrupted("화면이 꺼지거나 잠김")
            val fg = driver.foregroundPackage()
            if (fg == null || fg in allowed) return true
            if (clock() >= deadline) return false
            delay(pollMs)
        }
    }

    /**
     * 찾는 게 안 보일 때 팝업 닫기 버튼이 보이면 누름. 누르면 true.
     * 결과 판정·스크롤 중에는 안 씀 (결과 창의 "닫기"나 웹페이지 안의 "닫기"를 누르면 안 되므로).
     */
    private suspend fun dismissPopup(): Boolean {
        if (dismiss.isEmpty() || dismissed >= MAX_DISMISS) return false
        val node = NodeMatcher.findFirst(roots(), dismiss) ?: return false
        dismissed++
        closePopup(node)
        delay(pollMs)
        return true
    }

    /** 화면을 덮은 창이 있으면 닫음. 닫으면 다음 창이 이어서 뜨기도 해서 잠깐 기다림 */
    private suspend fun closeBlocker(): Boolean {
        if (closeFirst.isEmpty() || closedFirst >= MAX_CLOSE_FIRST) return false
        val node = NodeMatcher.findFirst(roots(), closeFirst) ?: return false
        closedFirst++
        closePopup(node)
        delay(BLOCKER_GAP_MS)
        return true
    }

    private suspend fun closePopup(node: UiNode) {
        guard()
        log("  팝업 닫기: ${node.text ?: node.desc}")
        trace += "· 팝업 닫기: ${node.text ?: node.desc}"
        driver.click(node)
    }

    /** 누른 순간 창이 떠서 안 먹었으면 닫고 다시 누름 */
    private suspend fun click(step: Step.Click): StepResult {
        var pressed = false
        while (true) {
            val found = waitFind(step.anyOf, if (pressed) REPRESS_WAIT_MS else step.timeoutMs)
                ?: return if (pressed) StepResult.Ok else StepResult.Fail("못 찾음")   // 이미 눌려서 넘어간 것
            // 보이자마자 누르면 페이지가 덜 떠서 안 먹거나 엉뚱한 데가 눌림 → 잠깐 두고 다시 찾아 누름
            delay(CLICK_SETTLE_MS)
            guard()
            if (closeBlocker()) continue
            val node = NodeMatcher.findFirst(roots(), step.anyOf) ?: found
            if (!driver.click(node)) return StepResult.Fail("누르기 실패")
            pressed = true
            if (closeFirst.isEmpty()) return StepResult.Ok
            delay(BLOCKER_CHECK_MS)
            guard()
            if (!closeBlocker()) return StepResult.Ok
        }
    }

    /** 대상 앱 창만 (분할 화면 등으로 다른 앱 창이 같이 있어도 그쪽 글자는 안 봄) */
    private fun roots(): List<UiNode> {
        val all = driver.roots()
        if (!guardPackage) return all
        return all.filter { it.packageName == null || it.packageName in allowed }
    }

    /**
     * 결과 문구도 없고 숫자도 그대로면 누른 게 안 먹힌 것 → 한 번 더 누르고 다시 판정.
     * (2026-12-30·31 S23: 갤럭시 출석 페이지가 막 떴을 때 누른 게 안 먹혀 1차 실패)
     */
    private suspend fun executeOrRepress(step: Step, previous: Step?): StepResult {
        val r = execute(step)
        if (r !is StepResult.Fail || step !is Step.Outcome || previous !is Step.Click) return r
        val before = counterBefore ?: return r
        if (step.counter == null || readJoinedCounter(step.counter) != before) return r
        log("  누른 게 안 먹힌 듯, 한 번 더")
        trace += "· 누른 게 안 먹힌 듯, 한 번 더 누름"
        return if (execute(previous) == StepResult.Ok) execute(step) else r
    }

    private suspend fun execute(step: Step): StepResult = when (step) {
        is Step.Launch -> when {
            !driver.launch(step.packageName) -> StepResult.Fail("앱 실행 실패" + (driver.launchError?.let { ", $it" } ?: ""))
            !awaitForeground() -> StepResult.Fail("앱이 화면에 안 뜸 ${away(driver.foregroundPackage())}")
            else -> StepResult.Ok
        }
        is Step.OpenUri ->
            if (driver.openUri(step.uri, step.packageName)) StepResult.Ok else StepResult.Fail("링크 열기 실패")
        is Step.WaitFor ->
            if (waitFind(step.anyOf, step.timeoutMs) != null) StepResult.Ok else StepResult.Fail("못 찾음")
        is Step.Click -> click(step)
        is Step.ScrollTo -> scrollTo(step)
        is Step.Delay -> { delay(step.ms); StepResult.Ok }
        is Step.Back -> { guard(); driver.back(); delay(pollMs); StepResult.Ok }
        is Step.Outcome -> outcome(step)
        is Step.CounterClick -> counterClick(step)
        is Step.OcrClick -> ocrClick(step)
        is Step.Branch -> branch(step)
        is Step.Capture -> {
            val ok = driver.capture(step.name)
            log("  화면 저장 ${step.name}: ${if (ok) "됨" else "못 함"}")
            StepResult.Ok
        }
    }

    /** 먼저 보이는 경우의 단계들을 실행. 화면 밖(아래쪽) 노드도 봄 */
    private suspend fun branch(step: Step.Branch): StepResult {
        val deadline = clock() + step.timeoutMs
        while (true) {
            guard()
            val roots = roots()
            val hit = step.cases.indexOfFirst { c ->
                c.anyOf.any { s -> NodeMatcher.find(roots, includeHidden = true) { NodeMatcher.matches(it, s) } != null }
            }
            if (hit >= 0) {
                val case = step.cases[hit]
                log("  경우 ${hit + 1}: ${case.anyOf.joinToString(" | ")} (${case.steps.size}단계)")
                for ((j, sub) in case.steps.withIndex()) {
                    log("  ${hit + 1}-${j + 1} ${describe(sub)}")
                    guard()
                    when (val r = execute(sub)) {
                        StepResult.Ok -> Unit
                        is StepResult.Done -> return r
                        is StepResult.Fail ->
                            if (sub.optional) log("    (선택 단계 실패, 계속) ${r.reason}")
                            else return StepResult.Fail("경우 ${hit + 1} 단계 ${j + 1} ${describe(sub)}: ${r.reason}")
                    }
                }
                return StepResult.Ok
            }
            if (dismissPopup()) continue
            if (clock() >= deadline) return StepResult.Fail("어느 경우도 화면에 안 보임")
            delay(pollMs)
        }
    }

    private suspend fun ocrClick(step: Step.OcrClick): StepResult {
        val want = NodeMatcher.normalize(step.text)!!
        val deadline = clock() + step.timeoutMs
        var scrolls = 0
        while (true) {
            guard()
            val shot = driver.readScreenText() ?: return StepResult.Fail("화면 글자 인식(OCR)을 못 함")
            // 한 줄에 다 있거나, 줄이 나뉘었으면 이웃한 두 줄을 이어서
            val sorted = shot.sortedWith(compareBy({ it.bounds.top }, { it.bounds.left }))
            val hit = sorted.firstOrNull { want in NodeMatcher.normalize(it.text)!! }?.bounds
                ?: sorted.zipWithNext().firstOrNull { (x, y) ->
                    want in NodeMatcher.normalize(x.text)!! + NodeMatcher.normalize(y.text)!!
                }?.let { (x, y) -> Box(minOf(x.bounds.left, y.bounds.left), x.bounds.top, maxOf(x.bounds.right, y.bounds.right), y.bounds.bottom) }
            if (hit != null) {
                val node = smallestClickableAt(hit)
                    ?: return StepResult.Fail("\"${step.text}\" 글자는 보이는데 그 자리에 누를 요소가 없음")
                guard()
                return if (driver.click(node)) StepResult.Ok else StepResult.Fail("\"${step.text}\" 누르기 실패")
            }
            if (clock() >= deadline) {
                if (scrolls >= step.maxScrolls) return StepResult.Fail("\"${step.text}\" 글자를 못 찾음")
                driver.scrollForward(); scrolls++
                delay(pollMs * 3)
            } else {
                delay(maxOf(pollMs, OCR_INTERVAL_MS))
            }
        }
    }

    /** 이 사각형 가운데를 덮는 보이는 눌리는 요소 중 가장 작은 것 */
    private fun smallestClickableAt(box: Box): UiNode? {
        var best: UiNode? = null
        var bestArea = Long.MAX_VALUE
        NodeMatcher.find(roots()) { n ->
            val b = n.bounds
            if (n.isClickable && b != null && !b.isEmpty && box in b) {
                val area = (b.right - b.left).toLong() * (b.bottom - b.top)
                if (area < bestArea) { best = n; bestArea = area }
            }
            false
        }
        return best
    }

    /** 첫 번째 그룹 = 지금 숫자, 두 번째 그룹(있으면) = 전체 칸 수. "10일/20일" → (10, 20) */
    private data class Counter(val n: Int, val total: Int?)

    /** 공백 없앤 글자/설명에서 counter 정규식으로 숫자를 읽음 (화면 밖 노드 포함) */
    private fun readCounter(pattern: Regex): Counter? {
        var value: Counter? = null
        NodeMatcher.find(roots(), includeHidden = true) { node ->
            listOf(node.text, node.desc).any { raw ->
                val m = NodeMatcher.normalize(raw)?.let(pattern::find)
                val n = m?.groupValues?.getOrNull(1)?.toIntOrNull() ?: m?.value?.let { Regex("""\d+""").find(it)?.value?.toInt() }
                if (n != null) value = Counter(n, m?.groupValues?.getOrNull(2)?.toIntOrNull())
                n != null
            }
        }
        return value
    }

    private suspend fun counterClick(step: Step.CounterClick): StepResult {
        val start = clock()
        var c: Counter? = null
        while (c == null) {
            guard()
            if (closeBlocker()) continue
            c = readCounter(step.counter)
            if (c == null && dismissPopup()) continue
            if (c == null) {
                if (clock() - start >= step.timeoutMs) return StepResult.Fail("숫자(${step.counter.pattern})를 못 찾음")
                delay(pollMs)
            }
        }
        val n = c.n
        // 판을 다 채움 (예: 20일/20일) → 누를 칸이 없는 게 정상. 실패가 아니라 오늘 할 일 없음
        if (c.total != null && n >= c.total) {
            if (!step.resetsMonthly) {
                return StepResult.Done(CheckInStatus.ALREADY_DONE, "출석판 다 채움 ($n/${c.total}), 다음 초기화까지 할 것 없음")
            }
            return StepResult.Done(
                CheckInStatus.ALREADY_DONE,
                "출석판 다 채움 ($n/${c.total}), 이번 달은 끝 (다음 달에 다시)",
                resumeOn = nextMonthStart(),
            )
        }
        val label = step.target.replace("{next}", (n + 1).toString()).replace("{n}", n.toString())
        // 정확히 같은 문구만 (9일차 ≠ 19일차)
        val want = listOf(Selector(text = label), Selector(desc = label))
        var node = NodeMatcher.findFirst(roots(), want)
        var scrolls = 0
        while (node == null && scrolls < 6) {
            guard()
            driver.scrollForward(); scrolls++
            delay(pollMs * 2)
            node = NodeMatcher.findFirst(roots(), want)
        }
        if (node == null) return StepResult.Fail("현재 $n, 누를 칸 \"$label\" 없음 (다 채웠거나 화면 변경)")
        // 누른 게 안 먹혀도 숫자는 그대로라 "이미 함"으로 잘못 넘어감 → 한 번 더 눌러 보고 판정 (이미 한 날은 눌러도 반응 없음)
        for (press in 1..COUNTER_PRESSES) {
            guard()
            if (!driver.click(node ?: break)) return StepResult.Fail("\"$label\" 누르기 실패")
            val deadline = clock() + step.timeoutMs
            while (clock() < deadline) {
                delay(pollMs)
                guard()
                val after = readCounter(step.counter)?.n
                if (after != null && after > n) {
                    // 방금 마지막 칸을 채웠으면 내일 또 열어 보지 않고 바로 쉼
                    val full = step.resetsMonthly && c.total != null && after >= c.total
                    return StepResult.Done(CheckInStatus.SUCCESS, "$n → $after", resumeOn = if (full) nextMonthStart() else null)
                }
            }
            node = NodeMatcher.findFirst(roots(), want)
        }
        return StepResult.Done(step.ifUnchanged, "\"$label\" 눌렀으나 $n 그대로 (이미 출석한 날로 판단)")
    }

    private fun nextMonthStart(): LocalDate = CheckInHistory.dateOf(now()).withDayOfMonth(1).plusMonths(1)

    private suspend fun scrollTo(step: Step.ScrollTo): StepResult {
        repeat(step.maxScrolls + 1) { n ->
            guard()
            if (NodeMatcher.findFirst(roots(), step.anyOf) != null) return StepResult.Ok
            if (n < step.maxScrolls) {
                guard()
                driver.scrollForward()
                delay(pollMs * 2)
            }
        }
        return StepResult.Fail("${step.maxScrolls}번 스크롤해도 못 찾음")
    }

    private suspend fun outcome(step: Step.Outcome): StepResult {
        val deadline = clock() + step.timeoutMs
        while (true) {
            guard()
            val roots = roots()
            for (rule in step.rules) {
                if (NodeMatcher.findFirst(roots, listOf(rule.selector)) != null) {
                    return StepResult.Done(rule.status, "판정: ${rule.selector}")
                }
            }
            val before = counterBefore
            if (step.counter != null && before != null && readJoinedCounter(step.counter) == before + 1) {
                return StepResult.Done(CheckInStatus.SUCCESS, "$before → ${before + 1}")
            }
            if (clock() >= deadline) return StepResult.Fail("결과 화면을 못 찾음")
            delay(pollMs)
        }
    }

    private suspend fun waitFind(anyOf: List<Selector>, timeoutMs: Long): UiNode? {
        val deadline = clock() + timeoutMs
        while (true) {
            guard()
            if (closeBlocker()) continue
            NodeMatcher.findFirst(roots(), anyOf)?.let { return it }
            if (dismissPopup()) continue
            if (clock() >= deadline) return null
            delay(pollMs)
        }
    }

    // ───────────────────────── 보상 교환 ─────────────────────────

    /**
     * 출석이 끝난 화면(같은 페이지)에서 이어서 보상 교환. 규칙은 ExchangeSpec 주석 참고.
     * 확인이 하나라도 어긋나면 누르지 않고 이유를 돌려준다. 누른 뒤엔 재시도하지 않는다.
     */
    suspend fun runExchange(scenario: Scenario, spec: ExchangeSpec, dryRun: Boolean = false): ExchangeResult {
        prepare(scenario)
        guardPackage = true   // 출석 직후라 스토어 앱이 맨 앞
        return try {
            exchange(spec, dryRun)
        } catch (e: Interrupted) {
            ExchangeResult(ExchangeStatus.INTERRUPTED, e.reason, clicked = exchangePressed)
        } catch (e: CancellationException) {
            throw e
        } catch (e: RetryRequested) {
            throw e
        } catch (e: Exception) {
            ExchangeResult(
                if (exchangePressed) ExchangeStatus.UNSURE else ExchangeStatus.FAILED,
                "예외: ${e.message ?: e.javaClass.simpleName}", clicked = exchangePressed,
            )
        }
    }

    private suspend fun exchange(spec: ExchangeSpec, dryRun: Boolean): ExchangeResult {
        // 1) 스탬프 수 — 출석 직후엔 늦게 바뀔 수 있어서 need 가 아니면 잠깐 더 봄
        var n = waitJoinedCounter(spec.counter, COUNTER_WAIT_MS)
            ?: return ExchangeResult(ExchangeStatus.FAILED, "스탬프 수(${spec.counter.pattern})를 못 읽음")
        if (n < spec.need) {
            val deadline = clock() + STAMP_LAG_MS
            while (n < spec.need && clock() < deadline) {
                delay(pollMs); guard()
                n = readJoinedCounter(spec.counter) ?: n
            }
        }
        log("교환: 스탬프 $n/${spec.need}")
        if (n != spec.need) {
            val status = if (n < spec.need) ExchangeStatus.NOT_FULL else ExchangeStatus.BOARD_CHANGED
            return ExchangeResult(status, "스탬프 ${n}개 (교환은 정확히 ${spec.need}개일 때만)")
        }

        // 2~3) 버튼 줄을 화면에 보이게 하고, 화면을 찍어 보상판 확인.
        // 출석 직후엔 "출석 체크가 완료되었습니다…" 안내가 몇 초 덮고 있어서 글자가 가려짐 → 몇 번 다시 봄
        var row: List<UiNode> = emptyList()
        var before: List<ScreenText> = emptyList()
        var problem: ExchangeResult? = null
        for (attempt in 1..VERIFY_ATTEMPTS) {
            if (attempt > 1) { delay(VERIFY_RETRY_MS); log("교환: 다시 확인 ($attempt) — ${problem?.message}") }
            guard()
            val found = findButtonRow(spec.slots)
                ?: return ExchangeResult(ExchangeStatus.BOARD_CHANGED, "교환 버튼 줄(빈 버튼 ${spec.slots}개)을 못 찾음")
            driver.reveal(found[spec.slot - 1])
            delay(pollMs * 2)
            row = findButtonRow(spec.slots)
                ?: return ExchangeResult(ExchangeStatus.BOARD_CHANGED, "스크롤 뒤 교환 버튼 줄이 사라짐")
            if (row.any { !it.isVisible || it.bounds == null || it.bounds!!.isEmpty }) {
                problem = ExchangeResult(ExchangeStatus.FAILED, "교환 버튼 줄을 화면에 보이게 하지 못함")
                continue
            }
            guard()
            before = driver.readScreenText()
                ?: return ExchangeResult(ExchangeStatus.FAILED, "화면 글자 인식(OCR)을 못 함 — 보상판을 확인할 수 없어 안 누름")
            problem = checkBoard(spec, row, before)
            if (problem == null) break
        }
        problem?.let { return it }

        if (dryRun) {
            val got = textIn(before, row[spec.slot - 1].bounds!!)
            return ExchangeResult(ExchangeStatus.READY, "스탬프 $n, 버튼 ${spec.slots}개, ${spec.slot}번째 칸 \"$got\" — 누를 수 있음 (점검이라 안 누름)")
        }

        // 4) 누름. 이 뒤로는 실패해도 다시 누르지 않음 (스탬프가 이미 빠졌을 수 있음)
        val target = row[spec.slot - 1]
        guard()
        control?.retryEnabled = false   // 여기부터는 리트라이로 처음부터 다시 하면 안 됨 (스탬프 차감)
        log("교환: ${spec.slot}번째 버튼 누름")
        if (!driver.click(target)) return ExchangeResult(ExchangeStatus.FAILED, "교환 버튼 누르기 실패")
        exchangePressed = true

        // 5) 이어지는 단계 (확인 페이지 "받기" → 결과 카드 터치). 마지막 단계 직전 화면을 기준으로 새 글자를 찾음
        var baseline: Set<String> = before.map { NodeMatcher.normalize(it.text)!! }.toSet()
        for ((i, step) in spec.then.withIndex()) {
            if (i == spec.then.lastIndex) {
                delay(RESULT_WAIT_MS)   // 페이지가 다 뜰 때까지
                driver.readScreenText()?.let { shot -> baseline = shot.map { NodeMatcher.normalize(it.text)!! }.toSet() }
            }
            log("교환: 이어서 ${describe(step)}")
            guard()
            val r = execute(step)
            if (r is StepResult.Fail && !step.optional) {
                driver.readScreenText(saveAs = RESULT_SHOT)
                return ExchangeResult(
                    ExchangeStatus.UNSURE, "교환 버튼은 눌렀는데 '${describe(step)}' 에서 막힘: ${r.reason}", clicked = true,
                )
            }
        }

        // 6) 결과 읽기 — 그림으로 뜨므로 OCR. 새로 생긴 줄에서 보상 이름을 찾을 때까지 몇 번 찍어 봄
        var reward: String? = null
        var fresh = emptyList<String>()
        val deadline = clock() + spec.timeoutMs
        while (reward == null) {
            delay(RESULT_WAIT_MS)
            guard()
            val last = clock() >= deadline
            val shot = driver.readScreenText(saveAs = if (last) RESULT_SHOT else null) ?: emptyList()
            fresh = shot.map { NodeMatcher.normalize(it.text)!! }.filter { it.isNotEmpty() && it !in baseline }
            reward = spec.rewards.firstOrNull { rule -> fresh.any { NodeMatcher.normalize(rule.keyword)!! in it } }?.name
            if (reward != null && !last) driver.readScreenText(saveAs = RESULT_SHOT)
            if (last) break
        }
        log("교환: 보상=$reward, 새 글자=${fresh.joinToString(" / ")}")
        return ExchangeResult(
            ExchangeStatus.EXCHANGED,
            if (reward != null) "받은 보상: $reward" else "결과를 못 읽음 (새 글자: ${fresh.joinToString(" ").take(60)})",
            reward = reward, clicked = true,
        )
    }

    /** OCR 글자로 보상판 확인. 맞으면 null, 다르면 BOARD_CHANGED 결과 */
    private fun checkBoard(spec: ExchangeSpec, row: List<UiNode>, texts: List<ScreenText>): ExchangeResult? {
        for ((i, want) in spec.slotTexts.withIndex()) {
            if (want.isEmpty()) continue
            val got = textIn(texts, row[i].bounds!!)
            val missing = want.filter { NodeMatcher.normalize(it)!! !in got }
            if (missing.isNotEmpty()) {
                return ExchangeResult(ExchangeStatus.BOARD_CHANGED, "${i + 1}번째 칸에 ${missing.joinToString()} 없음 (읽은 글자: \"${got.take(30)}\")")
            }
        }
        val all = texts.joinToString("") { NodeMatcher.normalize(it.text)!! }
        val missing = spec.screenTexts.filter { NodeMatcher.normalize(it)!! !in all }
        if (missing.isNotEmpty()) return ExchangeResult(ExchangeStatus.BOARD_CHANGED, "보상 내용에 ${missing.joinToString()} 없음")
        return null
    }

    private suspend fun waitJoinedCounter(pattern: Regex, timeoutMs: Long): Int? {
        val deadline = clock() + timeoutMs
        while (true) {
            guard()
            readJoinedCounter(pattern)?.let { return it }
            if (clock() >= deadline) return null
            delay(pollMs)
        }
    }

    /** "누적 스탬프 수량 : " "7" "개" 처럼 여러 칸으로 나뉜 글자도 읽도록, 요소마다 안쪽 글자를 이어 붙여 비교 */
    private fun readJoinedCounter(pattern: Regex): Int? {
        var value: Int? = null
        NodeMatcher.find(roots(), includeHidden = true) { node ->
            val m = pattern.find(joined(node, 0))
            m?.groupValues?.getOrNull(1)?.toIntOrNull()?.also { value = it } != null
        }
        return value
    }

    private fun joined(node: UiNode, depth: Int): String = buildString {
        append(NodeMatcher.normalize(node.text) ?: "")
        if (depth < JOIN_DEPTH) node.children.forEach { append(joined(it, depth + 1)) }
    }

    /** 글자·설명이 없는 눌리는 버튼이 정확히 slots 개인 부모가 딱 하나일 때 그 버튼들 (왼쪽부터) */
    private fun findButtonRow(slots: Int): List<UiNode>? {
        val rows = mutableListOf<List<UiNode>>()
        NodeMatcher.find(roots(), includeHidden = true) { node ->
            val kids = node.children.filter(::isBlankButton)
            if (kids.size == slots) rows += kids
            false
        }
        val row = rows.singleOrNull() ?: return null
        if (row.any { it.bounds == null }) return null
        val sorted = row.sortedBy { it.bounds!!.left }
        // 나란히(같은 높이) 있어야 함
        val top = sorted.first().bounds!!
        if (sorted.any { kotlin.math.abs(it.bounds!!.centerY - top.centerY) > top.bottom - top.top }) return null
        return sorted
    }

    private fun isBlankButton(n: UiNode) =
        n.isClickable && n.className?.endsWith("Button") == true && n.text.isNullOrBlank() && n.desc.isNullOrBlank()

    /** 영역 안 OCR 글자 (위→아래, 왼→오른 순서로 이어 붙임, 공백 제거) */
    private fun textIn(texts: List<ScreenText>, box: Box): String =
        texts.filter { it.bounds in box }
            .sortedWith(compareBy({ it.bounds.top }, { it.bounds.left }))
            .joinToString("") { NodeMatcher.normalize(it.text)!! }

    private fun describe(step: Step): String = when (step) {
        is Step.Launch -> "앱 실행 ${step.packageName}"
        is Step.OpenUri -> "링크 열기 ${step.uri}"
        is Step.WaitFor -> "대기 ${step.anyOf.joinToString(" | ")}"
        is Step.Click -> "누르기 ${step.anyOf.joinToString(" | ")}"
        is Step.ScrollTo -> "스크롤 ${step.anyOf.joinToString(" | ")}"
        is Step.Delay -> "${step.ms}ms 쉬기"
        is Step.Back -> "뒤로"
        is Step.Outcome -> "결과 판정"
        is Step.CounterClick -> "숫자 칸 누르기 ${step.target}"
        is Step.OcrClick -> "글자 찾아 누르기 \"${step.text}\""
        is Step.Branch -> "경우 나누기 (${step.cases.size}가지)"
        is Step.Capture -> "화면 저장 ${step.name}"
    }

    private companion object {
        /** 맨 앞 앱이 이만큼 계속 다른 앱이면 사용자가 나간 것으로 봄 */
        /** 누를 버튼이 보인 뒤 누르기 전까지 기다림 */
        const val CLICK_SETTLE_MS = 600L
        /** 단계가 끝나고 다음 단계 전까지 쉼 */
        const val STEP_GAP_MS = 400L
        const val AWAY_GRACE_MS = 2_000L
        val SYSTEM_SETUP = listOf(".settings", ".permissioncontroller", ".packageinstaller")
        /** 멈춘 동안은 알림창을 내려 보는 정도는 봐 줌 */
        const val PAUSED_AWAY_MS = 10_000L
        /** 앱을 띄우고 맨 앞에 올 때까지 기다리는 최대 시간 */
        const val LAUNCH_WAIT_MS = 10_000L
        /** 실행 한 번에 팝업 닫기 최대 횟수 (닫기 문구가 본문에 있어도 무한히 누르지 않게) */
        const val MAX_DISMISS = 3
        const val MAX_CLOSE_FIRST = 5
        /** 접속 지연 화면에서 기다렸다 다시 하는 최대 횟수 (스토어 하나 실행당) */
        const val MAX_BUSY_WAITS = 3
        /** 숫자 칸(CounterClick)을 누르는 최대 횟수 */
        const val COUNTER_PRESSES = 2
        const val MAX_BUTTONS = 6
        const val MAX_BUTTON_NAME = 15
        /** 덮은 창을 닫고 다음 창이 이어서 뜨는지 기다림 */
        const val BLOCKER_GAP_MS = 1_500L
        /** 누른 뒤 덮는 창이 떴는지 보기 전까지 */
        const val BLOCKER_CHECK_MS = 1_000L
        /** 창을 닫은 뒤 아까 누른 버튼이 아직 있는지 보는 시간 */
        const val REPRESS_WAIT_MS = 2_000L

        // 보상 교환
        const val COUNTER_WAIT_MS = 5_000L
        /** 출석 직후 스탬프 수가 늦게 바뀌는 경우를 기다리는 시간 */
        const val STAMP_LAG_MS = 4_000L
        /** 결과 페이지가 뜰 때까지 / 결과를 다시 찍는 간격 */
        const val RESULT_WAIT_MS = 1_500L
        /** 화면 찍기는 시스템이 초당 1번 정도로 제한함 */
        const val OCR_INTERVAL_MS = 1_000L
        /** 보상판 확인 횟수와 간격 (출석 안내 창이 사라지길 기다림) */
        const val VERIFY_ATTEMPTS = 4
        const val VERIFY_RETRY_MS = 2_000L
        const val JOIN_DEPTH = 3
        /** 교환 직후 화면을 저장하는 이름 (결과 문구 확인·시나리오 보강용) */
        const val RESULT_SHOT = "exchange_result.png"
    }
}
