package app.autoattend.core

import app.autoattend.core.ui.Box
import app.autoattend.core.ui.ScreenText
import app.autoattend.core.ui.UiDriver
import app.autoattend.core.ui.UiNode

data class FakeNode(
    override val text: String? = null,
    override val desc: String? = null,
    override val viewId: String? = null,
    override val className: String? = null,
    override val isClickable: Boolean = true,
    override val isVisible: Boolean = true,
    override val children: List<UiNode> = emptyList(),
    override val packageName: String? = null,
    override val bounds: Box? = null,
) : UiNode

/** 화면 목록을 가진 가짜 기기. 누를 때마다 onClick 으로 다음 화면을 정한다 */
class FakeDriver(var screen: List<UiNode> = emptyList()) : UiDriver {
    val actions = mutableListOf<String>()
    var onClick: (UiNode) -> Unit = {}
    var onScroll: () -> Unit = {}
    var launchOk = true
    var foreground: String? = null
    var screenOn = true
    /** OCR 결과 (null = OCR 못 함). 함수라 누른 뒤 화면을 바꿀 수 있음 */
    var ocr: () -> List<ScreenText>? = { null }
    val saved = mutableListOf<String>()

    override suspend fun readScreenText(saveAs: String?): List<ScreenText>? {
        saveAs?.let(saved::add)
        return ocr()
    }
    override suspend fun capture(name: String) = true.also { actions += "capture:$name" }
    override suspend fun reveal(node: UiNode) = true.also { actions += "reveal" }

    override fun foregroundPackage() = foreground
    override fun isScreenUsable() = screenOn

    override fun roots() = screen
    override suspend fun launch(packageName: String) = launchOk.also { actions += "launch:$packageName" }
    override suspend fun openUri(uri: String, packageName: String?) = true.also { actions += "uri:$uri" }
    override suspend fun click(node: UiNode): Boolean {
        actions += "click:${node.text ?: node.desc}"
        onClick(node)
        return true
    }
    override suspend fun scrollForward(): Boolean { actions += "scroll"; onScroll(); return true }
    override fun back() = true.also { actions += "back" }
    override fun home() = true.also { actions += "home" }
}
