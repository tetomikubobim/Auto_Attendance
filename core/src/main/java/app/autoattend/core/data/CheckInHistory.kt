package app.autoattend.core.data

import android.content.Context
import app.autoattend.core.model.CheckInStatus
import app.autoattend.core.model.RunResult
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** 실행 기록. "오늘 했는지"는 한국 날짜 기준 (출석체크가 자정에 초기화되므로) */
class CheckInHistory(context: Context) {

    private val prefs = context.applicationContext.getSharedPreferences("history", Context.MODE_PRIVATE)

    fun isDoneToday(storeId: String): Boolean =
        prefs.getString(KEY_DONE + storeId, null) == today().toString()

    /**
     * 같은 단계에서 실패한 날 수 (그 사이 성공하면 0 부터). 2 이상이면 스토어 화면(UI)이 바뀌었을 가능성이 큼.
     * 하루에 여러 번 실패해도 하루로 센다. 실행 안 한 날은 건너뛴다 (연속 "실행"에서 연속 실패).
     */
    fun failStreak(storeId: String): Int = prefs.getInt(KEY_FAIL_DAYS + storeId, 0)

    /** 오늘 실패한 횟수 (잠금 해제 때마다 끝없이 다시 돌지 않게) */
    fun failsToday(storeId: String): Int = countFails(recent(), storeId, today())

    fun record(result: RunResult) {
        val log = JSONArray(prefs.getString(KEY_LOG, "[]"))
        val trimmed = JSONArray()
        val keepFrom = maxOf(0, log.length() - (MAX_LOG - 1))
        for (i in keepFrom until log.length()) trimmed.put(log.get(i))
        trimmed.put(
            JSONObject()
                .put("store", result.storeId)
                .put("status", result.status.name)
                .put("msg", result.message)
                .put("at", result.timestamp)
                .put("steps", result.steps)
        )
        prefs.edit().apply {
            putString(KEY_LOG, trimmed.toString())
            val id = result.storeId
            if (result.status.countsAsDone) putString(KEY_DONE + id, dateOf(result.timestamp).toString())
            if (result.status.countsAsDone || result.status == CheckInStatus.FAILED && isUserSide(result.message)) {
                remove(KEY_FAIL_DAY + id); remove(KEY_FAIL_STEP + id); remove(KEY_FAIL_DAYS + id)
            } else if (result.status == CheckInStatus.FAILED) {
                val day = dateOf(result.timestamp).toString()
                val step = failedStep(result.message)
                val n = nextFailStreak(
                    prefs.getString(KEY_FAIL_DAY + id, null), prefs.getString(KEY_FAIL_STEP + id, null),
                    prefs.getInt(KEY_FAIL_DAYS + id, 0), day, step,
                )
                putString(KEY_FAIL_DAY + id, day); putString(KEY_FAIL_STEP + id, step); putInt(KEY_FAIL_DAYS + id, n)
            }
        }.apply()
    }

    /** 최근 기록, 최신 것부터 */
    fun recent(): List<RunResult> {
        val log = JSONArray(prefs.getString(KEY_LOG, "[]"))
        return (log.length() - 1 downTo 0).mapNotNull { i ->
            val o = log.getJSONObject(i)
            runCatching {
                RunResult(
                    storeId = o.getString("store"),
                    status = CheckInStatus.valueOf(o.getString("status")),
                    message = o.optString("msg"),
                    timestamp = o.getLong("at"),
                    steps = o.optString("steps"),
                )
            }.getOrNull()
        }
    }

    fun lastResult(storeId: String): RunResult? = recent().firstOrNull { it.storeId == storeId }

    fun clearToday(storeId: String) = prefs.edit().remove(KEY_DONE + storeId).apply()

    companion object {
        val ZONE: ZoneId = ZoneId.of("Asia/Seoul")
        private const val KEY_LOG = "log"
        private const val KEY_DONE = "done_"
        private const val MAX_LOG = 100
        private const val KEY_FAIL_DAY = "fail_day_"
        private const val KEY_FAIL_STEP = "fail_step_"
        private const val KEY_FAIL_DAYS = "fail_days_"

        /** 실패 메시지 "단계 3/7 누르기 [...]: 못 찾음" → 어느 단계인지 ("단계 3/7 누르기 [...]") */
        fun failedStep(message: String): String = message.substringBefore(": ")

        /** 로그인·권한·설치처럼 사용자가 해결할 실패인지 (→ 할 일). 이런 건 "화면이 바뀐 듯" 으로 세지 않음 */
        fun isUserSide(message: String): Boolean = " → " in message || "앱 실행 실패" in message

        fun countFails(results: List<RunResult>, storeId: String, day: LocalDate): Int =
            results.count { it.storeId == storeId && it.status == CheckInStatus.FAILED && dateOf(it.timestamp) == day }

        /** 길면 가운데를 뺌. 기록은 맨 앞(언제·어디)과 맨 뒤(막힌 단계·버전)가 중요하므로 */
        fun shorten(text: String, max: Int): String {
            if (text.length <= max) return text
            val cut = "\n… (가운데 생략) …\n"
            val head = (max - cut.length) / 4
            return text.take(head) + cut + text.takeLast(max - cut.length - head)
        }

        fun nextFailStreak(lastDay: String?, lastStep: String?, n: Int, day: String, step: String): Int = when {
            lastStep != step -> 1          // 다른 단계에서 실패 → 새로 셈
            lastDay == day -> maxOf(n, 1)  // 같은 날 또 실패 → 그대로
            else -> n + 1
        }

        fun today(): LocalDate = LocalDate.now(ZONE)
        fun dateOf(millis: Long): LocalDate = Instant.ofEpochMilli(millis).atZone(ZONE).toLocalDate()
    }
}
