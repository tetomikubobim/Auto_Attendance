package app.autoattend.core.update

import org.json.JSONObject

/** 릴리스에 붙은 APK. sha256 은 GitHub 가 알려 준 값 (없으면 null) */
data class ReleaseApk(val tag: String, val url: String, val sha256: String?)

/** GitHub 릴리스 태그("v0.1.0")와 앱 버전("0.1.0") 비교 */
object ReleaseVersion {

    /** 릴리스 API 응답에서 태그만. 없거나 버전 모양이 아니면 null */
    fun tagOf(json: String): String? =
        runCatching { JSONObject(json).getString("tag_name") }.getOrNull()?.takeIf { parse(it) != null }

    /** 릴리스 API 응답에서 첫 번째 .apk 파일. 주소가 urlPrefix 로 시작하지 않으면 믿지 않음 (null) */
    fun apkOf(json: String, urlPrefix: String): ReleaseApk? = runCatching {
        val tag = tagOf(json) ?: return null
        val assets = JSONObject(json).getJSONArray("assets")
        (0 until assets.length()).map { assets.getJSONObject(it) }
            .firstOrNull { it.getString("name").endsWith(".apk") && it.getString("browser_download_url").startsWith(urlPrefix) }
            ?.let { a ->
                val sha = a.optString("digest").takeIf { it.startsWith("sha256:") }?.removePrefix("sha256:")?.lowercase()
                ReleaseApk(tag, a.getString("browser_download_url"), sha)
            }
    }.getOrNull()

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
