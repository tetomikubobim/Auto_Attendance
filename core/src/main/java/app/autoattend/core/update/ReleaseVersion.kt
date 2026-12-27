package app.autoattend.core.update

import org.json.JSONObject

/** GitHub 릴리스 태그("v0.1.0")와 앱 버전("0.1.0") 비교 */
object ReleaseVersion {

    /** 릴리스 API 응답에서 태그만. 없거나 버전 모양이 아니면 null */
    fun tagOf(json: String): String? =
        runCatching { JSONObject(json).getString("tag_name") }.getOrNull()?.takeIf { parse(it) != null }

    /** tag 가 current 보다 새 버전인지. 둘 중 하나라도 못 읽으면 false (괜한 알림 방지) */
    fun isNewer(tag: String, current: String): Boolean {
        val a = parse(tag) ?: return false
        val b = parse(current) ?: return false
        for (i in 0 until maxOf(a.size, b.size)) {
            val d = a.getOrElse(i) { 0 }.compareTo(b.getOrElse(i) { 0 })
            if (d != 0) return d > 0
        }
        return false
    }

    private fun parse(v: String): List<Int>? {
        val s = v.trim().removePrefix("v").removePrefix("V")
        if (!Regex("""\d{1,6}(\.\d{1,6})*""").matches(s)) return null
        return s.split('.').map { it.toInt() }
    }
}
