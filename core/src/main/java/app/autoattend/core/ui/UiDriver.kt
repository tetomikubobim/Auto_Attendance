package app.autoattend.core.ui

/**
 * 화면을 읽고 조작하는 수단의 추상화.
 * 지금 구현은 접근성 서비스(automation 모듈) 하나지만, core 는 이 인터페이스만 안다.
 * → 실행 로직을 가짜 드라이버로 단위 테스트할 수 있고, 나중에 다른 방식(예: WebView)으로 바꿔도 core 는 그대로.
 */
interface UiDriver {
    /** 지금 화면의 최상위 노드들 (창마다 하나) */
    fun roots(): List<UiNode>
    suspend fun launch(packageName: String): Boolean
    /** 마지막 launch 가 false 였던 이유 (기록용) */
    val launchError: String? get() = null
    suspend fun openUri(uri: String, packageName: String?): Boolean
    suspend fun click(node: UiNode): Boolean
    suspend fun scrollForward(): Boolean
    fun back(): Boolean
    fun home(): Boolean

    /** 사용자가 지금 보고 있는(맨 앞, 활성) 창의 앱 패키지. 알 수 없으면 null */
    fun foregroundPackage(): String? = null

    /** 화면이 켜져 있고 잠금이 풀려 있는지 (다른 앱을 누를 수 있는 상태인지) */
    fun isScreenUsable(): Boolean = true

    /**
     * 화면을 찍어 글자를 읽음 (OCR). 그림으로만 된 문구(웹페이지 이미지 버튼 등) 확인용.
     * saveAs 를 주면 찍은 화면을 그 이름으로 저장. 못 하면(지원 안 함·실패) null
     */
    suspend fun readScreenText(saveAs: String? = null): List<ScreenText>? = null

    /** 지금 화면(그림 + 구조)을 기록용으로 저장. 저장했으면 true */
    suspend fun capture(name: String): Boolean = false

    /** 요소가 화면 가운데쯤 오도록 스크롤. 다 보이게 됐으면 true */
    suspend fun reveal(node: UiNode): Boolean = node.isVisible
}

/** 화면 좌표 사각형 */
data class Box(val left: Int, val top: Int, val right: Int, val bottom: Int) {
    val centerX get() = (left + right) / 2
    val centerY get() = (top + bottom) / 2
    val isEmpty get() = right <= left || bottom <= top
    operator fun contains(other: Box) = other.centerX in left..right && other.centerY in top..bottom
}

/** OCR 로 읽은 글자 한 줄과 화면 위치 */
data class ScreenText(val text: String, val bounds: Box)

/** 화면 요소 하나 (읽기 전용 뷰) */
interface UiNode {
    val text: String?
    val desc: String?
    val viewId: String?
    val className: String?
    val isClickable: Boolean
    val isVisible: Boolean
    val children: List<UiNode>
    /** 이 노드가 속한 앱 패키지. 모르면 null */
    val packageName: String? get() = null
    /** 화면 위치. 모르면 null */
    val bounds: Box? get() = null
}
