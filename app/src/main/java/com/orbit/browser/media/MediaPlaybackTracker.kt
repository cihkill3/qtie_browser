package com.orbit.browser.media

import android.net.Uri
import android.util.Log
import android.webkit.WebView
import androidx.webkit.JavaScriptReplyProxy
import androidx.webkit.WebMessageCompat
import androidx.webkit.WebViewCompat
import com.orbit.browser.browser.WebViewFactory
import java.lang.ref.WeakReference

/**
 * 페이지가 실제로 *들리는* 소리를 내며 재생 중인지 지켜본다.
 *
 * 문서(iframe 포함)마다 문서 시작 때 작은 감시 스크립트를 넣는다. 스크립트는 상태가 *바뀔 때만* `1:<프레임>` 또는
 * `0:<프레임>`을 보낸다. 쓰는 곳: 재생 중인 탭을 휴면시키지 않는 것(명세 7.1)과, 재생 중에 화면이 가려졌을 때
 * 전체화면 전환의 짧은 onStop을 구분하는 것(`MainActivity.onStop`).
 *
 * Play판에는 백그라운드 재생·재생 알림이 없다(명세 5.8, D-24, W28). 예전의 재생 유지 서비스와 알림의 "재생" 통로는 지웠다.
 * 프레임이 보낸 응답 통로는 남겨 둔다: 앱 전체가 가려졌을 때 [pauseAll]로 소리를 실제로 멈추는 데 쓴다
 * (`WebView.onPause`만으로는 `<audio>`가 멈추지 않는다 — 에뮬레이터 실측).
 * 감시 스크립트를 지원하지 않는 예전 WebView에서는 "재생 중"을 알 수 없고, 멈출 때는 주 프레임에 스크립트를 직접 보낸다.
 */
object MediaPlaybackTracker {

    private class Entry(
        val ref: WeakReference<WebView>,
        /** 감시 스크립트를 못 쓰는 WebView: 멈춤은 `evaluateJavascript`로 주 프레임에 보낸다. */
        val fallback: Boolean
    ) {
        /** 지금 소리를 내는 프레임: id → 그 프레임으로 가는 응답 통로. */
        val playing = HashMap<String, JavaScriptReplyProxy>()
    }

    private val entries = ArrayList<Entry>()
    private val main = android.os.Handler(android.os.Looper.getMainLooper())

    /** 이 WebView의 어느 프레임이 소리를 내는 중인가 (탭 휴면 제외, 명세 7.1). */
    fun isPlaying(web: WebView): Boolean = synchronized(entries) {
        entries.any { it.ref.get() === web && it.playing.isNotEmpty() }
    }

    /** 어느 WebView든(탭, 웹앱 창) 소리를 내는 중인가. */
    val anyPlaying: Boolean
        get() = synchronized(entries) { entries.any { it.ref.get() != null && it.playing.isNotEmpty() } }

    /** 탐색마다([reset]) 읽는다. 기능 확인은 한 번만 한다. */
    private val supported: Boolean
        get() = WebViewFactory.Features.webMessageListener &&
            WebViewFactory.Features.documentStartScript

    /** 새 WebView에 감시 스크립트와 메시지 통로를 단다. */
    fun attach(web: WebView) {
        if (!supported) {
            synchronized(entries) {
                prune()
                entries.add(Entry(WeakReference(web), fallback = true))
            }
            return
        }
        val entry = Entry(WeakReference(web), fallback = false)
        try {
            WebViewCompat.addWebMessageListener(
                web,
                JS_OBJECT,
                setOf("*"),
                object : WebViewCompat.WebMessageListener {
                    override fun onPostMessage(
                        view: WebView,
                        message: WebMessageCompat,
                        sourceOrigin: Uri,
                        isMainFrame: Boolean,
                        replyProxy: JavaScriptReplyProxy
                    ) {
                        onFrameReport(entry, message.data, replyProxy)
                    }
                }
            )
            WebViewCompat.addDocumentStartJavaScript(web, WATCH_SCRIPT, setOf("*"))
        } catch (t: Throwable) {
            Log.w(TAG, "재생 감시를 달지 못함: ${t.message}", t)
            try {
                WebViewCompat.removeWebMessageListener(web, JS_OBJECT)
            } catch (_: Throwable) {
            }
            return
        }
        synchronized(entries) {
            prune()
            entries.add(entry)
        }
    }

    /** WebView를 없앨 때 부른다. */
    fun detach(web: WebView) {
        if (supported) {
            try {
                WebViewCompat.removeWebMessageListener(web, JS_OBJECT)
            } catch (_: Throwable) {
            }
        }
        synchronized(entries) {
            entries.removeAll { it.ref.get() === web || it.ref.get() == null }
        }
    }

    /**
     * 주 프레임이 새 문서로 넘어갔다: 예전 문서의 프레임은 이제 없다.
     *
     * 프레임이 DOM에서 떨어질 때 `pagehide`가 항상 오지는 않으므로 여기서도 비운다. 아니면 "재생 중"이 남는다.
     */
    fun reset(web: WebView) {
        if (!supported) return
        synchronized(entries) {
            entries.firstOrNull { it.ref.get() === web }?.playing?.clear()
        }
    }

    /**
     * 소리를 내는 모든 프레임의 미디어를 멈춘다 — 앱 전체가 가려졌을 때 (`AppVisibility`, 명세 5.8).
     * 다시 재생하는 통로는 없다: 돌아온 사용자가 직접 재생한다.
     */
    fun pauseAll() {
        val proxies = ArrayList<JavaScriptReplyProxy>()
        val fallbacks = ArrayList<WebView>()
        synchronized(entries) {
            prune()
            for (e in entries) {
                if (e.fallback) {
                    e.ref.get()?.let { fallbacks.add(it) }
                    continue
                }
                proxies.addAll(e.playing.values)
                e.playing.clear()
            }
        }
        for (proxy in proxies) {
            try {
                proxy.postMessage(MSG_PAUSE)
            } catch (_: Throwable) {
            }
        }
        if (fallbacks.isNotEmpty()) main.post {
            for (w in fallbacks) {
                try {
                    w.evaluateJavascript(FALLBACK_PAUSE_JS, null)
                } catch (_: Throwable) {
                }
            }
        }
    }

    private fun onFrameReport(entry: Entry, raw: String?, proxy: JavaScriptReplyProxy) {
        val data = raw ?: return
        val sep = data.indexOf(':')
        if (sep != 1 || data.length < 3) return
        val frame = data.substring(2)
        synchronized(entries) {
            // WebView가 없어졌으면 버린다.
            if (entry.ref.get() == null) return
            when (data[0]) {
                '1' -> entry.playing[frame] = proxy
                '0' -> entry.playing.remove(frame)
            }
        }
    }

    private fun prune() {
        entries.removeAll { it.ref.get() == null }
    }

    private const val TAG = "MediaTracker"
    private const val JS_OBJECT = "OrbitMedia"
    private const val MSG_PAUSE = "pause"

    /** 감시 스크립트가 없는 (예전) WebView의 주 프레임에서 재생 중인 요소를 멈춘다. */
    private const val FALLBACK_PAUSE_JS = """
        (function(){try{var els=document.querySelectorAll('video,audio');
        for(var i=0;i<els.length;i++){var el=els[i];if(!el.paused&&!el.ended){try{el.pause();}catch(e){}}}}catch(e){}})();
    """

    /**
     * 문서 시작 때 모든 프레임에서 도는 감시 스크립트.
     *
     * DOM의 미디어 요소는 문서에서 캡처 단계로 듣는다 — 미디어 이벤트는 위로 올라오지 않지만 캡처 단계는 조상을 지난다.
     * `new Audio(...)`로 만들고 DOM에 넣지 않는 요소(라디오 플레이어 다수)는 이벤트 트리에 보이지 않으므로
     * `play()` 호출을 감싸 따로 지켜본다.
     */
    private const val WATCH_SCRIPT = """
        (function () {
          var api = window.OrbitMedia;
          if (!api || window.__orbitMediaWatch) return;
          window.__orbitMediaWatch = 1;

          var id = Math.random().toString(36).slice(2) + Date.now().toString(36);
          var last = 0;
          var extra = [];

          function audible(el) {
            return !el.paused && !el.ended && !el.muted && el.volume > 0;
          }
          function anyAudible() {
            var els = document.querySelectorAll('video,audio');
            for (var i = 0; i < els.length; i++) { if (audible(els[i])) return true; }
            for (var j = 0; j < extra.length; j++) {
              if (audible(extra[j])) return true;
            }
            return false;
          }
          function send(on) {
            if (on === last) return;
            last = on;
            try { api.postMessage((on ? '1:' : '0:') + id); } catch (e) {}
          }
          function scan() { send(anyAudible() ? 1 : 0); }

          var EVENTS = ['play', 'playing', 'pause', 'ended', 'emptied', 'abort', 'volumechange'];
          for (var i = 0; i < EVENTS.length; i++) {
            document.addEventListener(EVENTS[i], scan, true);
          }

          try {
            var proto = HTMLMediaElement.prototype;
            var play = proto.play;
            proto.play = function () {
              try {
                if (!this.isConnected && extra.indexOf(this) < 0) {
                  if (extra.length > 32) extra.shift();
                  extra.push(this);
                  for (var k = 0; k < EVENTS.length; k++) {
                    this.addEventListener(EVENTS[k], scan, true);
                  }
                }
                setTimeout(scan, 0);
              } catch (e) {}
              return play.apply(this, arguments);
            };
          } catch (e) {}

          window.addEventListener('pagehide', function () { send(0); }, true);
          function pauseOne(el) {
            if (el.paused || el.ended) return;
            try { el.pause(); } catch (e) {}
          }
          api.onmessage = function (ev) {
            if (ev.data !== 'pause') return;
            var els = document.querySelectorAll('video,audio');
            for (var i = 0; i < els.length; i++) { pauseOne(els[i]); }
            for (var j = 0; j < extra.length; j++) { pauseOne(extra[j]); }
            scan();
          };
        })();
    """
}
