package app.autoattend.core.model

/**
 * 화면 요소 하나를 찾는 조건. 지정한 조건을 "모두" 만족해야 일치.
 * 시나리오 JSON 의 필드 이름과 1:1 대응한다.
 *
 * 글자 비교는 전부 공백·줄바꿈을 무시한다 ("출석 체크하기" == "출석체크하기").
 * 화면 배치는 자주 바뀌므로 시나리오는 되도록 label(문구) 위주로 쓴다.
 */
data class Selector(
    val label: String? = null,         // 글자 또는 설명(desc) 어느 쪽에든 포함 — 기본으로 쓸 것
    val text: String? = null,          // 글자 정확히 일치 (앞뒤 공백 무시)
    val textContains: String? = null,  // 글자에 포함
    val desc: String? = null,          // contentDescription 정확히 일치 (아이콘 버튼 등)
    val descContains: String? = null,
    val viewId: String? = null,        // "pkg:id/name" 전체 또는 "name" 만
    val className: String? = null,     // 예: android.widget.Button
) {
    init {
        require(listOf(label, text, textContains, desc, descContains, viewId).any { !it.isNullOrEmpty() }) {
            "선택자에 label/text/textContains/desc/descContains/viewId 중 하나는 있어야 합니다"
        }
    }

    override fun toString(): String = buildList {
        label?.let { add("\"$it\"") }
        text?.let { add("text=\"$it\"") }
        textContains?.let { add("text~\"$it\"") }
        desc?.let { add("desc=\"$it\"") }
        descContains?.let { add("desc~\"$it\"") }
        viewId?.let { add("id=$it") }
        className?.let { add("class=$it") }
    }.joinToString(" ", "[", "]")
}
