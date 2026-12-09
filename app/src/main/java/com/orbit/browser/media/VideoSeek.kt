package com.orbit.browser.media

import android.net.Uri
import android.util.Log
import android.webkit.WebView
import androidx.webkit.JavaScriptReplyProxy
import androidx.webkit.ScriptHandler
import androidx.webkit.WebMessageCompat
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import com.orbit.browser.data.Prefs
import org.json.JSONObject
import java.util.WeakHashMap

/**
 * 전체화면 영상 위 가로 스와이프로 재생 위치 옮기기(명세 5.14, D-29: 전체화면 전용, 위·아래 컨트롤 띠 제외).
 *
 * 문서 시작 스크립트가 프레임마다 자기 <video> 위의 터치를 본다. 가로 이동이 세로보다 확실히 크고
 * [START_PX] 이상이면 탐색으로 정하고, 끄는 동안 목표 시각을 앱에 알린다(표시는 앱의
 * 네이티브 오버레이 — 영상 요소 자체가 전체화면이면 페이지 안 요소는 보이지 않으므로). 손을 떼면 그
 * 시각으로 옮긴다. 시작점으로 되돌아오면 취소. 이동마다 dx × g(손가락 속도)를 누적한다(마우스 가속과
 * 같은 방식, 곡선은 [SeekCurve]).
 *
 * 탐색 중에는 touchmove/touchend의 기본 동작과 전파를 막아 페이지 스크롤(바 따라가기)·사이트 제스처·
 * 클릭이 같이 일어나지 않게 한다. 화면 가장자리 24dp에서 시작한 터치는 앱의 가장자리 제스처가 먼저
 * 가져가므로 여기까지 오지 않는다.
 */
object VideoSeek {
    private const val TAG = "OrbitSeek"
    internal const val JS_OBJECT = "OrbitSeekUi"
    const val START_PX = 24
    /** 영상 위·아래 컨트롤 띠: 높이 비율과 최소 CSS px(≈dp). */
    const val BAND_RATIO = 0.18
    const val BAND_MIN_PX = 48
    /** 두 손가락 속도 조절 한 단계 CSS px(≈dp). */
    const val RATE_STEP_PX = 40
    private val HOST_RE = Regex("^[a-z0-9.-]+$")
    /** 감도 0/1/2 → 배율. */
    val SENS = floatArrayOf(0.5f, 1f, 2f)

    /** 화면에 표시할 상태. active=false면 숨긴다. */
    data class Ui(val active: Boolean, val delta: Double = 0.0, val target: Double = 0.0, val duration: Double = 0.0,
                  /** 0보다 크면 속도 표시("1.5x"). */ val rate: Double = 0.0,
                  /** 숨길 때 잠깐 남겨 둔다(속도 조절 끝). */ val linger: Boolean = false,
                  /** 빠른 구간(g가 g_max의 절반 초과). */ val fast: Boolean = false,
                  /** 0보다 크면 확대 배율 표시("150%", 5.27). */ val zoom: Double = 0.0)

    /** MainActivity가 오버레이를 그린다. 메인 스레드에서 불린다. */
    @Volatile var ui: ((Ui) -> Unit)? = null

    private class Installed(val source: String, val handler: ScriptHandler)
    private val installed = WeakHashMap<WebView, Installed>()
    private val listening = WeakHashMap<WebView, Boolean>()

    private val supported: Boolean
        get() = WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT) &&
            WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)

    /** 새 WebView와 설정이 바뀐 뒤(onResume)에 부른다. 다음 문서부터 반영된다. */
    fun apply(web: WebView, prefs: Prefs) {
        if (!supported) return
        val want = if (prefs.videoSeek || prefs.videoRateGesture || prefs.videoZoom)
            script(SENS[prefs.videoSeekSens.coerceIn(0, 2)], prefs.videoSeekExclude, prefs.videoSeek, prefs.videoRateGesture, prefs.seekParams, prefs.videoZoom) else ""
        val cur = installed[web]
        if (cur?.source == want) return
        try { cur?.handler?.remove() } catch (_: Throwable) {}
        installed.remove(web)
        if (want.isEmpty()) return
        try {
            if (listening[web] != true) {
                WebViewCompat.addWebMessageListener(web, JS_OBJECT, setOf("*"), object : WebViewCompat.WebMessageListener {
                    override fun onPostMessage(view: WebView, message: WebMessageCompat, sourceOrigin: Uri, isMainFrame: Boolean, replyProxy: JavaScriptReplyProxy) {
                        val u = parse(message.data)
                        if (com.orbit.browser.BuildConfig.DEBUG) Log.d(TAG, "msg ${message.data} -> $u ui=${ui != null}")
                        if (u != null) view.post { ui?.invoke(u) }
                    }
                })
                listening[web] = true
            }
            installed[web] = Installed(want, WebViewCompat.addDocumentStartJavaScript(web, want, setOf("*")))
        } catch (t: Throwable) {
            Log.w(TAG, "영상 탐색 스크립트를 붙이지 못함: ${t.message}")
        }
    }

    /** 페이지가 보낸 값은 숫자만 받아 앱이 글자를 만든다. */
    internal fun parse(data: String?): Ui? = try {
        val o = JSONObject(data ?: return null)
        when (o.optString("t")) {
            "rate" -> o.getDouble("r").takeIf { it in 0.0625..16.0 }?.let { Ui(true, rate = it) }
            "rateEnd" -> Ui(false, linger = true)
            "zoom" -> o.getDouble("z").takeIf { it in 1.0..VideoZoom.MAX + 0.001 }?.let { Ui(true, zoom = it) }
            "zoomEnd" -> Ui(false, linger = true)
            "move" -> {
                val d = o.getDouble("d"); val at = o.getDouble("at"); val dur = o.getDouble("dur")
                if (d.isNaN() || at.isNaN() || dur.isNaN() || dur <= 0) null else Ui(true, d, at, dur, fast = o.optInt("f", 0) == 1)
            }
            else -> Ui(false)
        }
    } catch (_: Throwable) { null }

    /** "+0:37" / "−1:02:05". 0.5초 미만은 취소. */
    fun formatDelta(d: Double): String {
        if (kotlin.math.abs(d) < 0.5) return ""
        return (if (d > 0) "+" else "−") + formatTime(kotlin.math.abs(d))
    }

    /** "1.5x", "0.25x", "2x". */
    fun formatRate(r: Double): String {
        val s = "%.2f".format(java.util.Locale.US, r).trimEnd('0').trimEnd('.')
        return s + "x"
    }

    /** "150%". */
    fun formatZoom(z: Double): String = "%d%%".format(java.util.Locale.US, kotlin.math.round(z * 100).toInt())

    fun formatTime(s: Double): String {
        val t = kotlin.math.round(s).toLong().coerceAtLeast(0)
        val h = t / 3600; val m = (t % 3600) / 60; val sec = t % 60
        return if (h > 0) "%d:%02d:%02d".format(h, m, sec) else "%d:%02d".format(m, sec)
    }

    /** 표시 글자: "+0:37 (12:05 / 45:10)" 꼴(형식은 [format]), 빠른 구간이면 끝에 " »". 취소 구간은 [cancel]. */
    fun seekText(u: Ui, cancel: String, format: (String, String, String) -> String): String {
        val delta = formatDelta(u.delta).ifEmpty { cancel }
        return format(delta, formatTime(u.target), formatTime(u.duration)) + if (u.fast) " »" else ""
    }

    internal fun script(sens: Float, exclude: List<String>, seek: Boolean = true, rate: Boolean = true,
                        params: SeekCurve.Params = SeekCurve.Params(), zoom: Boolean = true): String {
        val p = params.clamped()
        val ex = exclude.map { it.removePrefix("*.") }.filter { HOST_RE.matches(it) }.distinct().joinToString(",") { "\"$it\"" }
        return SCRIPT.replace("%SENS%", sens.toString())
            .replace("%GMIN%", p.gMin.toString()).replace("%V1%", p.v1.toString()).replace("%V2%", p.v2.toString())
            .replace("%GCAP%", p.gMaxCap.toString()).replace("%TAU%", SeekCurve.TAU_MS.toString())
            .replace("%FILL%", SeekCurve.FILL.toString()).replace("%GFLOOR%", SeekCurve.G_MAX_FLOOR.toString())
            .replace("%START%", START_PX.toString()).replace("%EX%", "[$ex]").replace("%OBJ%", JS_OBJECT)
            .replace("%SEEK%", seek.toString()).replace("%RATE%", rate.toString()).replace("%ZOOM%", zoom.toString()).replace("%ZMAX%", VideoZoom.MAX.toString()).replace("%STEP%", RATE_STEP_PX.toString())
            .replace("%BAND%", BAND_RATIO.toString()).replace("%BANDMIN%", BAND_MIN_PX.toString())
    }

    private val SCRIPT = """
(function(){
  if (window.__orbitSeek) return; window.__orbitSeek = 1;
  var SENS = %SENS%, GMIN = %GMIN%, V1 = %V1%, V2 = %V2%, GCAP = %GCAP%, TAU = %TAU%, FILL = %FILL%, GFLOOR = %GFLOOR%, START = %START%, EX = %EX%, SEEK = %SEEK%, RATE = %RATE%, ZOOM = %ZOOM%, ZMAX = %ZMAX%;
  function exHost(h){ h = (h || '').toLowerCase(); for (var i = 0; i < EX.length; i++) { var e = EX[i]; if (h === e || h.slice(-e.length - 1) === '.' + e) return true; } return false; }
  try {
    if (exHost(location.hostname)) return;
    var ao = location.ancestorOrigins;
    if (ao) for (var i = 0; i < ao.length; i++) { try { if (exHost(new URL(ao[i]).hostname)) return; } catch (e) {} }
  } catch (e) {}
  function post(o){ try { %OBJ%.postMessage(JSON.stringify(o)); } catch (e) {} }
  // 전체화면인 영상만(일반 화면에서는 페이지 스크롤·사이트 동작 그대로). 영상 위·아래 띠(컨트롤 자리,
  // 높이 비율 BAND와 최소 BANDMIN px 중 큰 값, 최대 높이의 0.3)에서 시작한 터치는 재생바·버튼 조작이므로 받지 않는다.
  // any: 길이를 모르는 영상(실시간)도 받는다 — 확대(5.27)는 길이와 상관없다.
  function findVideo(x, y, any){
    var fe = document.fullscreenElement || document.webkitFullscreenElement;
    if (!fe) return null;
    var vs = fe.tagName === 'VIDEO' ? [fe] : fe.getElementsByTagName('video');
    for (var i = 0; i < vs.length; i++) {
      var v = vs[i], d = v.duration;
      if (!any && (!(d > 0) || !isFinite(d))) continue;
      var r = v.getBoundingClientRect();
      if (r.width < 80 || r.height < 45) continue;
      var top = Math.max(r.top, 0), bot = Math.min(r.bottom, innerHeight), h = bot - top;
      var band = Math.min(Math.max(h * %BAND%, %BANDMIN%), h * 0.3);
      if (x >= r.left && x <= r.right && y >= top + band && y <= bot - band) return v;
    }
    return null;
  }
  var s = null, r = null;
  // W25-2: 전체화면 영상 위에서 가로로 미는 동안에는 어느 쪽인지 정해지기 전의 움직임도 페이지에 알리지 않는다
  // (hold). 예전에는 탐색으로 정해지기 전 START px 만큼의 움직임이 페이지로 가서, 조금만 밀어도 여는 사이트의
  // 가로 밀기 처리(사이드 메뉴 등)가 같이 일어날 수 있었다. 화면 좌우 끝 EDGE px에서 시작한 터치는 영상 밖이어도
  // 가로로 미는 동안 페이지로 넘기지 않는다(가장자리에서 밀어 여는 사이드 메뉴).
  var hold = false, EDGE = 24;
  function fsHasVideo(){
    var fe = document.fullscreenElement || document.webkitFullscreenElement;
    if (!fe) return false;
    return fe.tagName === 'VIDEO' || fe.getElementsByTagName('video').length > 0;
  }
  function edgeStart(x, y){
    if (!(x <= EDGE || x >= innerWidth - EDGE) || !fsHasVideo()) return false;
    var h = innerHeight, band = Math.min(Math.max(h * %BAND%, %BANDMIN%), h * 0.3);
    return y >= band && y <= h - band;
  }
  // 손가락 속도 v(px/s)별 배율 g(초/px): v1 이하 gMin, v2 이상 gMax, 사이는 smoothstep. SeekCurve.kt와 같은 식.
  function gainOf(v, gm){ var t = Math.min(1, Math.max(0, (v - V1) / (V2 - V1))); return GMIN + t * t * (3 - 2 * t) * (Math.max(GMIN, gm) - GMIN); }
  // ---- 두 손가락 확대·화면 이동 (명세 5.27, W35). 전체화면 영상만, 배율 1 ~ ZMAX. VideoZoom.kt와 같은 식.
  // 방식 둘: 영상 요소 자체가 전체화면이면(브라우저 기본 컨트롤) 그림만 잘라 키우고(object-view-box) 컨트롤은 그대로 둔다.
  // 그 밖(사이트 플레이어의 상자가 전체화면)은 영상 요소를 키워 옮긴다(scale·translate — 사이트의 transform은 건드리지 않는다).
  var zv = null;
  function zScale(v){ var z = v.__orbitZ; return z ? z.s : 1; }
  function zClamp(t, c0, size, view, s){ var half = s * size / 2, lo = Math.min(0, view - c0 - half), hi = Math.max(0, half - c0); return Math.max(lo, Math.min(hi, t)); }
  function zSup(p, val){ try { return !!(window.CSS && CSS.supports && CSS.supports(p, val)); } catch (er) { return false; } }
  function zNew(v){
    var b = v.getBoundingClientRect(), vw = v.videoWidth, vh = v.videoHeight;
    if (!(b.width > 0 && b.height > 0)) return null;
    var fit = ''; try { fit = getComputedStyle(v).objectFit || ''; } catch (er) {}
    var cw = b.width, ch = b.height;
    if (vw > 0 && vh > 0 && fit !== 'fill') {
      var k = fit === 'cover' ? Math.max(b.width / vw, b.height / vh) : fit === 'none' ? 1 : Math.min(b.width / vw, b.height / vh);
      cw = vw * k; ch = vh * k;
    }
    var fe = document.fullscreenElement || document.webkitFullscreenElement;
    var box = fe === v && fit !== 'none' && fit !== 'scale-down' && zSup('object-view-box', 'inset(1px 1px 1px 1px)');
    var mode = box ? 'box' : zSup('scale', '2') && zSup('translate', '1px 1px') ? 'css' : 'tf';
    var props = mode === 'box' ? ['object-view-box'] : mode === 'css' ? ['scale', 'translate'] : ['transform'], prev = {};
    for (var i = 0; i < props.length; i++) prev[props[i]] = [v.style.getPropertyValue(props[i]), v.style.getPropertyPriority(props[i])];
    return { s: 1, tx: 0, ty: 0, fx: 0, fy: 0, mode: mode, prev: prev, cx: b.left + b.width / 2, cy: b.top + b.height / 2, cw: cw, ch: ch,
             W: innerWidth, H: innerHeight, ar: vw > 0 && vh > 0 ? vw / vh : 0 };
  }
  function zReset(v){
    var z = v.__orbitZ; if (!z) return;
    v.__orbitZ = null; if (zv === v) zv = null;
    for (var p in z.prev) { try { if (z.prev[p][0]) v.style.setProperty(p, z.prev[p][0], z.prev[p][1]); else v.style.removeProperty(p); } catch (er) {} }
  }
  function zApply(v, z){
    if (!(z.s > 1.001)) { zReset(v); return; }
    z.tx = zClamp(z.tx, z.cx, z.cw, z.W, z.s); z.ty = zClamp(z.ty, z.cy, z.ch, z.H, z.s);
    v.__orbitZ = z; zv = v;
    try {
      if (z.mode === 'box') {
        var w = z.s * z.cw, h = z.s * z.ch, L = z.cx + z.tx - w / 2, T = z.cy + z.ty - h / 2;
        var il = Math.max(0, -L) / w * 100, ir = Math.max(0, L + w - z.W) / w * 100, it = Math.max(0, -T) / h * 100, ib = Math.max(0, T + h - z.H) / h * 100;
        var pc = String.fromCharCode(37);   // 백분율 기호(이 글 안에 그 글자를 직접 쓰지 않는다: 자리표시와 헷갈린다)
        v.style.setProperty('object-view-box', 'inset(' + it.toFixed(3) + pc + ' ' + ir.toFixed(3) + pc + ' ' + ib.toFixed(3) + pc + ' ' + il.toFixed(3) + pc + ')', 'important');
        return;
      }
      var set = function(){
        if (z.mode === 'css') { v.style.setProperty('scale', String(z.s), 'important'); v.style.setProperty('translate', (z.tx + z.fx) + 'px ' + (z.ty + z.fy) + 'px', 'important'); }
        else v.style.setProperty('transform', 'translate(' + (z.tx + z.fx) + 'px,' + (z.ty + z.fy) + 'px) scale(' + z.s + ')', 'important');
      };
      set();
      // 사이트가 transform으로 영상을 옮겨 둔 경우 키우는 중심이 어긋난다: 실제 자리를 재서 맞춘다.
      var q = v.getBoundingClientRect(), ex = z.cx + z.tx - (q.left + q.width / 2), ey = z.cy + z.ty - (q.top + q.height / 2);
      if (Math.abs(ex) > 0.5 || Math.abs(ey) > 0.5) { z.fx += ex; z.fy += ey; set(); }
    } catch (er) {}
  }
  function zBegin(r, m, mode){
    var z = r.v.__orbitZ || zNew(r.v);
    if (!z) return false;
    r.mode = mode; r.z = z; r.zs = z.s; r.ztx = z.tx; r.zty = z.ty; r.zd = Math.max(1, m.d); r.zx = m.x; r.zy = m.y;
    return true;
  }
  function zMove(r, m){
    var z = r.z;
    if (r.mode === 'zoom') {
      // 확대 중심 = 시작할 때의 두 손가락 가운데: 그 아래 그림 점이 제자리에 있게 옮긴다.
      var s = Math.max(1, Math.min(ZMAX, r.zs * m.d / r.zd)), px = (r.zx - z.cx - r.ztx) / r.zs, py = (r.zy - z.cy - r.zty) / r.zs;
      z.s = s; z.tx = r.zx - z.cx - s * px; z.ty = r.zy - z.cy - s * py;
      zApply(r.v, z); post({ t: 'zoom', z: Math.max(1, z.s) });
    } else {
      z.tx = r.ztx + (m.x - r.zx); z.ty = r.zty + (m.y - r.zy);
      zApply(r.v, z);
    }
  }
  // 전체화면이 끝나거나 화면 크기가 바뀌면(회전) 1배로 되돌린다. 다른 비율의 영상으로 바뀌어도 되돌린다.
  function zCheck(){
    var v = zv; if (!v) return;
    var fe = document.fullscreenElement || document.webkitFullscreenElement, z = v.__orbitZ;
    if (!fe || !(fe === v || fe.contains(v)) || !z || Math.abs(innerWidth - z.W) > 1 || Math.abs(innerHeight - z.H) > 1) { zReset(v); return; }
    if (z.ar && v.videoWidth > 0 && v.videoHeight > 0 && Math.abs(v.videoWidth / v.videoHeight / z.ar - 1) > 0.01) zReset(v);
  }
  if (ZOOM) {
    document.addEventListener('fullscreenchange', zCheck, true); document.addEventListener('webkitfullscreenchange', zCheck, true);
    addEventListener('resize', zCheck, true); document.addEventListener('resize', zCheck, true);
    document.addEventListener('loadedmetadata', zCheck, true);
  }
  // 시험·진단용: 지금 확대 상태.
  window.__orbitZoomInfo = function(){ var v = zv, z = v && v.__orbitZ; return z ? { s: z.s, tx: z.tx, ty: z.ty, mode: z.mode } : { s: 1, tx: 0, ty: 0, mode: '' }; };
  // 두 손가락 위아래 = 재생 속도(명세 5.17, D-32). 위로 빠르게, 아래로 느리게, 한 단계 STEP px. 손을 떼도 유지.
  var GUARD = 1500;
  var STEPS = [0.25, 0.5, 0.75, 1, 1.25, 1.5, 1.75, 2, 2.5, 3], STEP = %STEP%;
  function stop(e){ e.preventDefault(); e.stopPropagation(); if (e.stopImmediatePropagation) e.stopImmediatePropagation(); }
  function mid(e){ var a = e.touches[0], b = e.touches[1]; return { x: (a.clientX + b.clientX) / 2, y: (a.clientY + b.clientY) / 2, d: Math.hypot(a.clientX - b.clientX, a.clientY - b.clientY) }; }
  function nearest(x){ var bi = 0; for (var i = 1; i < STEPS.length; i++) if (Math.abs(STEPS[i] - x) < Math.abs(STEPS[bi] - x)) bi = i; return bi; }
  function setRate(v, x){
    try { v.preservesPitch = true; } catch (er) {}
    v.__orbitRate = x;
    if (!v.__orbitRateL) {
      v.__orbitRateL = 1;
      v.addEventListener('ratechange', function(){
        if (!v.__orbitRate || Math.abs(v.playbackRate - v.__orbitRate) <= 0.01) return;
        // 광고 넘기기 scriptlet(qrbit-ad-skip)이 광고 동안 바꾼 속도는 건드리지 않는다(끝나면 그쪽이 되돌린다).
        if (v.__orbitAd) return;
        // 우리 조작 중이거나 끝난 직후(GUARD ms)에 사이트가 속도를 바꾸면(길게 눌러 2배속 → 떼면 1배) 우리 값으로 되돌린다.
        if (r || Date.now() < (v.__orbitGuard || 0)) { try { v.playbackRate = v.__orbitRate; } catch (er) {} return; }
        // 영상을 새로 불러오면서 속도가 1배로 돌아간 것은 사용자·사이트의 선택이 아니다: 속도 유지(RateKeep)가 다시 맞춘다 (W23).
        if (v.readyState === 0) return;
        // 그 밖(사용자가 사이트 메뉴로 바꾼 경우 등)은 사이트 값을 따르고 표시만 맞춘다.
        v.__orbitRate = v.playbackRate; post({ t: 'rate', r: v.playbackRate }); post({ t: 'rateEnd' });
      });
    }
    // 속도 유지(RateKeep, W23)가 먼저 알아야 이 변경을 사이트의 되돌림으로 보지 않는다.
    try { if (window.__orbitKeepRate) window.__orbitKeepRate(v, x); } catch (er) {}
    try { v.playbackRate = x; } catch (er) {}
  }
  // 두 손가락 속도 조절 중인가 (RateKeep가 본다).
  window.__orbitRateBusy = function(){ return !!r; };
  // 사이트의 길게 누름 타이머 끄기: 첫 손가락은 이미 페이지에 갔으므로, 두 번째 손가락이 닿아 속도 조절로 넘어가는 순간
  // 그 첫 터치를 사이트 쪽에서 취소된 것으로 만든다(touchcancel·pointercancel). 이후 이 터치의 포인터 이벤트도 넘기지 않는다.
  var pd = null, two = false;
  addEventListener('pointerdown', function(e){
    if (e.pointerType !== 'touch') return;
    if (e.isPrimary) { pd = { id: e.pointerId, t: e.target, x: e.clientX, y: e.clientY }; two = false; return; }
    if ((RATE || ZOOM) && pd && findVideo(pd.x, pd.y, ZOOM) && findVideo(e.clientX, e.clientY, ZOOM)) { two = true; stop(e); cancelSite(); }
  }, { capture: true, passive: false });
  // 우리가 만든 취소 이벤트(isTrusted=false)는 사이트로 그대로 보낸다.
  function pstop(e){ if (two && e.isTrusted && e.pointerType === 'touch') stop(e); }
  addEventListener('pointermove', function(e){
    if (hold && !two && e.isTrusted && e.pointerType === 'touch') { e.stopPropagation(); if (e.stopImmediatePropagation) e.stopImmediatePropagation(); return; }
    pstop(e);
  }, { capture: true, passive: false });
  addEventListener('pointerup', function(e){ pstop(e); if (e.isPrimary) { pd = null; } }, { capture: true, passive: false });
  addEventListener('pointercancel', pstop, { capture: true, passive: false });
  var cancelled = false;
  function cancelSite(){
    if (cancelled || !pd) return; cancelled = true; window.__orbitCancel = (window.__orbitCancel || 0) + 1;
    var t = pd.t;
    try { t.dispatchEvent(new PointerEvent('pointercancel', { bubbles: true, composed: true, pointerId: pd.id, pointerType: 'touch', isPrimary: true, clientX: pd.x, clientY: pd.y })); } catch (er) {}
    try { t.dispatchEvent(new TouchEvent('touchcancel', { bubbles: true, composed: true, cancelable: false, touches: [], targetTouches: [], changedTouches: [] })); } catch (er) {}
  }
  addEventListener('touchstart', function(e){
    if (e.touches.length >= 2) {
      if (s && s.on) post({ t: 'end' });
      s = null; hold = false;
      if (!(RATE || ZOOM) || e.touches.length > 2) { if (r) { var q = r; r = null; if (q.on) post({ t: 'rateEnd' }); else if (q.mode === 'zoom' || q.mode === 'pan') post({ t: 'zoomEnd' }); } return; }
      var a = e.touches[0], b = e.touches[1], v = findVideo(a.clientX, a.clientY, ZOOM);
      if (!v || findVideo(b.clientX, b.clientY, ZOOM) !== v) return;
      // 전체화면 영상 위 두 손가락은 페이지(확대·사이트 제스처)로 넘기지 않는다.
      // 길이를 모르는 영상(실시간)은 속도 조절 없이 확대만
      var m = mid(e); r = { v: v, x0: m.x, y0: m.y, d0: m.d, i0: nearest(v.playbackRate), i: -1, on: false, moved: false, t0: Date.now(), mode: null,
                            rateOk: RATE && v.duration > 0 && isFinite(v.duration) };
      stop(e); cancelSite(); return;
    }
    s = null; r = null; cancelled = false; hold = false;
    if (!SEEK || e.touches.length !== 1) return;
    var t = e.touches[0], v1 = findVideo(t.clientX, t.clientY);
    if (!v1 && edgeStart(t.clientX, t.clientY)) {
      // 영상 밖 가장자리: 탐색은 하지 않고 가로로 미는 것만 페이지에서 가린다
      s = { v: null, x0: t.clientX, y0: t.clientY, on: false, blocked: false, sp: 0, lx: t.clientX, lt: performance.now() };
    }
    if (v1) {
      var w1 = Math.max(1, innerWidth), du = v1.duration;
      s = { v: v1, x0: t.clientX, y0: t.clientY, xa: 0, t0: v1.currentTime, dur: du, w: w1, on: false, at: v1.currentTime,
            gm: Math.max(GMIN, Math.min(GCAP, Math.max(GFLOOR, du / (FILL * w1))) * SENS), sp: 0, lx: t.clientX, lt: performance.now(), px: 0, acc: 0, fast: 0 };
    }
  }, { capture: true, passive: false });
  addEventListener('touchmove', function(e){
    if (r) {
      stop(e);
      if (e.touches.length !== 2) return;
      var m = mid(e), dx2 = m.x - r.x0, dy = m.y - r.y0, dd = Math.abs(m.d - r.d0), pan = Math.hypot(dx2, dy);
      if (pan > 8 || dd > 8) r.moved = true;
      // 한 제스처는 처음 정해진 한 가지로만 간다 (5.27): 손가락 사이 거리 변화가 크면 확대,
      // 가운데 점 이동이 크면 1배일 때는 속도(위아래만), 확대 상태에서는 화면 이동.
      if (!r.mode) {
        var zoomed = ZOOM && zScale(r.v) > 1.001;
        if (ZOOM && dd >= START && dd > (zoomed ? pan : Math.abs(dy))) { if (!zBegin(r, m, 'zoom')) return; }
        else if (zoomed) { if (pan < START || pan < dd) return; if (!zBegin(r, m, 'pan')) return; }
        else if (r.rateOk && Math.abs(dy) >= START && Math.abs(dy) > dd) { r.mode = 'rate'; r.on = true; post({ t: 'rate', r: r.v.playbackRate }); }
        else return;
      }
      if (r.mode !== 'rate') { zMove(r, m); return; }
      var k = Math.trunc(-dy / STEP), i = Math.max(0, Math.min(STEPS.length - 1, r.i0 + k));
      if (i !== r.i) { r.i = i; setRate(r.v, STEPS[i]); post({ t: 'rate', r: STEPS[i] }); }
      return;
    }
    if (!s) return;
    if (e.touches.length !== 1) { if (s.on) post({ t: 'end' }); s = null; return; }
    var t = e.touches[0], dx = t.clientX - s.x0, dy1 = t.clientY - s.y0;
    // 순간 속도(EMA): 탐색이 정해지기 전 움직임도 반영해 시작 직후부터 속도를 안다.
    var nw = performance.now(), dtm = nw - s.lt;
    if (dtm > 0) { s.sp += (Math.abs(t.clientX - s.lx) / dtm * 1000 - s.sp) * (1 - Math.exp(-dtm / TAU)); s.lt = nw; }
    s.lx = t.clientX;
    if (!s.on) {
      if (s.blocked) { stop(e); return; }
      if (Math.abs(dy1) >= START && Math.abs(dy1) >= Math.abs(dx)) { s = null; hold = false; return; }
      // 가로로 가는 중이면 스크롤이 먼저 시작되지 않게 막아 두고, 페이지에도 알리지 않는다(W25-2).
      if (Math.abs(dx) >= Math.abs(dy1)) {
        if (e.cancelable) e.preventDefault();
        e.stopPropagation(); if (e.stopImmediatePropagation) e.stopImmediatePropagation();
        hold = true;
      } else hold = false;
      if (Math.abs(dx) < START || Math.abs(dx) < Math.abs(dy1) * 1.5) return;
      if (!s.v) { s.blocked = true; cancelSite(); two = true; stop(e); return; }
      s.on = true; s.xa = s.x0 + (dx > 0 ? START : -START); s.px = s.xa;
      cancelSite();   // 사이트의 길게 누름·탭 처리도 이 터치를 취소된 것으로 본다.
      two = true;     // 이후 이 터치의 포인터 이벤트도 사이트로 넘기지 않는다.
    }
    stop(e);
    // 시작점 근처(START 안)로 돌아오면 0 = 취소. 그 밖에서는 이동량 × g(속도)를 누적(끝에서 넘치지 않게 잘라 되돌리기가 바로 먹게).
    if (Math.abs(t.clientX - s.x0) < START) { s.acc = 0; s.px = s.x0 + (t.clientX >= s.x0 ? START : -START); s.fast = 0; }
    else {
      var g = gainOf(s.sp, s.gm);
      s.acc = Math.max(-s.t0, Math.min(s.dur - s.t0, s.acc + (t.clientX - s.px) * g)); s.px = t.clientX;
      s.fast = g > 0.5 * s.gm ? 1 : 0;
    }
    s.at = s.t0 + s.acc;
    post({ t: 'move', d: s.at - s.t0, at: s.at, dur: s.dur, f: s.fast });
  }, { capture: true, passive: false });
  function endRate(e){
    var q = r; r = null; stop(e);
    if (q.mode === 'zoom' || q.mode === 'pan') { post({ t: 'zoomEnd' }); return; }
    if (!q.rateOk) return;
    q.v.__orbitGuard = Date.now() + GUARD;
    if (q.on) post({ t: 'rateEnd' });
    // 움직이지 않은 짧은 두 손가락 탭 = 1배속으로(확대 배율은 그대로 둔다).
    else if (!q.moved && Date.now() - q.t0 < 500) { setRate(q.v, 1); post({ t: 'rate', r: 1 }); post({ t: 'rateEnd' }); }
  }
  function end(e, apply){
    if (r) { endRate(e); return; }
    if (!s) return;
    var st = s; s = null; hold = false;
    if (st.blocked) { stop(e); return; }
    if (!st.on) return;
    stop(e);
    if (apply && Math.abs(st.at - st.t0) >= 0.5) { try { st.v.currentTime = st.at; } catch (x) {} }
    post({ t: 'end' });
  }
  addEventListener('touchend', function(e){ if (e.isTrusted) end(e, true); }, { capture: true, passive: false });
  addEventListener('touchcancel', function(e){ if (e.isTrusted) end(e, false); }, { capture: true, passive: false });
})();
""".trimIndent()
}
