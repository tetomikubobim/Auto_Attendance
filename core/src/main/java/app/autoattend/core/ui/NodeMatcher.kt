package app.autoattend.core.ui

import app.autoattend.core.model.Selector

object NodeMatcher {

    /** 공백·줄바꿈 제거. 화면마다 띄어쓰기/줄바꿈이 달라도 같은 문구로 본다 */
    fun normalize(s: String?): String? = s?.filterNot { it.isWhitespace() }

    fun matches(node: UiNode, s: Selector): Boolean {
        val text = normalize(node.text)
        val desc = normalize(node.desc)
        if (s.label != null) {
            val want = normalize(s.label)!!
            if (text?.contains(want) != true && desc?.contains(want) != true) return false
        }
        if (s.text != null && text != normalize(s.text)) return false
        if (s.textContains != null && text?.contains(normalize(s.textContains)!!) != true) return false
        if (s.desc != null && desc != normalize(s.desc)) return false
        if (s.descContains != null && desc?.contains(normalize(s.descContains)!!) != true) return false
        if (s.viewId != null && !idMatches(node.viewId, s.viewId)) return false
        if (s.className != null && node.className != s.className) return false
        return true
    }

    private fun idMatches(actual: String?, wanted: String): Boolean {
        if (actual == null) return false
        return if (':' in wanted) actual == wanted else actual.endsWith(":id/$wanted")
    }

    /** 선택자 목록을 순서대로 시도해 처음 찾은 노드 (화면 위→아래, 너비 우선) */
    fun findFirst(roots: List<UiNode>, anyOf: List<Selector>): UiNode? {
        for (s in anyOf) {
            find(roots) { matches(it, s) }?.let { return it }
        }
        return null
    }

    /** includeHidden: 화면 밖(스크롤 아래)에 있는 노드까지. 웹페이지는 화면 밖 내용도 트리에 있다 */
    fun find(roots: List<UiNode>, includeHidden: Boolean = false, predicate: (UiNode) -> Boolean): UiNode? {
        val queue = ArrayDeque(roots)
        while (queue.isNotEmpty()) {
            val n = queue.removeFirst()
            if (!n.isVisible && !includeHidden) {
                queue.addAll(n.children)   // 부모가 안 보인다고 표시돼도 자식은 보일 수 있음
                continue
            }
            if (predicate(n)) return n
            queue.addAll(n.children)
        }
        return null
    }
}
