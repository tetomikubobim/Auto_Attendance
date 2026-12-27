package app.autoattend.automation

import android.graphics.Rect
import android.view.accessibility.AccessibilityNodeInfo
import app.autoattend.core.ui.Box
import app.autoattend.core.ui.UiNode

/** AccessibilityNodeInfo → core 의 UiNode. 자식은 필요할 때만 읽는다 */
internal class A11yNode(val info: AccessibilityNodeInfo) : UiNode {
    override val text: String? get() = info.text?.toString()
    override val desc: String? get() = info.contentDescription?.toString()
    override val viewId: String? get() = info.viewIdResourceName
    override val className: String? get() = info.className?.toString()
    override val isClickable: Boolean get() = info.isClickable
    override val isVisible: Boolean get() = info.isVisibleToUser
    override val packageName: String? get() = info.packageName?.toString()
    override val bounds: Box get() = Rect().also { info.getBoundsInScreen(it) }.let { Box(it.left, it.top, it.right, it.bottom) }
    override val children: List<UiNode> by lazy {
        (0 until info.childCount).mapNotNull { info.getChild(it)?.let(::A11yNode) }
    }
}
