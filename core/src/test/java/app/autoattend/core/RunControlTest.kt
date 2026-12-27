package app.autoattend.core

import app.autoattend.core.model.BranchCase
import app.autoattend.core.model.CheckInStatus
import app.autoattend.core.model.OutcomeRule
import app.autoattend.core.model.Scenario
import app.autoattend.core.model.Selector
import app.autoattend.core.model.Step
import app.autoattend.core.scenario.RetryRequested
import app.autoattend.core.scenario.RunControl
import app.autoattend.core.scenario.ScenarioParser
import app.autoattend.core.scenario.ScenarioRunner
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/** 월요일 약관 분기(branch) · 화면 저장(capture) · 재생/멈춤/리트라이 */
class RunControlTest {

    private fun TestScope.runner(d: FakeDriver, c: RunControl? = null) =
        ScenarioRunner(d, now = { testScheduler.currentTime }, control = c)

    private fun scenario(vararg steps: Step) = Scenario("t", 1, "com.t", steps.toList())

    private val done = Step.Outcome(listOf(OutcomeRule(Selector(label = "완료"), CheckInStatus.SUCCESS)), 2_000)

    private val monday = Step.Branch(
        listOf(
            BranchCase(listOf(Selector(desc = "출석체크하기")), emptyList()),
            BranchCase(
                listOf(Selector(descContains = "참여하기")),
                listOf(
                    Step.Click(listOf(Selector(descContains = "참여하기")), 1_000),
                    Step.Click(listOf(Selector(label = "전체동의하기")), 1_000),
                    Step.Click(listOf(Selector(label = "응모완료하기")), 1_000),
                ),
            ),
        ),
        timeoutMs = 2_000,
    )

    @Test fun normalDaySkipsConsentEvenIfButtonOffscreen() = runTest {
        val d = FakeDriver(listOf(FakeNode(desc = "출석체크하기", isVisible = false), FakeNode(text = "출석 완료")))
        val r = runner(d).run(scenario(monday, done))
        assertEquals(CheckInStatus.SUCCESS, r.status)
        assertEquals(emptyList<String>(), d.actions)
    }

    @Test fun mondayRunsConsentSteps() = runTest {
        val d = FakeDriver(listOf(FakeNode(desc = "갤스로 출석하라 참여하기")))
        d.onClick = { n ->
            d.screen = when (n.desc ?: n.text) {
                "갤스로 출석하라 참여하기" -> listOf(FakeNode(text = "전체 동의하기"), FakeNode(text = "응모 완료하기"))
                "응모 완료하기" -> listOf(FakeNode(text = "출석 완료"))
                else -> d.screen
            }
        }
        val r = runner(d).run(scenario(monday, done))
        assertEquals(CheckInStatus.SUCCESS, r.status)
        assertEquals(listOf("click:갤스로 출석하라 참여하기", "click:전체 동의하기", "click:응모 완료하기"), d.actions)
    }

    @Test fun branchFailsWhenNothingMatches() = runTest {
        val d = FakeDriver(listOf(FakeNode(text = "딴 화면")))
        val r = runner(d).run(scenario(monday, done))
        assertEquals(CheckInStatus.FAILED, r.status)
    }

    @Test fun pauseHoldsClicksAndDoesNotEatTimeout() = runTest {
        val c = RunControl().apply { pause() }
        val d = FakeDriver(listOf(FakeNode(text = "출석체크")))
        launch { delay(60_000); assertTrue(d.actions.isEmpty()); c.resume() }
        val r = runner(d, c).run(scenario(Step.Click(listOf(Selector(text = "출석체크")), 1_000)))
        assertEquals(CheckInStatus.UNVERIFIED, r.status)
        assertEquals(listOf("click:출석체크"), d.actions)
        assertTrue(testScheduler.currentTime >= 60_000)
    }

    @Test fun pausedAndLeftAppInterrupts() = runTest {
        val c = RunControl()
        val d = FakeDriver(listOf(FakeNode(text = "x")))
        d.foreground = "com.t"
        d.onClick = { c.pause(); d.foreground = "launcher" }
        val r = runner(d, c).run(
            scenario(Step.Launch("com.t"), Step.Click(listOf(Selector(text = "x")), 1_000), Step.Delay(10), Step.Back())
        )
        assertEquals(CheckInStatus.INTERRUPTED, r.status)
    }

    @Test fun retryThrowsOut() = runTest {
        val c = RunControl()
        val d = FakeDriver(listOf(FakeNode(text = "x")))
        d.onClick = { c.requestRetry() }
        try {
            runner(d, c).run(scenario(Step.Click(listOf(Selector(text = "x")), 1_000), Step.Back()))
            fail("리트라이가 안 올라옴")
        } catch (e: RetryRequested) { /* ok */ }
    }

    @Test fun retryDisabledIsIgnored() {
        val c = RunControl()
        c.retryEnabled = false
        c.requestRetry()
        assertFalse(c.takeRetry())
    }

    @Test fun captureStepCallsDriverAndNeverFails() = runTest {
        val d = FakeDriver(listOf(FakeNode(text = "x")))
        val r = runner(d).run(scenario(Step.Capture("a")))
        assertEquals(CheckInStatus.UNVERIFIED, r.status)
        assertEquals(listOf("capture:a"), d.actions)
    }

    @Test fun parsesBranchAndCapture() {
        val s = ScenarioParser.parse(
            """{"storeId":"g","targetPackage":"p","steps":[
              {"action":"branch","timeoutMs":5,"cases":[{"anyOf":[{"desc":"a"}],"steps":[]},
                {"descContains":"b","steps":[{"action":"capture","name":"n"},{"action":"click","label":"c"}]}]}]}"""
        )
        val b = s.steps[0] as Step.Branch
        assertEquals(2, b.cases.size)
        assertEquals(Step.Capture("n"), b.cases[1].steps[0])
    }
}
