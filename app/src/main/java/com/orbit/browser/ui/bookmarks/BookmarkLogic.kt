package com.orbit.browser.ui.bookmarks

import com.orbit.browser.data.store.BookmarkNode

/** 폴더 이동 대상 한 줄. [id]가 null이면 최상위. */
data class MoveTarget(val id: String?, val title: String, val depth: Int)

/** Android에 의존하지 않는 북마크 화면 로직 (단위 시험용). */
object BookmarkLogic {

    /** 폴더가 먼저, 그 안에서는 원래 순서. 끌어서 순서 변경은 같은 종류 안에서만 허용하기 위함. */
    fun foldersFirst(nodes: List<BookmarkNode>): List<BookmarkNode> =
        nodes.filter { it.isFolder } + nodes.filter { !it.isFolder }

    /** [id] 자신과 그 하위 노드 id 전부. */
    fun subtreeIds(all: List<BookmarkNode>, id: String): Set<String> {
        val byParent = all.groupBy { it.parentId }
        val out = HashSet<String>()
        val stack = ArrayDeque<String>().apply { add(id) }
        while (stack.isNotEmpty()) {
            val cur = stack.removeLast()
            if (!out.add(cur)) continue
            byParent[cur].orEmpty().forEach { stack.add(it.id) }
        }
        return out
    }

    /** [id]를 옮길 수 있는 폴더 목록(최상위 포함, 깊이 표시). 자기 자신·하위·현재 부모는 제외. */
    fun moveTargets(all: List<BookmarkNode>, id: String, rootTitle: String): List<MoveTarget> {
        val node = all.firstOrNull { it.id == id } ?: return emptyList()
        val banned = if (node.isFolder) subtreeIds(all, id) else emptySet()
        val byParent = all.filter { it.isFolder }.groupBy { it.parentId }
        val out = ArrayList<MoveTarget>()
        if (node.parentId != null) out.add(MoveTarget(null, rootTitle, 0))
        fun walk(parent: String?, depth: Int) {
            for (f in byParent[parent].orEmpty().sortedBy { it.position }) {
                if (f.id in banned) continue
                if (f.id != node.parentId) out.add(MoveTarget(f.id, f.title, depth))
                walk(f.id, depth + 1)
            }
        }
        walk(null, 1)
        return out
    }

    /** 위쪽 경로 문자열. 최상위면 [rootTitle]만. */
    fun breadcrumb(path: List<BookmarkNode>, rootTitle: String): String =
        (listOf(rootTitle) + path.map { it.title.ifBlank { "?" } }).joinToString(" > ")

    /** 항목 [from]을 [to] 위치로 옮긴 새 목록. */
    fun reordered(ids: List<String>, from: Int, to: Int): List<String> {
        if (from !in ids.indices || to !in ids.indices) return ids
        val m = ids.toMutableList()
        m.add(to, m.removeAt(from))
        return m
    }

    /** 끌던 행을 놓을 때의 판정. */
    enum class DropZone { INTO, REORDER }

    /**
     * 손가락 y가 대상 행 높이의 가운데 50%(25%~75%)에 있으면 폴더 안으로 넣기, 아니면 순서 바꾸기.
     */
    fun dropZone(fingerY: Float, rowTop: Float, rowHeight: Float): DropZone {
        if (rowHeight <= 0f) return DropZone.REORDER
        val rel = (fingerY - rowTop) / rowHeight
        return if (rel >= 0.25f && rel <= 0.75f) DropZone.INTO else DropZone.REORDER
    }

    /** [dragged]를 [target] 폴더 안에 넣을 수 있나. 폴더가 아니거나 자기 자신·자기 하위면 불가. */
    fun canDropInto(all: List<BookmarkNode>, dragged: String, target: BookmarkNode): Boolean {
        if (!target.isFolder || target.id == dragged) return false
        return target.id !in subtreeIds(all, dragged)
    }
}
