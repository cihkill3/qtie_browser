package com.orbit.browser.adblock

import java.util.concurrent.atomic.AtomicReferenceArray

/**
 * Engelleme kararlarının doğrudan eşlemeli (direct-mapped) önbelleği.
 *
 * Bir sayfa aynı adresi çoğu kez birden fazla ister: aynı ölçüm pikseli,
 * aynı yazı tipi, sonsuz kaydırmada tekrar tekrar çağrılan aynı API. Motor
 * sorgusu ucuz olsa da bu tekrarların tamamı ağ iş parçacığında sıraya
 * giriyor ve isteğin başlamasını geciktiriyordu.
 *
 * Kilit yok: her yuva tek bir referans olarak atomik yazılıp okunur. En kötü
 * durumda iki iş parçacığı aynı yuvayı çakıştırır ve biri ıskalar — sonuç
 * yine motordan hesaplanacağı için yanlış karar üretilmez.
 */
class DecisionCache(capacityPow2: Int = 512) {

    private val mask = capacityPow2 - 1
    private val slots = AtomicReferenceArray<Entry>(capacityPow2)

    private class Entry(
        val url: String,
        val source: String,
        val type: String,
        val method: String,
        val blocked: Boolean,
        val gen: Int,
    )

    /**
     * 엔진 세대 (FIX P2-11, 리뷰 16). [clear]가 올린다. 이전 세대 엔진으로 계산한 판정이 clear 뒤에
     * 늦게 들어와도 [get]이 무시한다.
     */
    @Volatile
    var generation: Int = 0
        private set

    /** @return karar, ya da önbellekte yoksa `null`. */
    fun get(url: String, source: String, type: String, method: String): Boolean? {
        val e = slots.get(index(url, source, type)) ?: return null
        // Yöntem dizine katılmaz: hemen her istek GET, aynı adresin farklı
        // yöntemleri yuvayı paylaşır ve burada ayrışır.
        if (e.method != method) return null
        // Aynı sayfada `source` genellikle aynı String nesnesidir; karşılaştırma
        // referans denetiminde biter.
        if (e.type !== type && e.type != type) return null
        if (e.source !== source && e.source != source) return null
        if (e.url != url) return null
        if (e.gen != generation) return null
        return e.blocked
    }

    /** [gen]: 판정을 계산하기 전에 읽은 [generation]. 그사이 엔진이 바뀌었으면 넣지 않는다. */
    fun put(url: String, source: String, type: String, method: String, blocked: Boolean, gen: Int = generation) {
        if (gen != generation) return
        slots.set(index(url, source, type), Entry(url, source, type, method, blocked, gen))
    }

    /** Motor değiştiğinde veya engelleme kapatılıp açıldığında çağrılır. */
    fun clear() {
        generation++
        for (i in 0..mask) slots.set(i, null)
    }

    private fun index(url: String, source: String, type: String): Int {
        // String.hashCode() ilk çağrıdan sonra nesnede saklanır; burada
        // yeniden hesaplanmaz.
        var h = url.hashCode()
        h = h * 31 + source.hashCode()
        h = h * 31 + type.hashCode()
        h = h xor (h ushr 16)
        return h and mask
    }
}
