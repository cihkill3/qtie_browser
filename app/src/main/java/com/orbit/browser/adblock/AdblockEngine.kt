package com.orbit.browser.adblock

import java.util.concurrent.locks.ReentrantReadWriteLock
import kotlin.concurrent.read
import kotlin.concurrent.write

/**
 * Yerel motor tutamacının güvenli sarmalayıcısı.
 *
 * `shouldInterceptRequest` birden çok iş parçacığından çağrılırken listeler
 * arka planda yenilenebiliyor; okuma kilidi, sorgu sürerken eski tutamacın
 * serbest bırakılmasını (use-after-free) engeller.
 */
class AdblockEngine private constructor(@Volatile private var handle: Long) {

    private val lock = ReentrantReadWriteLock()

    fun isValid(): Boolean = lock.read { handle != 0L }

    /**
     * @return [NativeAdblock] bit maskesi; motor yoksa 0.
     */
    fun match(url: String, sourceUrl: String, requestType: String, method: String): Int = lock.read {
        val h = handle
        if (h == 0L) 0 else NativeAdblock.nativeMatch(h, url, sourceUrl, requestType, method)
    }

    /** `$important` kuralı istisnaları geçersiz kılar (motorun `should_block` mantığı). */
    fun blocks(url: String, sourceUrl: String, requestType: String, method: String = "GET"): Boolean {
        val r = match(url, sourceUrl, requestType, method)
        if (r and NativeAdblock.IMPORTANT != 0) return true
        return r and NativeAdblock.MATCHED != 0 && r and NativeAdblock.EXCEPTION == 0
    }

    /** 막힌 요청 대신 돌려줄 redirect 리소스 (W14, 명세 10.2). 없으면 null. */
    fun redirect(url: String, sourceUrl: String, requestType: String, method: String = "GET"): RedirectResource? = lock.read {
        val h = handle
        if (h == 0L) return@read null
        RedirectResource.parse(NativeAdblock.nativeRedirect(h, url, sourceUrl, requestType, method))
    }

    fun cosmetic(url: String): CosmeticResult? = lock.read {
        val h = handle
        if (h == 0L) return@read null
        val a = NativeAdblock.nativeCosmetic(h, url) ?: return@read null
        val exc = a.getOrElse(NativeAdblock.COS_EXCEPTIONS) { "" }
        CosmeticResult(
            css = a.getOrElse(NativeAdblock.COS_CSS) { "" },
            script = a.getOrElse(NativeAdblock.COS_SCRIPT) { "" },
            proceduralJson = a.getOrElse(NativeAdblock.COS_PROCEDURAL) { "[]" },
            genericHide = a.getOrElse(NativeAdblock.COS_GENERICHIDE) { "0" } == "1",
            exceptions = if (exc.isEmpty()) NO_EXCEPTIONS else exc.split('\n').toTypedArray()
        ).also { r -> hostOf(url)?.let { host -> synchronized(exceptionCache) { exceptionCache[Pair(h, host)] = r.exceptions } } }
    }

    /**
     * [url]의 문서에서 풀린 일반 선택자(`사이트#@#선택자`). [classIdCss]에 그대로 넘겨야 그 예외가 적용된다 (W21 H-5:
     * 늘 빈 목록을 넘겨, 예외로 풀어 둔 요소까지 숨겼다). 호스트별로 조금만 기억해 둔다(엔진이 바뀌면 새로 묻는다).
     */
    fun cosmeticExceptions(url: String): Array<String> {
        val host = hostOf(url) ?: return NO_EXCEPTIONS
        val h = handle
        if (h == 0L) return NO_EXCEPTIONS
        synchronized(exceptionCache) { exceptionCache[Pair(h, host)] }?.let { return it }
        return cosmetic(url)?.exceptions ?: NO_EXCEPTIONS
    }

    private val exceptionCache = object : LinkedHashMap<Pair<Long, String>, Array<String>>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Pair<Long, String>, Array<String>>?): Boolean = size > 24
    }

    /** DOM'da gerçekten bulunan sınıf/kimliklere karşılık gelen genel seçiciler. */
    fun classIdCss(
        classes: Array<String>,
        ids: Array<String>,
        exceptions: Array<String>
    ): String = lock.read {
        val h = handle
        if (h == 0L) return@read ""
        NativeAdblock.nativeClassIdCss(h, classes, ids, exceptions)?.firstOrNull() ?: ""
    }

    /** Motoru doğrudan dosyaya serileştirir; bayt dizisi Java yığınına girmez. */
    fun serializeTo(file: java.io.File): Boolean = lock.read {
        val h = handle
        h != 0L && NativeAdblock.nativeSerializeToFile(h, file.absolutePath)
    }

    /**
     * Yeni derlenmiş motoru devreye alır ve eskisini serbest bırakır.
     *
     * [other] tutamacını devralır; çağrıdan sonra [other] geçersizdir. Bu
     * yüzden [serializeTo] gibi işlemler swap'tan önce yapılmalıdır.
     */
    fun swap(other: AdblockEngine) {
        val incoming = other.detach()
        if (incoming == 0L) return
        lock.write {
            val old = handle
            handle = incoming
            if (old != 0L) NativeAdblock.nativeFree(old)
        }
    }

    private fun detach(): Long = lock.write {
        val h = handle
        handle = 0L
        h
    }

    fun close() {
        lock.write {
            if (handle != 0L) {
                NativeAdblock.nativeFree(handle)
                handle = 0L
            }
        }
    }

    /** scriptlet·redirect 리소스 모음 파일을 넣는다. [AdblockService]가 install 전에 한 번 부른다. */
    fun loadResourcesFile(path: String): Boolean = lock.write {
        val h = handle
        h != 0L && NativeAdblock.nativeLoadResourcesFile(h, path)
    }

    /** 문서 시작 통로용 scriptlet 글자 (명세 10.2). */
    fun scriptlets(url: String): String = lock.read {
        val h = handle
        if (h == 0L) "" else NativeAdblock.nativeScriptlets(h, url) ?: ""
    }

    data class CosmeticResult(
        val css: String,
        val script: String,
        val proceduralJson: String,
        val genericHide: Boolean,
        val exceptions: Array<String> = NO_EXCEPTIONS
    )

    companion object {
        private val NO_EXCEPTIONS = emptyArray<String>()

        /** http(s) 주소의 호스트(소문자). 아니면 null. */
        internal fun hostOf(url: String): String? {
            val scheme = url.substringBefore("://", "").lowercase()
            if (scheme != "http" && scheme != "https") return null
            val authority = url.substring(scheme.length + 3).takeWhile { it != '/' && it != '?' && it != '#' }.substringAfterLast('@')
            val host = if (authority.startsWith("[")) authority.substringBefore(']') + "]" else authority.substringBefore(':')
            return host.lowercase().ifEmpty { null }
        }

        /** Motorsuz (her şeye izin veren) örnek. */
        fun empty() = AdblockEngine(0L)

        fun fromFiles(paths: Array<String>, trustedCount: Int, extra: String): AdblockEngine? {
            if (!NativeAdblock.available) return null
            val h = NativeAdblock.nativeNewFromFiles(paths, trustedCount, extra, true)
            return if (h == 0L) null else AdblockEngine(h)
        }

        fun fromCacheFile(file: java.io.File): AdblockEngine? {
            if (!NativeAdblock.available) return null
            val h = NativeAdblock.nativeFromCacheFile(file.absolutePath)
            return if (h == 0L) null else AdblockEngine(h)
        }
    }
}
