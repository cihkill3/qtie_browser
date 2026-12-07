package com.orbit.browser.data.store

import androidx.annotation.WorkerThread

/*
 * 저장 계층의 자료형과 인터페이스 (명세 7.2·7.3). 구현은 DATA WP(`data/store/impl/`).
 *
 * 규칙
 * - 모든 메서드는 작업 스레드에서 부른다(@WorkerThread). 화면 코드는 실행기를 거쳐 부른다 (6장).
 * - 쓰기는 각각 하나의 트랜잭션이다. `replaceAll`은 전부 성공하거나 전부 되돌린다(백업 적용, 9장).
 * - id는 UUID 문자열, 시간은 UTC 밀리초.
 * - 시크릿 탭은 어떤 저장소에도 넣지 않는다.
 */

enum class TabKind { WEB, HOME }

/** POST로 연 항목은 자동으로 다시 보내지 않는다 (7.3). */
enum class ReplayPolicy { SAFE_GET, REQUIRES_USER_ACTION }

/** 탭 하나의 앱 기록 항목. 목록 안의 순서가 `position`이다. */
data class NavEntry(
    val id: String,
    val url: String,
    val title: String,
    val replayPolicy: ReplayPolicy = ReplayPolicy.SAFE_GET,
)

/**
 * 일반 탭 하나. [entries]는 최대 20개(7.3 창 계산 결과), [currentIndex]는 그 안의 현재 위치.
 * HOME 탭은 [entries]가 비어 있을 수 있다.
 */
data class TabRecord(
    val id: String,
    val position: Int,
    val kind: TabKind,
    val entries: List<NavEntry>,
    val currentIndex: Int,
    val lastAccessAt: Long,
)

/** 저장된 세션 전체 (`session` 1행 + 탭들). [tabs]는 position 순. */
data class SessionRecord(
    val schemaVersion: Int,
    val selectedTabId: String?,
    val savedAt: Long,
    val tabs: List<TabRecord>,
)

/** 로컬 페이지 항목 (5.7). */
data class LocalItem(
    val id: String,
    val title: String,
    val url: String,
    val position: Int,
)

/**
 * 북마크 또는 폴더 (7.2, D-22). [parentId]가 null이면 최상위.
 * 폴더는 [url]이 null. [position]은 같은 부모 안의 순서.
 */
data class BookmarkNode(
    val id: String,
    val parentId: String?,
    val isFolder: Boolean,
    val title: String,
    val url: String?,
    val position: Int,
    val createdAt: Long = 0L,
)

/** 일반 탭 세션 (6장 TabRepository). */
interface TabStore {
    @WorkerThread fun loadSession(): SessionRecord?

    /** 세션 전체를 교체한다 (앱 종료·백그라운드 진입 때). */
    @WorkerThread fun saveSession(session: SessionRecord)

    /** 탭 하나를 추가하거나 바꾼다 (이동 확정 때마다, 7.3). */
    @WorkerThread fun upsertTab(tab: TabRecord)

    @WorkerThread fun removeTab(tabId: String)

    /** 탭 순서를 [tabIdsInOrder] 순서로 다시 매긴다. */
    @WorkerThread fun reorderTabs(tabIdsInOrder: List<String>)

    @WorkerThread fun setSelectedTab(tabId: String?)

    @WorkerThread fun clear()
}

/** 로컬 페이지 항목 (6장 LocalPageRepository). */
interface LocalItemStore {
    /** position 순. */
    @WorkerThread fun all(): List<LocalItem>

    /** 맨 뒤에 추가하고 만든 항목을 돌려준다. 중복 판정은 호출하는 쪽(HOME)이 한다. */
    @WorkerThread fun add(title: String, url: String): LocalItem

    /** 제목·주소를 바꾼다. 없는 id면 false. */
    @WorkerThread fun update(id: String, title: String, url: String): Boolean

    @WorkerThread fun remove(id: String): Boolean

    /** [idsInOrder] 순서로 position을 다시 매긴다. */
    @WorkerThread fun reorder(idsInOrder: List<String>)

    /** 전부 교체 (백업 적용·Mod 가져오기). 실패하면 기존 데이터 유지. */
    @WorkerThread fun replaceAll(items: List<LocalItem>)
}

/** 북마크와 폴더 (7.2, D-22). */
interface BookmarkStore {
    /** [parentId] 바로 아래 항목, position 순. null이면 최상위. */
    @WorkerThread fun children(parentId: String?): List<BookmarkNode>

    /** 전체 (백업용). */
    @WorkerThread fun all(): List<BookmarkNode>

    @WorkerThread fun get(id: String): BookmarkNode?

    /** 최상위에서 [id]까지의 폴더 경로 (화면 위쪽 경로 표시). [id] 자신 포함. */
    @WorkerThread fun path(id: String): List<BookmarkNode>

    @WorkerThread fun isBookmarked(url: String): Boolean

    @WorkerThread fun findByUrl(url: String): BookmarkNode?

    @WorkerThread fun addBookmark(parentId: String?, title: String, url: String): BookmarkNode

    @WorkerThread fun addFolder(parentId: String?, title: String): BookmarkNode

    /** 제목(폴더 이름 포함)과 주소를 바꾼다. 폴더는 [url]을 무시한다. */
    @WorkerThread fun update(id: String, title: String, url: String?): Boolean

    /**
     * [id]를 [newParentId] 아래 [position]으로 옮긴다.
     * 자기 자신이나 자기 하위 폴더로 옮기면(순환) 바꾸지 않고 false.
     */
    @WorkerThread fun move(id: String, newParentId: String?, position: Int): Boolean

    /** 같은 부모 안에서 [idsInOrder] 순서로 position을 다시 매긴다. */
    @WorkerThread fun reorder(parentId: String?, idsInOrder: List<String>)

    /** 지운다. 폴더면 하위 전부 함께 지운다 (확인은 화면이 한다). */
    @WorkerThread fun delete(id: String): Boolean

    /** 전부 교체 (백업 적용). 순환·고아가 있으면 예외를 던지고 기존 데이터 유지. */
    @WorkerThread fun replaceAll(nodes: List<BookmarkNode>)
}
