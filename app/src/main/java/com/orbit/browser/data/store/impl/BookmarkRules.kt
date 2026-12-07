package com.orbit.browser.data.store.impl

import com.orbit.browser.data.store.BookmarkNode

/** 북마크 트리 규칙 (순수 함수, 7.2). */
object BookmarkRules {
    /** [id]를 [newParentId] 아래로 옮기면 순환이 생기는가. [parents]는 id -> parentId. */
    fun wouldCycle(parents: Map<String, String?>, id: String, newParentId: String?): Boolean {
        var cur = newParentId
        var guard = 0
        while (cur != null) {
            if (cur == id) return true
            cur = parents[cur]
            if (++guard > parents.size + 1) return true // 이미 깨진 데이터
        }
        return false
    }

    /** [rootId]와 모든 하위 id. */
    fun subtreeIds(nodes: Collection<BookmarkNode>, rootId: String): Set<String> {
        val byParent = nodes.groupBy { it.parentId }
        val out = LinkedHashSet<String>()
        val stack = ArrayDeque<String>().apply { add(rootId) }
        while (stack.isNotEmpty()) {
            val id = stack.removeLast()
            if (!out.add(id)) continue
            byParent[id]?.forEach { stack.add(it.id) }
        }
        return out
    }

    /** 중복 id, 고아, 부모가 폴더 아님, 순환, 폴더/북마크 형식 오류면 IllegalArgumentException. */
    fun validate(nodes: List<BookmarkNode>) {
        val byId = HashMap<String, BookmarkNode>()
        for (n in nodes) {
            require(byId.put(n.id, n) == null) { "duplicate id ${n.id}" }
            require(n.isFolder || n.url != null) { "bookmark without url ${n.id}" }
            require(!n.isFolder || n.url == null) { "folder with url ${n.id}" }
        }
        for (n in nodes) {
            val p = n.parentId ?: continue
            val parent = byId[p]
            require(parent != null) { "orphan ${n.id}" }
            require(parent.isFolder) { "parent not folder ${n.id}" }
        }
        val parents = nodes.associate { it.id to it.parentId }
        for (n in nodes) {
            require(!wouldCycle(parents, n.id, n.parentId)) { "cycle at ${n.id}" }
        }
    }

    /** 같은 부모 안의 순서 목록에서 [id]를 빼고 [position](범위 보정)에 끼운 id 목록. */
    fun insertAt(siblings: List<String>, id: String, position: Int): List<String> {
        val l = siblings.filter { it != id }.toMutableList()
        l.add(position.coerceIn(0, l.size), id)
        return l
    }

    /** [idsInOrder]에 없는 기존 id는 뒤에 현재 순서대로 붙인다. 모르는 id는 무시. */
    fun reorderIds(current: List<String>, idsInOrder: List<String>): List<String> {
        val known = current.toHashSet()
        val head = idsInOrder.filter { it in known }.distinct()
        val seen = head.toHashSet()
        return head + current.filter { it !in seen }
    }
}
