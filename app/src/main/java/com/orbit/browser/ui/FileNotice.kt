package com.orbit.browser.ui

import android.content.Intent
import android.util.Log
import android.view.View
import android.webkit.MimeTypeMap
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.appcompat.app.AlertDialog
import androidx.core.content.FileProvider
import com.orbit.browser.R
import com.orbit.browser.browser.DownloadPolicy
import com.orbit.browser.browser.Tab
import com.orbit.browser.browser.download.AutoDownloads
import com.orbit.browser.browser.download.DownloadIntercept
import com.orbit.browser.browser.download.Downloads
import com.orbit.browser.browser.download.InterceptPolicy
import com.orbit.browser.browser.download.PageDownloads
import com.orbit.browser.util.UrlUtils
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * 막아 둔 파일의 알림 줄과 자리 표시 (W32, 명세 5.10).
 *
 * 사용자가 누르지 않았는데 페이지의 iframe 등이 받으려던 파일([AutoDownloads])은 묻지 않고 막는다. 대신
 * - 주소창 아래 알림 줄: "이 페이지에 PDF N개 — 열기 / 받기". 열기는 앱이 받아 외부 앱으로 넘기고, 받기는 평소의 다운로드 흐름으로 간다.
 * - 막힌 iframe 자리: "PDF 문서 — 눌러서 열기"(이름·크기). 누르면 알림 줄의 열기와 같다.
 */
class FileNotice(private val activity: ComponentActivity, private val bar: View, private val host: Host) {

    interface Host {
        val currentTab: Tab?

        /** 평소의 다운로드 흐름으로 받는다(받기 전에 물어보기 설정을 따른다). */
        fun download(tab: Tab, file: AutoDownloads.Blocked)
    }

    private val text: TextView = bar.findViewById(R.id.file_notice_text)
    private var dialog: AlertDialog? = null

    init {
        bar.findViewById<View>(R.id.file_notice_open).setOnClickListener { pick(open = true) }
        bar.findViewById<View>(R.id.file_notice_get).setOnClickListener { pick(open = false) }
        bar.findViewById<View>(R.id.file_notice_close).setOnClickListener {
            host.currentTab?.let { it.autoDl.dismissed = true; update(it) }
        }
    }

    private fun toast(res: Int) = Toast.makeText(activity, res, Toast.LENGTH_SHORT).show()

    /** 지금 탭에 맞게 줄을 보이거나 숨긴다. */
    fun update(tab: Tab?) {
        val list = if (tab == null || tab.isHome || tab.autoDl.dismissed) emptyList() else tab.autoDl.blocked
        if (list.isEmpty()) {
            if (bar.visibility != View.GONE) bar.visibility = View.GONE
            return
        }
        text.text = activity.getString(if (list.all { it.isPdf }) R.string.file_notice_pdf else R.string.file_notice_files, list.size)
        if (bar.visibility != View.VISIBLE) bar.visibility = View.VISIBLE
    }

    /** 페이지가 사용자 동작 없이 받으려던 파일을 막았다. */
    fun onBlocked(tab: Tab, file: AutoDownloads.Blocked): Boolean {
        val added = tab.autoDl.add(file)
        Log.i(TAG, "auto-blocked " + (if (added) "new " else "dup ") + file.name + " mime=" + file.mime + " size=" + file.size + " " + file.url.take(80))
        place(tab)
        if (tab === host.currentTab) update(tab)
        return true
    }

    /** 막힌 iframe 자리에 표시를 넣는다. 페이지가 프레임을 늦게 붙이는 경우가 있어 조금 뒤에 한 번 더 한다. */
    fun place(tab: Tab) {
        val web = tab.webView ?: return
        val list = tab.autoDl.blocked
        if (list.isEmpty() || !PageDownloads.supported) return
        val js = script(list, tab.autoDl.autoFrameUrls(android.os.SystemClock.elapsedRealtime()))
        web.evaluateJavascript(js, null)
        web.postDelayed({ if (tab.webView === web && tab.autoDl.blocked.isNotEmpty()) web.evaluateJavascript(js, null) }, 700)
    }

    /** 자리 표시가 눌렸다는 페이지의 알림. 사용자가 방금 화면을 눌렀고 막아 둔 주소일 때만 연다(페이지가 스스로 부르지 못하게). */
    fun onTapped(tab: Tab, url: String) {
        if (tab !== host.currentTab) return
        if (!tab.autoDl.tappedWithin(android.os.SystemClock.elapsedRealtime(), 2_000)) return
        val f = tab.autoDl.find(url) ?: return
        open(tab, f)
    }

    private fun label(f: AutoDownloads.Blocked): String =
        if (f.size > 0) f.name + " (" + android.text.format.Formatter.formatShortFileSize(activity, f.size) + ")" else f.name

    private fun pick(open: Boolean) {
        val tab = host.currentTab ?: return
        val list = tab.autoDl.blocked
        val act = { f: AutoDownloads.Blocked -> if (open) open(tab, f) else host.download(tab, f) }
        when (list.size) {
            0 -> update(tab)
            1 -> act(list[0])
            else -> {
                try { dialog?.dismiss() } catch (_: Throwable) { }
                dialog = AlertDialog.Builder(activity)
                    .setTitle(if (open) R.string.file_notice_pick_open else R.string.file_notice_pick_get)
                    .setItems(list.map { label(it) }.toTypedArray()) { _, i -> list.getOrNull(i)?.let(act) }
                    .setNegativeButton(android.R.string.cancel, null)
                    .show()
            }
        }
    }

    fun close() {
        try { dialog?.takeIf { it.isShowing }?.dismiss() } catch (_: Throwable) { }
        dialog = null
    }

    /**
     * 열기: 앱이 탭의 쿠키로 파일을 받아 캐시(cache/capture, 다음 실행 때 지운다)에 두고 외부 앱에 넘긴다.
     * 다운로드 목록에는 남지 않는다.
     */
    fun open(tab: Tab, f: AutoDownloads.Blocked) {
        toast(R.string.file_notice_opening)
        val referer = tab.pageUrl.takeIf { UrlUtils.isHttp(it) }
        val ua = f.userAgent ?: tab.webView?.settings?.userAgentString
        Downloads.io.execute {
            var out: File? = null
            var mime: String? = null
            var why = "http"
            try {
                val r = DownloadIntercept.get(activity, tab, f.url, referer, ua)
                if (r != null) try {
                    val ct = InterceptPolicy.mimeOf(r.header("Content-Type"))
                    if (DownloadPolicy.looksLikeErrorPage(f.name, f.mime, ct)) why = "page"
                    else {
                        val dir = File(File(activity.cacheDir, "capture"), "v" + System.currentTimeMillis().toString(36)).apply { mkdirs() }
                        val target = File(dir, f.name)
                        var total = 0L
                        r.body.use { input ->
                            target.outputStream().use { o ->
                                val buf = ByteArray(64 * 1024)
                                while (true) {
                                    val n = input.read(buf)
                                    if (n < 0) break
                                    total += n
                                    if (total > MAX_OPEN) throw java.io.IOException("too large")
                                    o.write(buf, 0, n)
                                }
                            }
                        }
                        out = target
                        mime = f.mime?.substringBefore(';')?.trim()?.lowercase()?.takeIf { it.isNotEmpty() && it != "application/octet-stream" }
                            ?: ct.takeIf { it.isNotEmpty() && it != "application/octet-stream" }
                            ?: MimeTypeMap.getSingleton().getMimeTypeFromExtension(DownloadPolicy.extensionOf(f.name))
                    }
                } finally { r.close() }
            } catch (t: Throwable) {
                why = t.javaClass.simpleName
                try { out?.delete() } catch (_: Throwable) { }
                out = null
            }
            val file = out
            activity.runOnUiThread {
                if (activity.isFinishing || activity.isDestroyed) return@runOnUiThread
                if (file == null) {
                    Log.i(TAG, "blocked-open fail " + why + " " + f.name)
                    toast(R.string.file_notice_open_failed)
                    return@runOnUiThread
                }
                val uri = try { FileProvider.getUriForFile(activity, activity.packageName + ".capture", file) } catch (_: Throwable) { null }
                val ok = uri != null && try {
                    activity.startActivity(
                        Intent(Intent.ACTION_VIEW).setDataAndType(uri, mime ?: "*/*").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    ); true
                } catch (_: Exception) { false }
                Log.i(TAG, "blocked-open " + (if (ok) "ok " else "noapp ") + file.name + " bytes=" + file.length() + " mime=" + mime)
                if (!ok) toast(R.string.dl_no_app)
            }
        }
    }

    /** 검증용. */
    fun debugState(tab: Tab?): JSONObject {
        val list = tab?.autoDl?.blocked.orEmpty()
        return JSONObject().put("vis", bar.visibility == View.VISIBLE).put("text", text.text?.toString().orEmpty())
            .put("n", list.size).put("names", JSONArray().also { a -> list.forEach { a.put(it.name + "|" + it.size + "|" + (it.mime ?: "")) } })
    }

    private fun script(list: List<AutoDownloads.Blocked>, candidates: List<String>): String {
        val items = JSONArray()
        for (f in list) items.put(JSONObject().put("u", f.url).put("n", f.name).put("s", f.size).put("p", f.isPdf))
        val labels = JSONObject().put("pdf", activity.getString(R.string.file_ph_pdf)).put("file", activity.getString(R.string.file_ph_file))
        return SCRIPT.replace("%ITEMS%", items.toString()).replace("%CANDS%", JSONArray(candidates).toString())
            .replace("%NAME%", JSONObject.quote(PageDownloads.name)).replace("%LABELS%", labels.toString())
    }

    companion object {
        private const val TAG = "OrbitDl"
        private const val MAX_OPEN = 512L * 1024 * 1024

        /**
         * 다운로드로 끝난 iframe은 처음의 빈 문서(about:blank)로 남는다. 그 안에 표시를 그린다(바깥 배치를 건드리지 않는다).
         * 안을 건드릴 수 없는 프레임(sandbox 등)은 같은 크기의 상자를 앞에 두고 프레임을 숨긴다.
         * 주소가 같은 프레임을 찾는다. 리다이렉트로 주소가 달라진 것은, 남은 파일과 빈 후보 프레임이 하나씩일 때만 짝짓는다.
         */
        private val SCRIPT = """
(function(items, cands, chName, L){
  var ch; try { ch = window[chName]; } catch (e) {}
  function strip(u){ var i = u.indexOf('#'); return i < 0 ? u : u.slice(0, i); }
  function size(n){ if (!(n > 0)) return ''; if (n < 1024) return n + ' B'; if (n < 1048576) return Math.round(n / 1024) + ' KB'; return (n / 1048576).toFixed(1) + ' MB'; }
  function tap(u){ return function(ev){
    try { ev.preventDefault(); ev.stopPropagation(); } catch (e) {}
    try { if (ch) ch.postMessage(JSON.stringify({t: 'openfile', u: u})); } catch (e) {}
  }; }
  function box(doc, it){
    var d = doc.createElement('div');
    d.setAttribute('data-qt-file', '1');
    d.setAttribute('role', 'button');
    d.style.cssText = 'box-sizing:border-box;width:100%;height:100%;min-height:64px;display:flex;flex-direction:column;align-items:center;' +
      'justify-content:center;gap:6px;padding:12px;background:#f1f3f4;color:#202124;border:1px solid #dadce0;border-radius:8px;' +
      'font:14px/1.4 sans-serif;text-align:center;cursor:pointer;overflow:hidden';
    var a = doc.createElement('div'); a.textContent = it.p ? L.pdf : L.file; a.style.cssText = 'font-weight:600';
    d.appendChild(a);
    var sub = [it.n, size(it.s)].filter(Boolean).join(' · ');
    if (sub) { var b = doc.createElement('div'); b.textContent = sub; b.style.cssText = 'font-size:12px;color:#5f6368;word-break:break-all'; d.appendChild(b); }
    d.addEventListener('click', tap(it.u), true);
    return d;
  }
  function blank(f){
    try {
      var d = f.contentDocument;
      if (!d || !d.body || String(d.location.href) !== 'about:blank') return null;
      if (d.body.children.length && !d.querySelector('[data-qt-file]')) return null;
      return d;
    } catch (e) { return null; }
  }
  var placed = 0;
  function place(f, it){
    if (f.__qtFile) return;
    var d = blank(f);
    if (d) {
      if (!d.querySelector('[data-qt-file]')) {
        d.documentElement.style.height = '100%';
        d.body.style.cssText = 'margin:0;height:100%';
        d.body.appendChild(box(d, it));
      }
    } else {
      var r = f.getBoundingClientRect();
      if (r.width < 40 || r.height < 30 || !f.parentNode) return;
      var w = box(f.ownerDocument, it);
      w.style.width = r.width + 'px'; w.style.height = r.height + 'px';
      f.parentNode.insertBefore(w, f);
      f.style.display = 'none';
    }
    f.__qtFile = it.u; placed++;
  }
  var used = {}, loose = [];
  function visit(doc, depth){
    var fs; try { fs = doc.querySelectorAll('iframe,frame'); } catch (e) { return; }
    for (var i = 0; i < fs.length; i++) {
      var f = fs[i], src = ''; try { src = strip(String(f.src || '')); } catch (e) {}
      var it = null;
      for (var j = 0; j < items.length; j++) if (strip(items[j].u) === src) { it = items[j]; break; }
      if (it) { used[it.u] = 1; place(f, it); continue; }
      if (f.__qtFile) { used[f.__qtFile] = 1; continue; }
      if (cands.indexOf(src) >= 0 && blank(f)) { loose.push(f); continue; }
      try { var d = f.contentDocument; if (d && depth < 3 && String(d.location.href) !== 'about:blank') visit(d, depth + 1); } catch (e) {}
    }
  }
  visit(document, 0);
  var rest = items.filter(function(it){ return !used[it.u]; });
  if (rest.length === 1 && loose.length === 1) place(loose[0], rest[0]);
  return placed;
})(%ITEMS%, %CANDS%, %NAME%, %LABELS%);
""".trim()
    }
}
