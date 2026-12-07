package com.orbit.browser.adblock

/**
 * `libadblock_jni.so` içindeki Brave adblock motoruna açılan JNI yüzeyi.
 * Buradaki imzalar `rust/adblock-jni/src/lib.rs` ile birebir eşleşmek zorunda.
 */
internal object NativeAdblock {

    /** Kütüphane yüklenemezse uygulama çökmemeli; engelleme devre dışı kalır. */
    val available: Boolean = try {
        System.loadLibrary("adblock_jni")
        true
    } catch (t: Throwable) {
        false
    }

    // nativeMatch bit maskesi — lib.rs'teki sabitlerle aynı.
    const val MATCHED = 1
    const val EXCEPTION = 1 shl 1
    const val IMPORTANT = 1 shl 2
    const val REDIRECT = 1 shl 3

    // nativeCosmetic dizi indeksleri
    const val COS_CSS = 0
    const val COS_SCRIPT = 1
    const val COS_PROCEDURAL = 2
    const val COS_GENERICHIDE = 3
    /** 그 주소에서 풀린 일반 선택자(#@#), 줄바꿈 구분. 옛 라이브러리는 이 칸이 없다. */
    const val COS_EXCEPTIONS = 4

    // Liste metni ve motor önbelleği Java yığınına girmez: yalnızca dosya
    // yolları geçer, okuma/yazma yerel tarafta yapılır (bkz. lib.rs).
    /** 앞의 [trustedCount]개 경로는 앱이 제공하는 목록: 신뢰 권한 scriptlet을 쓸 수 있다 (명세 10.2). */
    external fun nativeNewFromFiles(paths: Array<String>, trustedCount: Int, extra: String, optimize: Boolean): Long
    external fun nativeFromCacheFile(path: String): Long
    external fun nativeSerializeToFile(handle: Long, path: String): Boolean
    external fun nativeFree(handle: Long)

    /** [method] HTTP yöntemi ("GET", "POST"…); `$method=` kuralları buna bakar. */
    external fun nativeMatch(
        handle: Long,
        url: String,
        sourceUrl: String,
        requestType: String,
        method: String
    ): Int

    /** redirect 리소스 `data:<mime>;base64,…` 또는 null (W14). */
    external fun nativeRedirect(handle: Long, url: String, sourceUrl: String, requestType: String, method: String): String?

    external fun nativeCosmetic(handle: Long, url: String): Array<String>?
    external fun nativeClassIdCss(
        handle: Long,
        classes: Array<String>,
        ids: Array<String>,
        exceptions: Array<String>
    ): Array<String>?

    external fun nativeLoadResources(handle: Long, json: String): Boolean

    /** 리소스 모음(JSON 파일)을 넣는다. 엔진이 공유되기 전(install 전)에만 성공한다. */
    external fun nativeLoadResourcesFile(handle: Long, path: String): Boolean

    /** 문서 시작 통로용: 주소의 scriptlet 글자. http(s)가 아니거나 4096자를 넘으면 빈 글자. */
    external fun nativeScriptlets(handle: Long, url: String): String?

    /** Yerel ayırıcının tuttuğu boş sayfaları sisteme iade eder (`mallopt(M_PURGE)`). */
    external fun nativeReleaseFreeMemory()

    /**
     * Filtre metnindeki saf `||host^` kurallarının sıralı 64 bit özet
     * tablosu (küçük sonlu). Ayrıntı: `rust/adblock-jni/src/hosts.rs`.
     */
    external fun nativeHostsToFile(paths: Array<String>, extra: String, outPath: String): Boolean
}
