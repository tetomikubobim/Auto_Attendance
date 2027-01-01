package app.autoattend.core.scenario

import app.autoattend.core.model.BranchCase
import app.autoattend.core.model.CheckInStatus
import app.autoattend.core.model.ExchangeSpec
import app.autoattend.core.model.RewardRule
import app.autoattend.core.model.OutcomeRule
import app.autoattend.core.model.Scenario
import app.autoattend.core.model.Selector
import app.autoattend.core.model.SetupHint
import app.autoattend.core.model.Step
import org.json.JSONArray
import org.json.JSONObject

class ScenarioFormatException(message: String) : Exception(message)

/**
 * 시나리오 JSON → Scenario. 형식은 README 의 "시나리오 형식" 참고.
 * 모르는 키는 무시하므로 "_note" 같은 메모를 넣어도 된다.
 */
object ScenarioParser {

    const val DEFAULT_TIMEOUT_MS = 10_000L
    const val SUPPORTED_VERSION = 1

    fun parse(json: String): Scenario {
        try {
            val root = JSONObject(json)
            val version = root.optInt("version", 1)
            if (version > SUPPORTED_VERSION) {
                throw ScenarioFormatException("시나리오 version $version 은 이 앱이 모름 (지원: $SUPPORTED_VERSION). 앱을 업데이트하세요")
            }
            val target = root.getString("targetPackage")
            val steps = root.getJSONArray("steps")
            return Scenario(
                storeId = root.getString("storeId"),
                version = version,
                targetPackage = target,
                steps = (0 until steps.length()).map { i ->
                    try {
                        parseStep(steps.getJSONObject(i), target)
                    } catch (e: Exception) {
                        throw ScenarioFormatException("steps[$i]: ${e.message}")
                    }
                },
                dismiss = popups(root, "dismiss"),
                closeFirst = popups(root, "closeFirst"),
                exchange = root.optJSONObject("exchange")?.let { o ->
                    try {
                        exchange(o)
                    } catch (e: Exception) {
                        throw ScenarioFormatException("exchange: ${e.message}")
                    }
                },
                helperPackages = root.optJSONArray("helperPackages")?.let { a -> (0 until a.length()).map { a.getString(it) } } ?: emptyList(),
                setup = root.optJSONArray("setup")?.let { a ->
                    try {
                        (0 until a.length()).map { a.getJSONObject(it).let { o -> SetupHint(selector(o), o.getString("message"), o.optLong("waitSec", 0) * 1_000) } }
                    } catch (e: Exception) {
                        throw ScenarioFormatException("setup: ${e.message}")
                    }
                } ?: emptyList(),
            )
        } catch (e: ScenarioFormatException) {
            throw e
        } catch (e: Exception) {
            throw ScenarioFormatException("시나리오 JSON 오류: ${e.message}")
        }
    }

    private fun popups(root: JSONObject, key: String): List<Selector> {
        val arr = root.optJSONArray(key) ?: return emptyList()
        try {
            return (0 until arr.length()).map { selector(arr.getJSONObject(it)) }
        } catch (e: Exception) {
            throw ScenarioFormatException("$key: ${e.message}")
        }
    }

    private fun parseStep(o: JSONObject, target: String): Step {
        val optional = o.optBoolean("optional", false)
        val timeout = o.optLong("timeoutMs", DEFAULT_TIMEOUT_MS)
        return when (val action = o.getString("action")) {
            "launch" -> Step.Launch(o.optString("package").ifEmpty { target }, optional)
            "openUri" -> Step.OpenUri(o.getString("uri"), o.optString("package").ifEmpty { null }, optional)
            "waitFor" -> Step.WaitFor(selectors(o), timeout, optional)
            "click" -> Step.Click(selectors(o), timeout, optional)
            "scrollTo" -> Step.ScrollTo(selectors(o), o.optInt("maxScrolls", 10), optional)
            "delay" -> Step.Delay(o.getLong("ms"), optional)
            "back" -> Step.Back(optional)
            "outcome" -> Step.Outcome(rules(o.getJSONArray("rules")), timeout, optional,
                counter = o.optString("counter").ifEmpty { null }?.let { Regex(it) })
            "branch" -> {
                val arr = o.getJSONArray("cases")
                if (arr.length() == 0) throw ScenarioFormatException("cases 가 비어 있음")
                Step.Branch(
                    cases = (0 until arr.length()).map { i ->
                        val c = arr.getJSONObject(i)
                        val sub = c.optJSONArray("steps")
                        BranchCase(
                            anyOf = selectors(c),
                            steps = sub?.let { a ->
                                (0 until a.length()).map { j ->
                                    try { parseStep(a.getJSONObject(j), target) } catch (e: Exception) {
                                        throw ScenarioFormatException("cases[$i].steps[$j]: ${e.message}")
                                    }
                                }
                            } ?: emptyList(),
                        )
                    },
                    timeoutMs = timeout,
                    optional = optional,
                )
            }
            "capture" -> Step.Capture(o.getString("name"), o.optBoolean("optional", true))
            "ocrClick" -> Step.OcrClick(o.getString("text"), timeout, o.optInt("maxScrolls", 3), optional)
            "counterClick" -> Step.CounterClick(
                counter = Regex(o.getString("counter")),
                target = o.getString("target"),
                timeoutMs = timeout,
                ifUnchanged = status(o.optString("ifUnchanged", "ALREADY_DONE"), "ifUnchanged"),
                optional = optional,
                resetsMonthly = o.optBoolean("resetsMonthly", false),
            )
            else -> throw ScenarioFormatException("모르는 action \"$action\"")
        }
    }

    /** "anyOf": [ {선택자}, ... ] 또는 단계 객체에 선택자 필드를 바로 적은 형태 둘 다 허용 */
    private fun selectors(o: JSONObject): List<Selector> {
        val arr = o.optJSONArray("anyOf") ?: return listOf(selector(o))
        if (arr.length() == 0) throw ScenarioFormatException("anyOf 가 비어 있음")
        return (0 until arr.length()).map { selector(arr.getJSONObject(it)) }
    }

    private fun selector(o: JSONObject): Selector {
        fun s(key: String) = if (o.has(key)) o.getString(key) else null
        return Selector(
            label = s("label"),
            text = s("text"),
            textContains = s("textContains"),
            desc = s("desc"),
            descContains = s("descContains"),
            viewId = s("viewId"),
            className = s("className"),
        )
    }

    private fun exchange(o: JSONObject): ExchangeSpec {
        fun strings(arr: JSONArray?) = arr?.let { a -> (0 until a.length()).map { a.getString(it) } } ?: emptyList()
        val slotTexts = o.optJSONArray("slotTexts")
        val then = o.optJSONArray("then")
        val rewards = o.optJSONArray("rewards")
        return ExchangeSpec(
            name = o.optString("name").ifEmpty { "보상" },
            counter = Regex(o.getString("counter")),
            need = o.getInt("need"),
            slots = o.getInt("slots"),
            slot = o.getInt("slot"),
            slotTexts = slotTexts?.let { a -> (0 until a.length()).map { strings(a.getJSONArray(it)) } } ?: emptyList(),
            screenTexts = strings(o.optJSONArray("screenTexts")),
            then = then?.let { a ->
                (0 until a.length()).map { i ->
                    try { parseStep(a.getJSONObject(i), "") } catch (e: Exception) { throw ScenarioFormatException("then[$i]: ${e.message}") }
                }
            } ?: emptyList(),
            rewards = rewards?.let { a ->
                (0 until a.length()).map { a.getJSONObject(it).let { r -> RewardRule(r.getString("keyword"), r.getString("name")) } }
            } ?: emptyList(),
            timeoutMs = o.optLong("timeoutMs", DEFAULT_TIMEOUT_MS),
        )
    }

    private fun status(value: String, field: String): CheckInStatus = try {
        CheckInStatus.valueOf(value)
    } catch (e: IllegalArgumentException) {
        throw ScenarioFormatException("$field 는 SUCCESS / ALREADY_DONE / FAILED 중 하나")
    }

    private fun rules(arr: JSONArray): List<OutcomeRule> {
        if (arr.length() == 0) throw ScenarioFormatException("rules 가 비어 있음")
        return (0 until arr.length()).map { i ->
            val r = arr.getJSONObject(i)
            OutcomeRule(selector(r), status(r.getString("status"), "rules[$i].status"))
        }
    }
}
