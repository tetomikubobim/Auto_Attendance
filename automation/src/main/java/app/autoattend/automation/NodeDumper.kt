package app.autoattend.automation

import android.content.Context
import android.graphics.Rect
import android.view.accessibility.AccessibilityNodeInfo
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 지금 화면의 구조를 글로 저장. 시나리오(어떤 글자/ID 를 누를지)를 쓸 때 보는 용도.
 * 저장 위치: Android/data/<앱>/files/dumps/
 */
internal object NodeDumper {

    /** fileName 을 주면 그 이름으로 덮어씀 (실패 화면은 스토어당 1개만 유지) */
    fun dump(context: Context, roots: List<AccessibilityNodeInfo>, fileName: String? = null, header: String? = null): File {
        val dir = context.getExternalFilesDir("dumps") ?: context.filesDir
        val name = fileName ?: "dump_" + SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date()) + ".txt"
        return dumpTo(File(dir, name), roots, header)
    }

    fun dumpTo(file: File, roots: List<AccessibilityNodeInfo>, header: String? = null): File {
        val sb = StringBuilder()
        header?.let { sb.append(it).append("\n\n") }
        roots.forEachIndexed { i, root ->
            sb.append("===== 창 ").append(i).append(" (").append(root.packageName).append(") =====\n")
            write(root, 0, sb)
        }
        file.parentFile?.mkdirs()
        return file.apply { writeText(sb.toString()) }
    }

    private fun write(n: AccessibilityNodeInfo, depth: Int, sb: StringBuilder) {
        if (depth > 60) return
        val r = Rect().also { n.getBoundsInScreen(it) }
        sb.append("  ".repeat(depth))
            .append(n.className?.toString()?.substringAfterLast('.') ?: "?")
        n.text?.let { sb.append(" text=\"").append(it.toString().replace("\n", "\\n")).append('"') }
        n.contentDescription?.let { sb.append(" desc=\"").append(it.toString().replace("\n", "\\n")).append('"') }
        n.viewIdResourceName?.let { sb.append(" id=").append(it) }
        if (n.isClickable) sb.append(" [click]")
        if (n.isScrollable) sb.append(" [scroll]")
        if (!n.isVisibleToUser) sb.append(" [hidden]")
        sb.append(' ').append(r.toShortString()).append('\n')
        for (i in 0 until n.childCount) n.getChild(i)?.let { write(it, depth + 1, sb) }
    }
}
