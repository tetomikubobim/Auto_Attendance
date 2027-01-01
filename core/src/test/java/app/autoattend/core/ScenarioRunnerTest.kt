package app.autoattend.core

import app.autoattend.core.model.CheckInStatus
import app.autoattend.core.model.OutcomeRule
import app.autoattend.core.model.Scenario
import app.autoattend.core.model.Selector
import app.autoattend.core.model.SetupHint
import app.autoattend.core.model.Step
import app.autoattend.core.scenario.ScenarioRunner
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ScenarioRunnerTest {

    private fun TestScope.runner(d: FakeDriver) = ScenarioRunner(d, now = { testScheduler.currentTime })

    private fun scenario(vararg steps: Step) = Scenario("t", 1, "com.t", steps.toList())

    private val outcome = Step.Outcome(
        listOf(
            OutcomeRule(Selector(textContains = "이미"), CheckInStatus.ALREADY_DONE),
            OutcomeRule(Selector(textContains = "완료"), CheckInStatus.SUCCESS),
        ),
        timeoutMs = 2_000,
    )

    @Test fun happyPath() = runTest {
        val d = FakeDriver(listOf(FakeNode(children = listOf(FakeNode(text = "출석체크")))))
        d.onClick = { d.screen = listOf(FakeNode(text = "출석 완료!")) }
        val r = runner(d).run(
            scenario(Step.Launch("com.t"), Step.Click(listOf(Selector(text = "출석체크")), 1_000), outcome)
        )
        assertEquals(CheckInStatus.SUCCESS, r.status)
        assertEquals(listOf("launch:com.t", "click:출석체크"), d.actions)
    }

    private fun stamps(n: Int) = listOf(
        FakeNode(text = "출석하기"),
        FakeNode(children = listOf(FakeNode(text = "누적 스탬프 수량 : "), FakeNode(text = "$n"), FakeNode(text = "개"))),
    )

    private suspend fun TestScope.runStamps(before: Int, after: Int): CheckInStatus {
        val d = FakeDriver(stamps(before))
        d.onClick = { d.screen = stamps(after) }
        val judge = outcome.copy(counter = Regex("""누적스탬프수량:(\d+)개"""))
        return runner(d).run(scenario(Step.Click(listOf(Selector(text = "출석하기")), 1_000), judge)).status
    }

    @Test fun counterPlusOneIsSuccessWithoutMessage() = runTest { assertEquals(CheckInStatus.SUCCESS, runStamps(5, 6)) }

    @Test fun counterUnchangedOrJumpedIsNotSuccess() = runTest {
        assertEquals(CheckInStatus.FAILED, runStamps(5, 5))
        assertEquals(CheckInStatus.FAILED, runStamps(0, 5))   // 로딩 중 0 → 실제 값
    }

    @Test fun shortLivedMessageRightAfterClickIsSeen() = runTest {
        val d = FakeDriver(listOf(FakeNode(text = "출석하기")))
        d.onClick = {
            d.screen = listOf(FakeNode(text = "완료"))
            launch { delay(200); d.screen = emptyList() }
        }
        val r = runner(d).run(scenario(Step.Click(listOf(Selector(text = "출석하기")), 1_000), outcome))
        assertEquals(CheckInStatus.SUCCESS, r.status)
    }

    @Test fun anyOfFallsBackToSecondSelector() = runTest {
        val d = FakeDriver(listOf(FakeNode(desc = "혜택 탭")))
        val r = runner(d).run(
            scenario(Step.Click(listOf(Selector(text = "혜택"), Selector(descContains = "혜택")), 1_000))
        )
        assertEquals(CheckInStatus.UNVERIFIED, r.status)
        assertEquals(listOf("click:혜택 탭"), d.actions)
    }

    @Test fun missingRequiredElementFails() = runTest {
        val d = FakeDriver(listOf(FakeNode(text = "다른 화면")))
        val r = runner(d).run(scenario(Step.Click(listOf(Selector(text = "출석체크")), 1_000), outcome))
        assertEquals(CheckInStatus.FAILED, r.status)
        assertTrue(r.message, r.message.contains("단계 1/2"))
    }

    /** 기록에 어디까지 됐고 어디서 왜 막혔는지 남음 */
    @Test fun stepsShowWhereItFailed() = runTest {
        val d = FakeDriver(listOf(FakeNode(text = "다른 화면")))
        val r = runner(d).run(
            scenario(
                Step.Launch("com.t"),
                Step.Click(listOf(Selector(text = "광고")), 500, optional = true),
                Step.Click(listOf(Selector(text = "출석체크")), 1_000), outcome,
            )
        )
        val lines = r.steps.lines()
        assertEquals(r.steps, 3, lines.size)
        assertEquals("✓ 1/4 앱 실행 com.t", lines[0])
        assertTrue(lines[1], lines[1].startsWith("– 2/4") && lines[1].endsWith("못 찾음 (넘어감)"))
        assertTrue(lines[2], lines[2].startsWith("✕ 3/4") && lines[2].contains("출석체크") && lines[2].endsWith(": 못 찾음"))
    }

    /** 새로 깐 스토어: 로그인·권한 화면에서 막히면 뭘 해야 하는지 알려 줌 */
    @Test fun setupScreenIsExplained() = runTest {
        val d = FakeDriver(listOf(FakeNode(text = "로그인할 아이디를\n선택해 주세요", packageName = "com.helper"))).apply { foreground = "com.helper" }
        val s = Scenario("t", 1, "com.t", listOf(Step.Launch("com.t"), Step.Click(listOf(Selector(text = "출석체크")), 1_000)),
            helperPackages = listOf("com.helper"), setup = listOf(SetupHint(Selector(label = "로그인할아이디를"), "로그인하세요")))
        val r = runner(d).run(s)
        assertEquals(CheckInStatus.FAILED, r.status)
        assertTrue(r.message, r.message.endsWith("못 찾음 → 로그인하세요"))
        assertTrue(r.steps, r.steps.endsWith("못 찾음 → 로그인하세요"))
    }

    private val busy = listOf(FakeNode(text = "사용자 급증으로 접속이 지연되고 있습니다."))
    private val busyScenario = Scenario("t", 1, "com.t",
        listOf(Step.Launch("com.t"), Step.Click(listOf(Selector(text = "출석체크")), 1_000), outcome),
        setup = listOf(SetupHint(Selector(label = "사용자급증으로접속이지연"), "사람이 몰렸어요", waitMs = 60_000)))

    /** 접속 지연이면 기다렸다가 앱을 처음부터 다시 */
    @Test fun busyScreenWaitsThenSucceeds() = runTest {
        val d = FakeDriver(busy)
        d.onClick = { d.screen = listOf(FakeNode(text = "출석 완료!")) }
        launch {
            delay(30_000)
            d.screen = listOf(FakeNode(text = "출석체크"))
        }
        val r = runner(d).run(busyScenario)
        assertEquals(CheckInStatus.SUCCESS, r.status)
        assertEquals(listOf("launch:com.t", "launch:com.t", "click:출석체크"), d.actions)
        assertTrue(r.steps, r.steps.contains("접속 지연, 60초 뒤 처음부터 다시 (1/3)"))
        assertTrue("60초 이상 기다려야 함", testScheduler.currentTime >= 60_000)
    }

    /** 계속 막히면 3번까지만. 바깥 재시도(같은 runner 로 또 run)에서는 더 안 기다림 */
    @Test fun busyScreenGivesUpAfterThreeWaits() = runTest {
        val d = FakeDriver(busy)
        val runner = runner(d)
        val r = runner.run(busyScenario)
        assertEquals(CheckInStatus.FAILED, r.status)
        assertTrue(r.message, r.message.endsWith("→ 사람이 몰렸어요"))
        assertEquals(4, d.actions.count { it == "launch:com.t" })
        val t = testScheduler.currentTime
        assertEquals(CheckInStatus.FAILED, runner.run(busyScenario).status)
        assertTrue(testScheduler.currentTime - t < 10_000)
    }

    @Test fun leavingWhileBusyWaitInterrupts() = runTest {
        val d = FakeDriver(busy).apply { foreground = "com.t" }
        launch { delay(20_000); d.foreground = "com.other" }
        val r = runner(d).run(busyScenario)
        assertEquals(CheckInStatus.INTERRUPTED, r.status)
        assertEquals(1, d.actions.count { it == "launch:com.t" })
    }

    /** 막힌 화면의 버튼 이름만 남김. 버튼이 아닌 글자와 계정·금액은 안 남김 (기록이 공개될 수 있음) */
    @Test fun failureListsVisibleButtonsOnly() = runTest {
        fun b(t: String) = FakeNode(text = t, className = "android.widget.Button")
        val sheet = FakeNode(children = listOf(FakeNode(text = "홍길동님 안녕하세요"), b("나중에 하기"), b("확인"), b("me@mail.com"), b("5000원 충전")))
        val d = FakeDriver(listOf(sheet, b("뒤에 깔린 버튼")))
        val r = runner(d).run(scenario(Step.Click(listOf(Selector(text = "출석체크")), 1_000)))
        assertTrue(r.steps, r.steps.endsWith("못 찾음\n· 보이는 버튼: 나중에 하기, 확인"))
    }

    @Test fun permissionScreenAtLaunchIsExplained() = runTest {
        val d = FakeDriver().apply { foreground = "com.android.permissioncontroller" }
        val r = runner(d).run(scenario(Step.Launch("com.t"), outcome))
        assertEquals(CheckInStatus.FAILED, r.status)
        assertTrue(r.message, r.message.contains("앱이 화면에 안 뜸 (com.android.permissioncontroller) → 권한·설정"))
    }

    @Test fun stepsShowLaunchFailure() = runTest {
        val d = FakeDriver().apply { launchOk = false }
        val r = runner(d).run(scenario(Step.Launch("com.t"), outcome))
        assertEquals("✕ 1/2 앱 실행 com.t: 앱 실행 실패", r.steps)
    }

    @Test fun optionalStepFailureContinues() = runTest {
        val d = FakeDriver(listOf(FakeNode(text = "이미 출석하셨습니다")))
        val r = runner(d).run(
            scenario(Step.Click(listOf(Selector(text = "팝업 닫기")), 500, optional = true), outcome)
        )
        assertEquals(CheckInStatus.ALREADY_DONE, r.status)
    }

    @Test fun invisibleNodesIgnored() = runTest {
        val d = FakeDriver(listOf(FakeNode(text = "출석 완료", isVisible = false)))
        val r = runner(d).run(scenario(outcome))
        assertEquals(CheckInStatus.FAILED, r.status)
    }

    @Test fun scrollUntilFound() = runTest {
        val d = FakeDriver(listOf(FakeNode(text = "배너")))
        var scrolls = 0
        d.onScroll = { if (++scrolls == 3) d.screen = listOf(FakeNode(text = "출석 이벤트")) }
        val r = runner(d).run(scenario(Step.ScrollTo(listOf(Selector(textContains = "출석")), 5)))
        assertEquals(CheckInStatus.UNVERIFIED, r.status)
        assertEquals(3, scrolls)
    }

    @Test fun viewIdShortForm() = runTest {
        val d = FakeDriver(listOf(FakeNode(viewId = "com.t:id/attend_btn", text = "GO")))
        runner(d).run(scenario(Step.Click(listOf(Selector(viewId = "attend_btn")), 500)))
        assertEquals(listOf("click:GO"), d.actions)
    }

    @Test fun labelIgnoresSpacesAndMatchesDesc() = runTest {
        val d = FakeDriver(listOf(FakeNode(text = "출석 체크\n하기"), FakeNode(desc = "혜택 탭")))
        val r = runner(d).run(
            scenario(
                Step.Click(listOf(Selector(label = "출석체크하기")), 500),
                Step.Click(listOf(Selector(label = "혜택")), 500),
            )
        )
        assertEquals(CheckInStatus.UNVERIFIED, r.status)
        assertEquals(listOf("click:출석 체크\n하기", "click:혜택 탭"), d.actions)
    }

    @Test fun exactTextDoesNotMatchLongerText() = runTest {
        val d = FakeDriver(listOf(FakeNode(text = "혜택 둘러보기")))
        val r = runner(d).run(scenario(Step.Click(listOf(Selector(text = "혜택")), 500)))
        assertEquals(CheckInStatus.FAILED, r.status)
    }

    private fun board(done: Int) = listOf(
        FakeNode(text = "출석 일수"),
        FakeNode(text = "${done}일 / 20일"),
    ) + (1..20).map { FakeNode(desc = "${it}일차") }

    private val counter = Step.CounterClick(Regex("""(\d+)일/\d+일"""), "{next}일차", 2_000, CheckInStatus.ALREADY_DONE)

    @Test fun counterClickSuccess() = runTest {
        val d = FakeDriver(board(8))
        d.onClick = { d.screen = board(9) }
        val r = runner(d).run(scenario(counter))
        assertEquals(CheckInStatus.SUCCESS, r.status)
        assertEquals(listOf("click:9일차"), d.actions)   // 19일차가 아니라
    }

    /** 첫 누르기가 안 먹혀도 "이미 함"으로 넘기지 않고 한 번 더 */
    @Test fun counterClickIgnoredPressIsRepeated() = runTest {
        val d = FakeDriver(board(8))
        var presses = 0
        d.onClick = { if (++presses == 2) d.screen = board(9) }
        assertEquals(CheckInStatus.SUCCESS, runner(d).run(scenario(counter)).status)
        assertEquals(listOf("click:9일차", "click:9일차"), d.actions)
    }

    /** 결과 문구도 없고 스탬프도 그대로면 앱을 다시 띄우기 전에 그 자리에서 한 번 더 */
    @Test fun ignoredPressIsRepeatedBeforeOutcomeFails() = runTest {
        val d = FakeDriver(stamps(3))
        var presses = 0
        d.onClick = { if (++presses == 2) d.screen = stamps(4) }
        val judge = outcome.copy(counter = Regex("""누적스탬프수량:(\d+)개"""))
        val r = runner(d).run(scenario(Step.Click(listOf(Selector(text = "출석하기")), 1_000), judge))
        assertEquals(CheckInStatus.SUCCESS, r.status)
        assertEquals(2, d.actions.size)
    }

    @Test fun counterClickUnchangedMeansAlreadyDone() = runTest {
        val d = FakeDriver(board(8))
        val r = runner(d).run(scenario(counter))
        assertEquals(CheckInStatus.ALREADY_DONE, r.status)
    }

    @Test fun counterClickFullBoardFails() = runTest {
        val d = FakeDriver(board(20))
        val r = runner(d).run(scenario(counter))
        assertEquals(CheckInStatus.FAILED, r.status)
        assertTrue(r.message, r.message.contains("21일차"))
    }

    // --- 사용자가 끼어든 경우 ---

    private val attend = Step.Click(listOf(Selector(text = "출석체크")), 5_000)

    @Test fun screenOffInterrupts() = runTest {
        val d = FakeDriver(listOf(FakeNode(text = "출석체크")))
        d.screenOn = false
        val r = runner(d).run(
            scenario(Step.Launch("com.t"), Step.Click(listOf(Selector(text = "닫기")), 500, optional = true), attend)
        )
        assertEquals(CheckInStatus.INTERRUPTED, r.status)   // 선택 단계여도 넘어가지 않고 중단
        assertEquals(listOf("launch:com.t"), d.actions)
    }

    @Test fun leavingAppInterruptsWithoutClicking() = runTest {
        // 사용자 앱 화면에도 "출석체크" 글자가 있음 → 눌리면 안 됨
        val d = FakeDriver(listOf(FakeNode(text = "출석체크", packageName = "com.user")))
        d.foreground = "com.t"
        launch { delay(1_000); d.foreground = "com.user" }   // 스토어가 뜬 뒤 사용자가 다른 앱으로
        val r = runner(d).run(scenario(Step.Launch("com.t"), attend, outcome))
        assertEquals(CheckInStatus.INTERRUPTED, r.status)
        assertTrue(r.message, r.message.contains("com.user"))
        assertEquals(listOf("launch:com.t"), d.actions)
    }

    @Test fun briefForegroundBlipIsTolerated() = runTest {
        val d = FakeDriver(listOf(FakeNode(text = "출석체크", packageName = "com.t")))
        d.foreground = "com.android.systemui"
        d.onClick = { d.screen = listOf(FakeNode(text = "출석 완료", packageName = "com.t")) }
        val runner = ScenarioRunner(d, now = { testScheduler.currentTime })
        launch { delay(1_000); d.foreground = "com.t" }
        val r = runner.run(scenario(Step.Launch("com.t"), attend, outcome))
        assertEquals(CheckInStatus.SUCCESS, r.status)
    }

    @Test fun otherAppWindowsIgnored() = runTest {
        // 분할 화면: 다른 앱 창에 같은 글자가 있어도 대상 앱 것만 누름
        val d = FakeDriver(
            listOf(
                FakeNode(text = "출석체크", packageName = "com.user"),
                FakeNode(desc = "앱 버튼", packageName = "com.t", children = listOf(FakeNode(text = "출석체크", packageName = "com.t"))),
            )
        )
        d.foreground = "com.t"
        var clicked: FakeNode? = null
        d.onClick = { clicked = it as FakeNode }
        runner(d).run(scenario(Step.Launch("com.t"), attend))
        assertEquals("com.t", clicked?.packageName)
    }

    @Test fun slowLaunchAfterHomeIsNotInterruption() = runTest {
        // 재시도: 홈 → 실행. 시스템이 몇 초 미뤄서 그동안 런처가 맨 앞
        val d = FakeDriver(listOf(FakeNode(text = "출석체크", packageName = "com.t")))
        d.foreground = "com.sec.android.app.launcher"
        d.onClick = { d.screen = listOf(FakeNode(text = "출석 완료", packageName = "com.t")) }
        launch { delay(5_000); d.foreground = "com.t" }
        val r = runner(d).run(scenario(Step.Launch("com.t"), attend, outcome))
        assertEquals(CheckInStatus.SUCCESS, r.status)
    }

    @Test fun appNeverAppearsFailsNotInterrupted() = runTest {
        val d = FakeDriver(emptyList())
        d.foreground = "com.sec.android.app.launcher"
        val r = runner(d).run(scenario(Step.Launch("com.t"), attend))
        assertEquals(CheckInStatus.FAILED, r.status)
    }

    // --- 언제 뜰지 모르는 팝업 ---

    private val dismissSel = listOf(Selector(label = "오늘그만보기"), Selector(text = "닫기"))

    @Test fun latePopupIsDismissed() = runTest {
        // 처음엔 아무것도 없다가 3초 뒤 팝업이 화면을 덮음 (밑의 버튼은 안 읽힘). 닫으면 원래 화면
        val home = listOf(FakeNode(text = "출석체크"))
        val popup = listOf(FakeNode(text = "광고"), FakeNode(text = "오늘 그만 보기"), FakeNode(text = "닫기"))
        val d = FakeDriver(emptyList())
        launch { delay(3_000); d.screen = popup }
        d.onClick = { n ->
            when (n.text) {
                "오늘 그만 보기" -> d.screen = home
                "출석체크" -> d.screen = listOf(FakeNode(text = "출석 완료"))
            }
        }
        val s = Scenario("t", 1, "com.t", listOf(Step.Launch("com.t"), Step.Delay(4_000), attend, outcome), dismissSel)
        val r = runner(d).run(s)
        assertEquals(CheckInStatus.SUCCESS, r.status)
        assertEquals(listOf("launch:com.t", "click:오늘 그만 보기", "click:출석체크"), d.actions)
    }

    /** 로그인 직후: 동의 창 두 개가 이어서 홈을 덮음. 밑의 버튼은 읽히지만 눌러도 안 먹음 */
    @Test fun blockersAreClosedBeforePressing() = runTest {
        val home = FakeNode(text = "출석체크")
        val d = FakeDriver(listOf(FakeNode(text = "다음에 하기"), home))
        d.onClick = { n ->
            when (n.text) {
                "다음에 하기" -> d.screen = listOf(FakeNode(text = "다음에"), home)
                "다음에" -> d.screen = listOf(home)
                "출석체크" -> if (d.screen.size == 1) d.screen = listOf(FakeNode(text = "출석 완료"))
            }
        }
        val s = Scenario("t", 1, "com.t", listOf(attend, outcome), closeFirst = listOf(Selector(text = "다음에 하기"), Selector(text = "다음에")))
        assertEquals(CheckInStatus.SUCCESS, runner(d).run(s).status)
        assertEquals(listOf("click:다음에 하기", "click:다음에", "click:출석체크"), d.actions)
    }

    /** 누르는 순간 창이 떠서 안 먹으면 닫고 다시 누름 */
    @Test fun pressSwallowedByBlockerIsRepeated() = runTest {
        val home = FakeNode(text = "출석체크")
        val d = FakeDriver(listOf(home))
        var first = true
        d.onClick = { n ->
            when {
                n.text == "다음에" -> d.screen = listOf(home)
                first -> { first = false; d.screen = listOf(FakeNode(text = "다음에"), home) }
                else -> d.screen = listOf(FakeNode(text = "출석 완료"))
            }
        }
        val s = Scenario("t", 1, "com.t", listOf(attend, outcome), closeFirst = listOf(Selector(text = "다음에")))
        assertEquals(CheckInStatus.SUCCESS, runner(d).run(s).status)
        assertEquals(listOf("click:출석체크", "click:다음에", "click:출석체크"), d.actions)
    }

    /** 눌려서 넘어간 뒤에 창이 떴으면 닫기만 하고 다시 누르지 않음 */
    @Test fun pressThatWorkedIsNotRepeated() = runTest {
        val done = FakeNode(text = "출석 완료")
        val d = FakeDriver(listOf(FakeNode(text = "출석체크")))
        d.onClick = { n -> d.screen = if (n.text == "다음에") listOf(done) else listOf(FakeNode(text = "다음에"), done) }
        val s = Scenario("t", 1, "com.t", listOf(attend, outcome), closeFirst = listOf(Selector(text = "다음에")))
        assertEquals(CheckInStatus.SUCCESS, runner(d).run(s).status)
        assertEquals(listOf("click:출석체크", "click:다음에"), d.actions)
    }

    @Test fun targetVisibleMeansNoDismiss() = runTest {
        // 본문에 "닫기" 가 있어도 찾는 버튼이 보이면 안 누름
        val d = FakeDriver(listOf(FakeNode(text = "닫기"), FakeNode(text = "출석체크")))
        val s = Scenario("t", 1, "com.t", listOf(attend), dismissSel)
        runner(d).run(s)
        assertEquals(listOf("click:출석체크"), d.actions)
    }

    @Test fun dismissIsCapped() = runTest {
        // 닫아도 계속 남는 "닫기" → 최대 3번만 누르고 원래 단계는 시간 초과로 실패
        val d = FakeDriver(listOf(FakeNode(text = "닫기")))
        val s = Scenario("t", 1, "com.t", listOf(attend), dismissSel)
        val r = runner(d).run(s)
        assertEquals(CheckInStatus.FAILED, r.status)
        assertEquals(3, d.actions.count { it == "click:닫기" })
    }

    private val counterWithTotal =
        Step.CounterClick(Regex("""(\d+)일/(\d+)일"""), "{next}일차", 2_000, CheckInStatus.ALREADY_DONE)

    @Test fun fullBoardIsDoneNotFailed() = runTest {
        val d = FakeDriver(board(20))
        val r = runner(d).run(scenario(counterWithTotal))
        assertEquals(CheckInStatus.ALREADY_DONE, r.status)
        assertTrue(d.actions.isEmpty())   // 아무것도 안 누름, 스크롤도 안 함
    }

    @Test fun monthResetStartsFromDayOne() = runTest {
        val d = FakeDriver(board(0))
        d.onClick = { d.screen = board(1) }
        val r = runner(d).run(scenario(counterWithTotal))
        assertEquals(CheckInStatus.SUCCESS, r.status)
        assertEquals(listOf("click:1일차"), d.actions)
    }

    @Test fun fullMonthlyBoardPausesUntilNextMonth() = runTest {
        val d = FakeDriver(board(20))
        // 2026-12-20 12:00 KST
        val at = java.time.ZonedDateTime.of(2026, 12, 20, 12, 0, 0, 0, java.time.ZoneId.of("Asia/Seoul")).toInstant().toEpochMilli()
        val r = ScenarioRunner(d, now = { at + testScheduler.currentTime })
            .run(scenario(counterWithTotal.copy(resetsMonthly = true)))
        assertEquals(CheckInStatus.ALREADY_DONE, r.status)
        assertEquals(java.time.LocalDate.of(2027, 1, 1), r.resumeOn)
    }

    private suspend fun kotlinx.coroutines.test.TestScope.fillOne(from: Int): app.autoattend.core.model.RunResult {
        val d = FakeDriver(board(from))
        d.onClick = { d.screen = board(from + 1) }
        val at = java.time.ZonedDateTime.of(2026, 12, 21, 3, 0, 0, 0, java.time.ZoneId.of("Asia/Seoul")).toInstant().toEpochMilli()
        return ScenarioRunner(d, now = { at + testScheduler.currentTime })
            .run(scenario(counterWithTotal.copy(resetsMonthly = true)))
    }

    @Test fun fillingLastDayPausesRightAway() = runTest {
        val r = fillOne(19)
        assertEquals(CheckInStatus.SUCCESS, r.status)
        assertEquals(java.time.LocalDate.of(2027, 1, 1), r.resumeOn)
    }

    @Test fun fillingOtherDayDoesNotPause() = runTest {
        val r = fillOne(18)
        assertEquals(CheckInStatus.SUCCESS, r.status)
        assertEquals(null, r.resumeOn)
    }
}
