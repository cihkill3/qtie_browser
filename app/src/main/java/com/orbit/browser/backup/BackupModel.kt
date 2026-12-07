package com.orbit.browser.backup

import com.orbit.browser.data.store.BookmarkNode
import com.orbit.browser.data.store.LocalItem

/** 백업 범주 (명세 9.1). [key]는 파일의 `sections` 값이자 최상위 필드 이름. */
enum class BackupCategory(val key: String) {
    SETTINGS("settings"),
    LOCAL_ITEMS("localItems"),
    BOOKMARKS("bookmarks"),
    SITE_POLICIES("sitePolicies"),
    SUBSCRIPTIONS("subscriptions");

    companion object {
        fun fromKey(k: String): BackupCategory? = entries.firstOrNull { it.key == k }
    }
}

/** 사이트별 정책. [features]는 Orbit의 siteOverrides 항목(`cv`, `anim` ...). */
data class SitePolicy(
    val host: String,
    val allowlisted: Boolean,
    val features: Map<String, Boolean>,
)

/** 필터 구독. 목록만 담는다. 내려받은 규칙 본문은 넣지 않는다. */
data class SubscriptionData(
    val enabledListIds: List<String>,
    val customFilterUrls: List<String>,
    val customRules: String,
)

/**
 * 백업 한 건의 내용. 파일에 없는 범주는 null.
 * [settings] 값은 Boolean, Int, Long, Double, String, List<String>만 쓴다.
 */
data class BackupData(
    val settings: Map<String, Any?>? = null,
    val localItems: List<LocalItem>? = null,
    val bookmarks: List<BookmarkNode>? = null,
    val sitePolicies: List<SitePolicy>? = null,
    val subscriptions: SubscriptionData? = null,
) {
    fun categories(): Set<BackupCategory> = buildSet {
        if (settings != null) add(BackupCategory.SETTINGS)
        if (localItems != null) add(BackupCategory.LOCAL_ITEMS)
        if (bookmarks != null) add(BackupCategory.BOOKMARKS)
        if (sitePolicies != null) add(BackupCategory.SITE_POLICIES)
        if (subscriptions != null) add(BackupCategory.SUBSCRIPTIONS)
    }
}

enum class BackupError { TOO_LARGE, TOO_DEEP, CORRUPT, WRONG_FORMAT, FUTURE_SCHEMA, IO }

/** 파일을 읽지 못하거나 적용할 수 없을 때. 화면은 [error]로 문구를 고른다. 주소·내용은 메시지에 넣지 않는다. */
class BackupException(val error: BackupError, message: String, cause: Throwable? = null) :
    Exception(message, cause)

data class ExcludedItem(val category: BackupCategory, val label: String, val reason: String)

enum class BackupSource { NATIVE, TF_MOD }

/** 가져오기 전 미리보기. [data]는 검사를 통과한 항목만 담는다. */
data class ImportPreview(
    val source: BackupSource,
    val schemaVersion: Int,
    val data: BackupData,
    /** 범주별 적용될 개수. 파일에 없는 범주는 키가 없다. */
    val counts: Map<BackupCategory, Int>,
    val excluded: List<ExcludedItem>,
    /** Mod 가져오기에서 변환하지 못한 항목 이름 ("지원 안 함"). */
    val unsupported: List<String> = emptyList(),
) {
    val categories: Set<BackupCategory> get() = counts.keys
}

object BackupLimits {
    const val MAX_FILE_BYTES = 10 * 1024 * 1024
    const val MAX_JSON_DEPTH = 32
    const val MAX_BOOKMARKS = 10_000
    const val MAX_SITE_POLICIES = 1_000
    const val MAX_FILTER_URLS = 20
    const val MAX_LOCAL_ITEMS = 5_000
    const val MAX_SETTINGS = 500
    const val MAX_LIST_IDS = 500
    const val MAX_TITLE = 2_000
    const val MAX_URL = 8_192
    const val MAX_HOST = 253
    const val MAX_STRING_SETTING = 8_192
    const val MAX_CUSTOM_RULES = 1_000_000
}
