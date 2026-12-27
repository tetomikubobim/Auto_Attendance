package app.autoattend.core

import app.autoattend.core.model.ExchangeSpec
import app.autoattend.core.model.ExchangeStatus
import app.autoattend.core.model.RewardRule
import app.autoattend.core.model.Scenario
import app.autoattend.core.model.Selector
import app.autoattend.core.model.Step
import app.autoattend.core.scenario.ScenarioParser
import app.autoattend.core.scenario.ScenarioRunner
import app.autoattend.core.ui.Box
import app.autoattend.core.ui.ScreenText
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 갤럭시 위클리 출석 개근상 교환 (실기기 화면 구조를 본뜸: 스탬프 수가 세 칸, 교환 버튼은 글자 없는 Button 4개) */
class ExchangeTest {

    private val pkg = "com.sec.android.app.samsungapps"
    private val scenario = Scenario("galaxy", 1, pkg, emptyList())
    private val spec = ExchangeSpec(
        name = "개근상",
        counter = Regex("누적스탬프수량:(\\d+)개"), need = 7, slots = 4, slot = 4,
        slotTexts = listOf(listOf("5%"), listOf("15%"), listOf("20%"), listOf("개근상", "교환")),
        screenTexts = listOf("기프트카드"),
        then = listOf(
            Step.OcrClick("개근상랜덤혜택받기", timeoutMs = 3_000, maxScrolls = 1),
            Step.Click(listOf(Selector(desc = "즉석당첨확인")), timeoutMs = 3_000),
        ),
        rewards = listOf(RewardRule("기프트카드", "기프트카드 1만 원권"), RewardRule("30%", "30% 할인 쿠폰")),
        timeoutMs = 3_000,
    )

    private val RESULT = "exchange_result.png"
    private fun box(i: Int) = Box(129 + i * 210, 587, 324 + i * 210, 908)
    private fun button(i: Int) = FakeNode(className = "android.widget.Button", bounds = box(i), viewId = "gmp-$i")

    private fun page(stamps: Int, buttons: Int = 4, popup: List<FakeNode> = emptyList()) = listOf(
        FakeNode(isClickable = false, packageName = pkg, children = listOf(
            FakeNode(isClickable = false, children = listOf(
                FakeNode("누적 스탬프 수량 : ", isClickable = false),
                FakeNode("$stamps", isClickable = false),
                FakeNode("개", isClickable = false),
            )),
            FakeNode(isClickable = false, desc = "15% 할인 쿠폰 받기", children = (0 until buttons).map(::button)),
            FakeNode(desc = "출석체크하기", className = "android.widget.ImageButton"),
        ) + popup),
    )

    private fun board(fourth: String = "개근상") = listOf(
        ScreenText("5%", box(0).copy(bottom = 700)), ScreenText("교환하기", box(0).copy(top = 800)),
        ScreenText("15%", box(1).copy(bottom = 700)), ScreenText("교환하기", box(1).copy(top = 800)),
        ScreenText("20%", box(2).copy(bottom = 700)), ScreenText("교환하기", box(2).copy(top = 800)),
        ScreenText(fourth, box(3).copy(bottom = 700)), ScreenText("교환하기", box(3).copy(top = 800)),
        ScreenText("30% 할인 쿠폰", Box(300, 1470, 560, 1520)),
        ScreenText("갤럭시 스토어 기프트카드", Box(320, 1560, 580, 1600)),
    )

    private fun kotlinx.coroutines.test.TestScope.runner(d: FakeDriver) =
        ScenarioRunner(d, now = { testScheduler.currentTime }).also { d.foreground = pkg }

    // 확인 페이지: 글자 없는 버튼 2개 (받기 / 돌아가기), 글자는 그림 → OCR
    private val getBtn = FakeNode(className = "android.widget.Button", bounds = Box(150, 1895, 930, 2033), viewId = "get")
    private val backBtn = FakeNode(className = "android.widget.Button", bounds = Box(150, 2063, 930, 2201), viewId = "back")
    private val confirmPage = listOf(FakeNode(isClickable = false, packageName = pkg, bounds = Box(0, 0, 1080, 2340),
        children = listOf(FakeNode("개근상 랜덤 할인 쿠폰 받기", isClickable = false), getBtn, backBtn)))
    private val confirmOcr = listOf(
        ScreenText("교환하시겠습니까?", Box(200, 640, 880, 760)),
        ScreenText("30% 할인 쿠폰", Box(150, 1940, 400, 1990)), ScreenText("기프트카드 1만 원권", Box(600, 1940, 950, 1990)),
        ScreenText("개근상 랜덤 혜택 받기", Box(350, 1940, 730, 1990).copy(top = 1930, bottom = 2000)),
        ScreenText("이벤트로 돌아가기", Box(380, 2100, 700, 2160)),
    )
    private val card = FakeNode(desc = "즉석당첨확인", className = "android.widget.ImageButton", bounds = Box(0, 302, 1080, 2296))
    private val revealPage = listOf(FakeNode(isClickable = false, packageName = pkg, children = listOf(FakeNode("개근상 쿠폰", isClickable = false), card)))
    private val revealOcr = listOf(ScreenText("위클리 출석체크", Box(80, 560, 1000, 700)), ScreenText("화면을 터치하여", Box(400, 2220, 680, 2260)))

    /** 실기기 흐름: 4번째 버튼 → 확인 페이지 받기 → 즉석 당첨 카드 → 결과 */
    private fun realFlow(d: FakeDriver, result: List<ScreenText>) {
        var ocrNow: List<ScreenText> = board()
        d.ocr = { ocrNow }
        d.onClick = { n ->
            when (n.viewId ?: n.desc) {
                "gmp-3" -> { d.screen = confirmPage; ocrNow = confirmOcr }
                "get" -> { d.screen = revealPage; ocrNow = revealOcr }
                "back" -> error("돌아가기를 누르면 안 됨")
                "즉석당첨확인" -> ocrNow = revealOcr.take(1) + result
            }
        }
    }

    @Test fun `7개 + 보상판 그대로 = 교환 - 받기 - 카드 - 30퍼 결과 읽음`() = runTest {
        val d = FakeDriver(page(7))
        realFlow(d, listOf(ScreenText("30%", Box(320, 1780, 620, 1880)), ScreenText("할인 쿠폰", Box(290, 1900, 610, 1980))))
        val r = runner(d).runExchange(scenario, spec)
        assertEquals(r.toString(), ExchangeStatus.EXCHANGED, r.status)
        assertEquals("30% 할인 쿠폰", r.reward)
        assertTrue(r.clicked)
        assertEquals(listOf("reveal", "click:null", "click:null", "click:즉석당첨확인"), d.actions)
        assertTrue(RESULT in d.saved)
    }

    @Test fun `확인 페이지에 있던 기프트카드 글자는 결과로 안 침 - 기프트카드 당첨이면 그걸 읽음`() = runTest {
        val d = FakeDriver(page(7))
        realFlow(d, listOf(ScreenText("1만 원", Box(320, 1780, 620, 1880)), ScreenText("기프트 카드", Box(290, 1900, 610, 1980))))
        val r = runner(d).runExchange(scenario, spec)
        assertEquals("기프트카드 1만 원권", r.reward)
    }

    @Test fun `결과를 못 읽어도 교환은 한 것으로 - 다시 안 누름`() = runTest {
        val d = FakeDriver(page(7))
        realFlow(d, emptyList())
        val r = runner(d).runExchange(scenario, spec)
        assertEquals(ExchangeStatus.EXCHANGED, r.status)
        assertNull(r.reward)
        assertTrue(r.clicked)
    }

    @Test fun `확인 페이지 받기 버튼을 못 찾으면 확인 필요 - 눌렀다고 표시`() = runTest {
        val d = FakeDriver(page(7))
        realFlow(d, emptyList())
        val inner = d.onClick
        d.onClick = { n -> inner(n); if (n.viewId == "gmp-3") d.ocr = { confirmOcr.filter { "받기" !in it.text } } }
        val r = runner(d).runExchange(scenario, spec)
        assertEquals(r.toString(), ExchangeStatus.UNSURE, r.status)
        assertTrue(r.clicked)
        assertTrue(d.actions.count { it.startsWith("click") } == 1)
    }

    @Test fun `누른 뒤 화면이 꺼져 중단돼도 눌렀다고 표시`() = runTest {
        val d = FakeDriver(page(7))
        realFlow(d, emptyList())
        val inner = d.onClick
        d.onClick = { n -> inner(n); if (n.viewId == "gmp-3") d.screenOn = false }
        val r = runner(d).runExchange(scenario, spec)
        assertEquals(r.toString(), ExchangeStatus.INTERRUPTED, r.status)
        assertTrue(r.clicked)
    }

    @Test fun `누르기 전에 중단되면 안 눌렀다고 표시`() = runTest {
        val d = FakeDriver(page(7))
        d.screenOn = false
        val r = runner(d).runExchange(scenario, spec)
        assertEquals(ExchangeStatus.INTERRUPTED, r.status)
        assertFalse(r.clicked)
    }

    @Test fun `출석 안내 창이 가리고 있으면 사라질 때까지 다시 확인`() = runTest {
        val d = FakeDriver(page(7))
        var shots = 0
        realFlow(d, listOf(ScreenText("30%", Box(320, 1780, 620, 1880))))
        val flow = d.ocr
        d.ocr = { if (++shots <= 2) listOf(ScreenText("재접속해주세요!", box(0))) else flow() }
        val r = runner(d).runExchange(scenario, spec)
        assertEquals(r.toString(), ExchangeStatus.EXCHANGED, r.status)
    }

    @Test fun `계속 가려져 있으면 끝내 안 누름`() = runTest {
        val d = FakeDriver(page(7))
        d.ocr = { listOf(ScreenText("재접속해주세요!", box(0))) }
        assertEquals(ExchangeStatus.BOARD_CHANGED, runner(d).runExchange(scenario, spec).status)
        assertTrue(d.actions.none { it.startsWith("click") })
    }

    @Test fun `6개면 안 누름`() = runTest {
        val d = FakeDriver(page(6))
        d.ocr = { board() }
        val r = runner(d).runExchange(scenario, spec)
        assertEquals(ExchangeStatus.NOT_FULL, r.status)
        assertFalse(r.clicked)
        assertTrue(d.actions.none { it.startsWith("click") })
    }

    @Test fun `4번째 칸 글자가 다르면 보상판 바뀜 - 안 누름`() = runTest {
        val d = FakeDriver(page(7))
        d.ocr = { board(fourth = "50%") }
        val r = runner(d).runExchange(scenario, spec)
        assertEquals(ExchangeStatus.BOARD_CHANGED, r.status)
        assertTrue(d.actions.none { it.startsWith("click") })
    }

    @Test fun `버튼이 4개가 아니면 안 누름`() = runTest {
        val d = FakeDriver(page(7, buttons = 5))
        d.ocr = { board() }
        assertEquals(ExchangeStatus.BOARD_CHANGED, runner(d).runExchange(scenario, spec).status)
        assertTrue(d.actions.none { it.startsWith("click") })
    }

    @Test fun `OCR 안 되면 안 누름`() = runTest {
        val d = FakeDriver(page(7))
        val r = runner(d).runExchange(scenario, spec)
        assertEquals(ExchangeStatus.FAILED, r.status)
        assertTrue(d.actions.none { it.startsWith("click") })
    }

    @Test fun `시나리오 JSON 의 exchange 해석`() {
        val s = ScenarioParser.parse(
            """{"storeId":"g","targetPackage":"p","steps":[{"action":"launch"}],
               "exchange":{"name":"개근상","counter":"누적스탬프수량:(\\d+)개","need":7,"slots":4,"slot":4,
                 "slotTexts":[["5%"],[],[],["개근상"]],"screenTexts":["기프트카드"],
                 "then":[{"action":"ocrClick","text":"개근상랜덤혜택받기"},{"action":"click","desc":"즉석당첨확인"}],"rewards":[{"keyword":"30%","name":"30% 쿠폰"}]}}"""
        )
        val x = s.exchange!!
        assertEquals(7, x.need); assertEquals(4, x.slot); assertEquals(listOf("개근상"), x.slotTexts[3])
        assertEquals("30% 쿠폰", x.rewards.single().name)
        assertEquals(Step.OcrClick("개근상랜덤혜택받기", 10_000, 3), x.then[0])
    }
}
