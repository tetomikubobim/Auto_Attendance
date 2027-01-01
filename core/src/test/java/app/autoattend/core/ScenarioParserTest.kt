package app.autoattend.core

import app.autoattend.core.model.CheckInStatus
import app.autoattend.core.model.Step
import app.autoattend.core.scenario.ScenarioFormatException
import app.autoattend.core.scenario.ScenarioParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class ScenarioParserTest {

    @Test fun parsesAllActions() {
        val s = ScenarioParser.parse(
            """
            {"storeId":"x","version":1,"targetPackage":"com.x","_note":"무시됨",
             "steps":[
               {"action":"launch"},
               {"action":"openUri","uri":"x://a"},
               {"action":"waitFor","text":"홈","timeoutMs":500},
               {"action":"click","anyOf":[{"textContains":"출석"},{"viewId":"btn"}],"optional":true},
               {"action":"scrollTo","textContains":"이벤트","maxScrolls":3},
               {"action":"delay","ms":100},
               {"action":"back"},
               {"action":"outcome","rules":[{"textContains":"완료","status":"SUCCESS"}]}
             ]}
            """
        )
        assertEquals(8, s.steps.size)
        assertEquals("com.x", (s.steps[0] as Step.Launch).packageName)
        val click = s.steps[3] as Step.Click
        assertTrue(click.optional)
        assertEquals(2, click.anyOf.size)
        assertEquals(500L, (s.steps[2] as Step.WaitFor).timeoutMs)
        assertEquals(CheckInStatus.SUCCESS, (s.steps[7] as Step.Outcome).rules[0].status)
    }

    @Test fun rejectsUnknownAction() {
        val e = assertThrows(ScenarioFormatException::class.java) {
            ScenarioParser.parse("""{"storeId":"x","targetPackage":"p","steps":[{"action":"fly"}]}""")
        }
        assertTrue(e.message!!.contains("steps[0]"))
    }

    @Test fun rejectsEmptySelector() {
        assertThrows(ScenarioFormatException::class.java) {
            ScenarioParser.parse("""{"storeId":"x","targetPackage":"p","steps":[{"action":"click"}]}""")
        }
    }

    @Test fun rejectsNewerVersion() {
        assertThrows(ScenarioFormatException::class.java) {
            ScenarioParser.parse("""{"storeId":"x","version":99,"targetPackage":"p","steps":[]}""")
        }
    }

    /** 앱에 들어가는 실제 시나리오 파일들이 전부 파싱되는지 */
    @Test fun bundledScenariosParse() {
        val files = File("..").walkTopDown()
            .filter { it.path.replace('\\', '/').contains("src/main/assets/scenarios/") && it.extension == "json" }
            .toList()
        assertTrue("시나리오 파일을 못 찾음", files.isNotEmpty())
        for (f in files) {
            val s = ScenarioParser.parse(f.readText())
            assertEquals("${f.name} 의 storeId 는 파일 이름과 같아야 함", f.nameWithoutExtension, s.storeId)
        }
    }

    @Test fun parsesSetupWait() {
        val s = ScenarioParser.parse(
            """{"storeId":"x","targetPackage":"p","setup":[{"label":"지연","message":"m","waitSec":60},{"label":"로그인","message":"m"}],"steps":[]}"""
        )
        assertEquals(listOf(60_000L, 0L), s.setup.map { it.waitMs })
    }

    @Test fun parsesDismiss() {
        val s = ScenarioParser.parse(
            """{"storeId":"x","targetPackage":"p","dismiss":[{"label":"오늘그만보기"},{"text":"닫기"}],"steps":[]}"""
        )
        assertEquals(2, s.dismiss.size)
        assertEquals("닫기", s.dismiss[1].text)
        assertTrue(ScenarioParser.parse("""{"storeId":"x","targetPackage":"p","steps":[]}""").dismiss.isEmpty())
    }
}
