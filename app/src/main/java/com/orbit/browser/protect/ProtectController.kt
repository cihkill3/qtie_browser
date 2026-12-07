package com.orbit.browser.protect

import android.content.Context
import android.util.Log
import androidx.core.content.ContextCompat
import androidx.webkit.ProxyConfig
import androidx.webkit.ProxyController
import androidx.webkit.WebViewFeature

/**
 * 보호 연결 켜기·끄기와 WebView 프록시 연결 (W16). 꺼져 있으면 프록시를 띄우지 않는다.
 * 사이트별이면 reverse bypass로 목록의 호스트만 프록시를 거친다. 모두 메인 스레드에서 부른다.
 */
object ProtectController {

    data class State(val enabled: Boolean, val allSites: Boolean, val hosts: List<String>, val config: ProtectProxy.Config)

    private var proxy: ProtectProxy? = null
    var state: State? = null; private set
    var lastApply: String = "off"; private set

    val supported: Boolean get() = WebViewFeature.isFeatureSupported(WebViewFeature.PROXY_OVERRIDE)
    val perSiteSupported: Boolean get() = WebViewFeature.isFeatureSupported(WebViewFeature.PROXY_OVERRIDE_REVERSE_BYPASS)

    fun proxyOrNull(): ProtectProxy? = proxy

    /** 이 인증 요청이 우리 프록시의 것이면 사용자·토큰. */
    fun credentialsFor(host: String?, realm: String?): Pair<String, String>? {
        val p = proxy ?: return null
        if (realm != ProtectProxy.REALM) return null
        if (host != null && !host.startsWith("127.0.0.1")) return null
        return p.user to p.token
    }

    /** 설정대로 적용한다 (앱 시작·설정 변경 때). */
    fun applyPrefs(context: Context, prefs: com.orbit.browser.data.Prefs, done: (() -> Unit)? = null) {
        val mode = ProtectProxy.Mode.valueOf(prefs.protectMode)
        val cfg = ProtectProxy.Config(mode, 0, prefs.protectDohEndpoint(), prefs.protectUpstream.takeIf { it.isNotEmpty() })
        apply(context, State(prefs.protectScope != 0, prefs.protectScope == 2, prefs.protectHosts, cfg), done)
    }

    /** 지금 [host]로의 연결이 보호 연결을 거치는가 (주소창 버튼·진행 막대 표시). */
    fun isProtected(host: String): Boolean {
        val s = state ?: return false
        if (!s.enabled || proxy == null || host.isEmpty()) return false
        return s.allSites || ProtectHosts.matches(host, s.hosts)
    }

    /** 보호 연결이 켜져 있는가 (끔이 아닌가). */
    val enabled: Boolean get() = state?.enabled == true && proxy != null

    fun apply(context: Context, s: State, done: (() -> Unit)? = null) {
        state = s
        val wanted = s.enabled && (s.allSites || s.hosts.isNotEmpty()) && supported
        // 사이트별은 reverse bypass가 있어야 한다. 없으면 전체로 적용하지 않고 끈 채로 둔다: 프록시도 띄우지 않는다
        // (W21 H-2: 띄운 채 두어 소켓이 남고, 적용되지 않았는데 켜진 것으로 표시됐다).
        val active = wanted && (s.allSites || perSiteSupported)
        val exec = ContextCompat.getMainExecutor(context)
        if (!active) {
            proxy?.stop(); proxy = null
            val why = if (wanted) "no-reverse-bypass" else "off"
            if (supported) ProxyController.getInstance().clearProxyOverride(exec) { lastApply = why; done?.invoke() }
            else { lastApply = "unsupported"; done?.invoke() }
            return
        }
        val p = proxy ?: ProtectProxy(s.config).also { proxy = it }
        p.config = s.config
        // 소켓 bind는 짧지만 메인 스레드 네트워크 금지 규칙을 피하려고 작업 스레드에서.
        Thread {
            val port = p.start()
            exec.execute {
                // 그 사이 다른 apply가 끼어들었으면(끄기·설정 변경) 이 결과를 적용하지 않는다.
                // 끈 뒤에 늦게 도착한 이 적용이, 이미 멈춘 프록시를 WebView에 다시 걸면 모든 연결이 끊긴다 (W21 H-2).
                if (state !== s || proxy !== p) { done?.invoke(); return@execute }
                val b = ProxyConfig.Builder().addProxyRule("127.0.0.1:$port")
                val perSite = !s.allSites
                if (perSite) {
                    b.setReverseBypassEnabled(true)
                    for (h in ProtectHosts.proxyRules(s.hosts)) b.addBypassRule(h)
                }
                ProxyController.getInstance().setProxyOverride(b.build(), exec) {
                    lastApply = (if (perSite) "sites:" + s.hosts.size else "all") + " port=" + port
                    Log.i(ProtectProxy.TAG, "applied $lastApply")
                    done?.invoke()
                }
            }
        }.start()
    }
}
