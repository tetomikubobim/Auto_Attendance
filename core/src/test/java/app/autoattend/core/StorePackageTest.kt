package app.autoattend.core

import app.autoattend.core.model.Scenario
import app.autoattend.core.model.Selector
import app.autoattend.core.model.Step
import app.autoattend.core.store.pickPackage
import org.junit.Assert.assertEquals
import org.junit.Test

/** 통신사마다 패키지 이름이 다른 스토어 (원스토어) */
class StorePackageTest {
    private val names = listOf("skt", "kt", "lg")

    private fun pick(open: Set<String>, installed: Set<String> = open) = pickPackage(names, { it in open }, { it in installed })

    @Test fun opensTheOneThatCanBeOpened() {
        assertEquals("lg", pick(open = setOf("lg"), installed = setOf("skt", "lg")))   // SKT용은 껍데기
        assertEquals("kt", pick(open = setOf("kt")))
        assertEquals("skt", pick(open = setOf("skt", "lg")))
    }

    @Test fun shellOnlyIsStillInstalled() {
        assertEquals("skt", pick(open = emptySet(), installed = setOf("skt")))   // 실패 이유를 기록에 남기려고
        assertEquals(null, pick(open = emptySet()))
    }

    @Test fun scenarioFollowsThePackage() {
        val click = Step.Click(listOf(Selector(text = "출석")), 1_000)
        val s = Scenario("onestore", 1, "skt", listOf(Step.Launch("skt"), Step.Launch("other"), Step.OpenUri("u", "skt"), click))
        val lg = s.withPackage("lg")
        assertEquals("lg", lg.targetPackage)
        assertEquals(listOf(Step.Launch("lg"), Step.Launch("other"), Step.OpenUri("u", "lg"), click), lg.steps)
        assertEquals(s, s.withPackage("skt"))
    }
}
