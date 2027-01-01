package app.autoattend.automation

import java.io.File
import java.time.LocalDate

/** dumps/captures/<날짜>/ 가 계속 쌓이지 않게, KEEP_DAYS 일 지난 날짜 폴더를 지움. 날짜 이름이 아닌 것은 건드리지 않음 */
internal object CaptureCleaner {

    const val KEEP_DAYS = 30L

    fun clean(captures: File, today: LocalDate) {
        captures.listFiles()?.filter { it.isDirectory && isOld(it.name, today) }?.forEach { it.deleteRecursively() }
    }

    fun isOld(name: String, today: LocalDate): Boolean {
        val day = runCatching { LocalDate.parse(name) }.getOrNull() ?: return false
        return day.isBefore(today.minusDays(KEEP_DAYS))
    }
}
