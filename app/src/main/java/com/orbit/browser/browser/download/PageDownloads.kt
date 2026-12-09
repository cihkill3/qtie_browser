package com.orbit.browser.browser.download

import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.util.Base64
import android.util.Log
import android.webkit.WebView
import androidx.webkit.JavaScriptReplyProxy
import androidx.webkit.ScriptHandler
import androidx.webkit.WebMessageCompat
import androidx.webkit.WebViewCompat
import com.orbit.browser.BuildConfig
import com.orbit.browser.R
import com.orbit.browser.browser.DownloadPolicy
import com.orbit.browser.browser.WebViewFactory
import org.json.JSONArray
import org.json.JSONObject
import java.security.SecureRandom

/**
 * 주소만으로는 다시 요청할 수 없는 다운로드를 페이지 안에서 받아 넘기는 통로 (W20-1).
 *
 * WebView는 다운로드가 시작되면 주소만 알려 준다(onDownloadStart). 그래서
 * - blob: 주소(스크립트가 만든 파일, 인증된 fetch 결과)는 페이지 밖에서 읽을 수 없고,
 * - POST 폼의 응답은 본문 없이 GET으로 다시 요청하면 원래 페이지가 온다.
 * 모든 문서(iframe 포함)에 넣는 작은 시작 스크립트가 (1) createObjectURL로 만든 Blob을 잠깐 기억하고
 * (2) 마지막으로 보낸 POST 폼의 값을 기억한다. 앱이 요청하면 그 프레임이 내용을 조각내어 보낸다.
 * POST는 같은 값으로 한 번 더 보내 받는다(쿠키·Referer·프록시·TLS가 페이지와 같다).
 *
 * 통로 규칙: 이름은 프로세스마다 무작위. 페이지가 보내는 것은 이름 힌트와 내용 조각뿐이고,
 * 앱이 시작한(사용자가 확인한) 전송 id에만 쓴다. 조각마다 답을 받아야 다음을 보낸다(메모리 보호).
 */
class PageDownloads private constructor(private val web: WebView) {

    class Hint(val name: String, val size: Long, val mime: String)
    enum class Kind { BLOB, POST }

    private class Frame(val proxy: JavaScriptReplyProxy, val main: Boolean)

    private val main = Handler(Looper.getMainLooper())
    private val frames = ArrayList<Frame>()
    private val hints = LinkedHashMap<String, Hint>()
    private val transfers = HashMap<String, Transfer>()

    /** blob:/data: 링크를 누를 때 페이지가 알려 준 이름·크기. */
    fun hintFor(url: String): Hint? = hints[hintKey(url)]

    /** 방금 보낸 POST 폼의 값. [hasFiles]면 파일이 들어 있어 값만으로는 다시 만들 수 없다. */
    class FormReply(val entries: List<Pair<String, String>>, val charset: String, val enctype: String, val hasFiles: Boolean)

    /** 폼 값을 기다리는 물음: [left]는 아직 "그런 폼 없음"이라고 답하지 않은 프레임 수. */
    private class FormWaiter(var left: Int, val cb: (FormReply?) -> Unit)
    private val formWaiters = HashMap<String, FormWaiter>()

    /**
     * [url]로 방금 보낸 POST 폼의 값을 페이지에 묻는다 (W20-5: 그 POST를 앱이 대신 한 번만 보내려고).
     * 그 폼을 가진 프레임이 값으로 답한다. 모든 프레임이 "그런 폼 없음"이라고 답하면 바로 null로 답한다
     * (W21 M-1: 답이 없어 묻는 쪽이 매번 제한 시간을 채웠다). 답하지 않는 프레임이 있으면 [cb]는 불리지 않는다. 메인 스레드.
     */
    fun askForm(url: String, cb: (FormReply?) -> Unit) {
        val id = newId()
        val msg = JSONObject().put("t", "form").put("id", id).put("u", url).toString()
        var sent = 0
        val it = frames.iterator()
        while (it.hasNext()) { try { it.next().proxy.postMessage(msg); sent++ } catch (_: Throwable) { it.remove() } }
        if (sent == 0) { cb(null); return }
        formWaiters[id] = FormWaiter(sent, cb)
        main.postDelayed({ formWaiters.remove(id) }, 4000)
    }

    /** 이 WebView의 문서가 통로에 붙어 있는가(문서 시작 스크립트가 돌았는가). */
    val ready: Boolean get() = frames.isNotEmpty()

    /**
     * 페이지에 내용을 보내 달라고 한다. [onDone]은 메인 스레드에서 한 번: 성공이면 (true, 파일명, true),
     * 실패면 (false, 이유 코드, 기록이 이미 만들어졌는가). 받는 동안 기록(목록)에는 "받는 중"으로 보인다.
     */
    fun start(
        context: Context, kind: Kind, url: String, name: String?, mime: String?, host: String, incognito: Boolean,
        onDone: (Boolean, String, Boolean) -> Unit,
    ) {
        if (frames.isEmpty()) { onDone(false, "unsupported", false); return }
        val id = newId()
        val t = Transfer(context.applicationContext, id, kind, url, name, mime, host, incognito, onDone)
        transfers[id] = t
        t.ask(force = false)
        // 내용을 가진 프레임이 바로 답하지 않으면 메인 프레임에 직접 읽어 달라고 한다
        main.postDelayed({ if (!t.begun && !t.finished) t.ask(force = true) }, 1200)
        t.watch()
    }

    private inner class Transfer(
        val context: Context, val id: String, val kind: Kind, val url: String, val name: String?, val mime: String?,
        val host: String, val incognito: Boolean, val onDone: (Boolean, String, Boolean) -> Unit,
    ) {
        var begun = false
        var finished = false
        @Volatile var canceled = false
        private var sink: Downloads.PageSink? = null
        private var lastActivity = android.os.SystemClock.uptimeMillis()
        private var finalName = name.orEmpty()

        fun ask(force: Boolean) {
            val msg = JSONObject().put("t", if (kind == Kind.BLOB) "blob" else "post").put("id", id).put("u", url)
                .put("m", mime.orEmpty()).put("force", force).toString()
            val it = frames.iterator()
            while (it.hasNext()) {
                val f = it.next()
                if (force && !f.main) continue
                try { f.proxy.postMessage(msg) } catch (_: Throwable) { it.remove() }
            }
        }

        fun watch() {
            main.postDelayed({
                if (finished) return@postDelayed
                val idle = android.os.SystemClock.uptimeMillis() - lastActivity
                if (idle > (if (begun) STALL_MS else START_MS)) fail(if (begun) "page_gone" else "timeout") else watch()
            }, 2000)
        }

        fun begin(pageMime: String, size: Long, disposition: String) {
            if (begun || finished) return
            begun = true
            lastActivity = android.os.SystemClock.uptimeMillis()
            val m = mime?.takeIf { it.isNotBlank() } ?: pageMime.takeIf { it.isNotBlank() }
            finalName = name?.takeIf { it.isNotBlank() }
                ?: if (disposition.isNotBlank()) DownloadPolicy.fileName(url, disposition, m, latin1 = true) else DownloadPolicy.cleanName(null, m)
            val n = finalName
            Downloads.io.execute {
                val s = Downloads.openPageSink(context, n, m, size, host, incognito) { canceled = true }
                if (s == null) main.post { fail("file", record = false) } else sink = s
            }
        }

        fun chunk(b64: String, reply: JavaScriptReplyProxy) {
            if (finished) { ack(reply, false); return }
            lastActivity = android.os.SystemClock.uptimeMillis()
            Downloads.io.execute {
                var ok = !canceled
                if (ok) {
                    try { sink?.write(Base64.decode(b64, Base64.DEFAULT)) ?: run { ok = false } } catch (t: Throwable) {
                        Log.w(TAG, "쓰기 실패: ${t.message}"); ok = false
                    }
                }
                main.post {
                    ack(reply, ok)
                    if (!ok) fail(if (canceled) "canceled" else "file")
                }
            }
        }

        private fun ack(reply: JavaScriptReplyProxy, ok: Boolean) {
            try { reply.postMessage(JSONObject().put("t", "ack").put("id", id).put("ok", ok).toString()) } catch (_: Throwable) { }
        }

        fun end() {
            if (finished) return
            finished = true
            transfers.remove(id)
            Downloads.io.execute {
                val s = sink
                if (s == null) { main.post { onDone(false, "file", begun) }; return@execute }
                s.finish()
                val rec = Downloads.store(context).get(s.recordId)
                val ok = rec?.status == DownloadRecord.Status.DONE
                main.post { onDone(ok, if (ok) rec!!.name else (rec?.reason ?: "file"), true) }
            }
        }

        fun fail(reason: String, record: Boolean = true) {
            if (finished) return
            finished = true
            transfers.remove(id)
            if (BuildConfig.DEBUG) Log.i(TAG, "transfer $id failed: $reason begun=$begun")
            Downloads.io.execute {
                if (record) sink?.fail(reason)
                // begin 뒤에는 기록이 있다(파일을 못 만든 경우도 실패 기록이 남는다)
                val recorded = begun
                main.post { onDone(false, reason, recorded) }
            }
        }
    }

    private fun onMessage(data: String, isMainFrame: Boolean, reply: JavaScriptReplyProxy) {
        if (data.length > 2 && data[0] == 'c') {
            val colon = data.indexOf(':')
            if (colon != 1 + ID_LEN) return
            transfers[data.substring(1, colon)]?.chunk(data.substring(colon + 1), reply)
            return
        }
        if (data.length > MAX_JSON) return
        val m = try { JSONObject(data) } catch (_: Exception) { return }
        when (m.optString("t")) {
            "hello" -> {
                // 새 메인 문서: 이전 문서의 프레임은 더 답하지 않는다
                if (isMainFrame) { frames.clear(); hints.clear() }
                frames.add(Frame(reply, isMainFrame))
                if (BuildConfig.DEBUG) Log.i(TAG, "hello main=$isMainFrame frames=${frames.size}")
                while (frames.size > MAX_FRAMES) frames.removeAt(frames.indexOfFirst { !it.main }.coerceAtLeast(0))
            }
            "hint" -> {
                val u = m.optString("u")
                if (BuildConfig.DEBUG) Log.i(TAG, "hint " + u.take(60) + " name=" + m.optString("n"))
                if (u.isEmpty() || u.length > 2048) return
                hints[u] = Hint(m.optString("n").take(300), m.optLong("s", -1), m.optString("m").take(120))
                while (hints.size > 8) hints.remove(hints.keys.first())
            }
            // download 속성이 붙은 http 링크를 눌렀다: 그 주소로 가는 요청은 앱이 먼저 받는다 (W20-5)
            "dl" -> DownloadIntercept.expect(m.optString("u"))
            // 막아 둔 파일의 자리 표시를 눌렀다 (W32). 받는 쪽이 사용자가 방금 눌렀는지, 막아 둔 주소인지 확인한다
            "openfile" -> m.optString("u").takeIf { it.isNotEmpty() && it.length <= 2048 }?.let { u -> onOpenFile?.invoke(u) }
            "formdata" -> formWaiters[m.optString("id")]?.let { w ->
                if (m.optInt("none") == 1) {
                    if (--w.left <= 0) { formWaiters.remove(m.optString("id")); w.cb(null) }
                    return
                }
                formWaiters.remove(m.optString("id"))
                val cb = w.cb
                val arr = m.optJSONArray("e") ?: JSONArray()
                val entries = ArrayList<Pair<String, String>>(arr.length())
                for (i in 0 until arr.length()) {
                    val p = arr.optJSONArray(i) ?: continue
                    entries.add(p.optString(0) to p.optString(1))
                }
                cb(FormReply(entries, m.optString("cs"), m.optString("enc"), m.optBoolean("f")))
            }
            "enc" -> {
                val id = m.optString("id")
                if (transfers[id] == null) return
                val arr = m.optJSONArray("e") ?: JSONArray()
                val entries = ArrayList<Pair<String, String>>(arr.length())
                for (i in 0 until arr.length()) {
                    val p = arr.optJSONArray(i) ?: continue
                    entries.add(p.optString(0) to p.optString(1))
                }
                val body = FormEncoder.encode(entries, m.optString("cs"))
                try { reply.postMessage(JSONObject().put("t", "body").put("id", id).put("b", body).toString()) } catch (_: Throwable) { }
            }
            "begin" -> transfers[m.optString("id")]?.begin(m.optString("m"), m.optLong("s", -1), m.optString("cd"))
            "end" -> transfers[m.optString("id")]?.end()
            "err" -> transfers[m.optString("id")]?.let { t ->
                // 내용이 없는 프레임의 답("모른다")으로 전송을 끝내지 않는다: 강제 요청에 대한 답만 온다
                t.fail(m.optString("r").take(40).ifEmpty { "unknown" })
            }
        }
    }

    private fun newId(): String {
        val abc = "abcdefghijklmnopqrstuvwxyz0123456789"
        val r = SecureRandom()
        return (1..ID_LEN).map { abc[r.nextInt(abc.length)] }.joinToString("")
    }

    companion object {
        private const val TAG = "OrbitDl"
        private const val ID_LEN = 10
        private const val MAX_JSON = 4 * 1024 * 1024
        private const val MAX_FRAMES = 48
        private const val START_MS = 20_000L
        private const val STALL_MS = 30_000L

        /** 앱을 시작할 때마다 바뀌는 통로 이름. */
        val name: String by lazy {
            val abc = "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ"
            val r = SecureRandom()
            "_" + (1..14).map { abc[r.nextInt(abc.length)] }.joinToString("")
        }

        val supported: Boolean
            get() = WebViewFactory.Features.documentStartScript && WebViewFactory.Features.webMessageListener

        /** data: 주소는 길어서 길이와 끝부분으로 가린다(스크립트의 key()와 같은 규칙). */
        fun hintKey(url: String): String =
            if (url.startsWith("data:")) "data:" + url.length + ":" + url.takeLast(24) else url

        fun attach(web: WebView): PageDownloads? {
            if (!supported) return null
            (web.getTag(R.id.orbit_page_downloads) as? PageDownloads)?.let { return it }
            val pd = PageDownloads(web)
            return try {
                WebViewCompat.addWebMessageListener(web, name, setOf("*"), object : WebViewCompat.WebMessageListener {
                    override fun onPostMessage(
                        view: WebView, message: WebMessageCompat, sourceOrigin: Uri, isMainFrame: Boolean, replyProxy: JavaScriptReplyProxy,
                    ) {
                        val d = message.data ?: return
                        try { pd.onMessage(d, isMainFrame, replyProxy) } catch (t: Throwable) { Log.w(TAG, "통로 오류: ${t.message}") }
                    }
                })
                pd.handler = WebViewCompat.addDocumentStartJavaScript(web, SCRIPT.replace("%NAME%", name), setOf("*"))
                web.setTag(R.id.orbit_page_downloads, pd)
                pd
            } catch (t: Throwable) {
                Log.w(TAG, "다운로드 통로를 넣지 못함: ${t.message}")
                null
            }
        }

        fun of(web: WebView): PageDownloads? = web.getTag(R.id.orbit_page_downloads) as? PageDownloads

        fun detach(web: WebView) {
            val pd = of(web) ?: return
            try { pd.handler?.remove() } catch (_: Throwable) { }
            try { WebViewCompat.removeWebMessageListener(web, name) } catch (_: Throwable) { }
            web.setTag(R.id.orbit_page_downloads, null)
        }

        private val SCRIPT = """
(function(){
  var w=window,ch;try{ch=w['%NAME%'];}catch(e){}
  if(!ch||!ch.postMessage)return;
  var blobs=new Map(),held=new Map(),form=null,acks={},bodies={};
  function post(o){try{ch.postMessage(JSON.stringify(o));}catch(e){}}
  function strip(u){var i=u.indexOf('#');return i<0?u:u.slice(0,i);}
  var U=w.URL,co=U&&U.createObjectURL;
  if(co)U.createObjectURL=function(o){
    var u=co.apply(this,arguments);
    try{if(w.Blob&&o instanceof Blob){
      blobs.set(u,{b:o,t:Date.now()});
      var now=Date.now(),sum=0;
      blobs.forEach(function(v,k){if(now-v.t>90000)blobs.delete(k);else sum+=v.b.size;});
      while(blobs.size>24||(sum>67108864&&blobs.size>1)){var k=blobs.keys().next().value;sum-=blobs.get(k).b.size;blobs.delete(k);}
    }}catch(e){}
    return u;};
  function key(h){return h.slice(0,5)==='data:'?'data:'+h.length+':'+h.slice(-24):h;}
  function note(a){try{
    if(!a||a.tagName!=='A'||!a.hasAttribute('download'))return;
    var h=String(a.href||''),p=h.slice(0,5);
    if(p==='http:'||p==='https'){post({t:'dl',u:strip(h)});return;}
    if(p!=='blob:'&&p!=='data:')return;
    var e=blobs.get(h);
    if(e){held.set(h,e.b);if(held.size>6)held.delete(held.keys().next().value);}
    post({t:'hint',u:key(h),n:String(a.download||''),s:e?e.b.size:-1,m:e?String(e.b.type||''):''});
  }catch(x){}}
  var AP=w.HTMLAnchorElement&&HTMLAnchorElement.prototype;
  if(AP){
    var c0=AP.click;AP.click=function(){note(this);return c0.apply(this,arguments);};
    var d0=AP.dispatchEvent;AP.dispatchEvent=function(ev){try{if(ev&&ev.type==='click')note(this);}catch(x){}return d0.apply(this,arguments);};
  }
  function near(ev){try{var t=ev.target;t=t&&t.closest?t.closest('a[download]'):null;if(t)note(t);}catch(x){}}
  document.addEventListener('click',near,true);
  // 누르기 시작할 때 미리 알린다: 클릭 뒤에 알리면 요청이 먼저 나가 앱이 놓친다 (W20-5)
  document.addEventListener('pointerdown',near,true);
  document.addEventListener('touchstart',near,true);
  function grab(f,sub){try{
    if(!f||f.tagName!=='FORM')return;
    var me=String(f.getAttribute('method')||'get').toLowerCase();
    if(sub&&sub.getAttribute&&sub.getAttribute('formmethod'))me=String(sub.getAttribute('formmethod')).toLowerCase();
    if(me!=='post')return;
    var fd;try{fd=sub?new FormData(f,sub):new FormData(f);}catch(x){fd=new FormData(f);if(sub&&sub.name)fd.append(sub.name,sub.value||'');}
    var ent=[],files=false;
    fd.forEach(function(v,k){if(typeof v==='string')ent.push([k,v]);else files=true;});
    var act=(sub&&sub.getAttribute&&sub.getAttribute('formaction'))||f.getAttribute('action')||'';
    form={u:strip(act?new URL(act,document.baseURI).href:location.href),e:ent,fd:files?fd:null,
          enc:String(f.getAttribute('enctype')||'').toLowerCase(),cs:String(document.characterSet||'UTF-8'),t:Date.now()};
  }catch(x){}}
  document.addEventListener('submit',function(ev){var f=ev.target,s=ev.submitter||null;setTimeout(function(){grab(f,s);},0);},true);
  var FP=w.HTMLFormElement&&HTMLFormElement.prototype;
  if(FP){var s0=FP.submit;FP.submit=function(){grab(this,null);return s0.apply(this,arguments);};}
  function b64(u){var s='',i=0,n=u.length;for(;i<n;i+=32768)s+=String.fromCharCode.apply(null,u.subarray(i,Math.min(n,i+32768)));return btoa(s);}
  function ack(id){return new Promise(function(r){acks[id]=r;});}
  async function pump(id,src){
    var rd=(src.body?src.body:src.stream()).getReader(),buf=[],len=0,CH=393216;
    async function flush(){
      if(!len)return true;
      var u=new Uint8Array(len),o=0;for(var i=0;i<buf.length;i++){u.set(buf[i],o);o+=buf[i].length;}
      buf=[];len=0;
      var p=ack(id);ch.postMessage('c'+id+':'+b64(u));return await p;
    }
    for(;;){
      var r=await rd.read();if(r.done)break;
      var v=r.value,off=0;
      while(off<v.length){
        var take=Math.min(v.length-off,CH-len);buf.push(v.subarray(off,off+take));len+=take;off+=take;
        if(len>=CH&&!(await flush())){try{rd.cancel();}catch(x){}return false;}
      }
    }
    return await flush();
  }
  async function sendBlob(m){
    var b=held.get(m.u)||(blobs.get(m.u)||{}).b;
    try{
      if(!b){if(!m.force)return;b=await (await fetch(m.u)).blob();}
      post({t:'begin',id:m.id,m:String(b.type||''),s:b.size,cd:''});
      if(await pump(m.id,b))post({t:'end',id:m.id});
    }catch(x){post({t:'err',id:m.id,r:b?'page_gone':'gone'});}
  }
  async function sendPost(m){
    if(!form||form.u!==strip(m.u)||Date.now()-form.t>900000){if(m.force)post({t:'err',id:m.id,r:'noform'});return;}
    try{
      var body,hd={};
      if(form.fd||form.enc==='multipart/form-data'){
        body=form.fd;if(!body){body=new FormData();form.e.forEach(function(p){body.append(p[0],p[1]);});}
      }else{
        var p=new Promise(function(r){bodies[m.id]=r;});
        post({t:'enc',id:m.id,cs:form.cs,e:form.e});
        body=await p;hd['Content-Type']='application/x-www-form-urlencoded';
      }
      var resp=await fetch(m.u,{method:'POST',body:body,headers:hd,credentials:'include'});
      var ct=String(resp.headers.get('content-type')||'');
      if(!resp.ok){post({t:'err',id:m.id,r:'http_'+resp.status});return;}
      if(/^text\/html|^application\/xhtml/i.test(ct)&&!/html/i.test(String(m.m||''))){post({t:'err',id:m.id,r:'not_file'});return;}
      post({t:'begin',id:m.id,m:ct,s:+(resp.headers.get('content-length')||-1),cd:String(resp.headers.get('content-disposition')||'')});
      if(await pump(m.id,resp))post({t:'end',id:m.id});
    }catch(x){post({t:'err',id:m.id,r:'cors'});}
  }
  ch.onmessage=function(ev){
    var m;try{m=JSON.parse(ev.data);}catch(x){return;}
    if(m.t==='ack'){var r=acks[m.id];if(r){delete acks[m.id];r(m.ok!==false);}}
    else if(m.t==='body'){var q=bodies[m.id];if(q){delete bodies[m.id];q(m.b);}}
    else if(m.t==='form'){if(form&&form.u===strip(m.u)&&Date.now()-form.t<30000)post({t:'formdata',id:m.id,cs:form.cs,enc:form.enc,e:form.e,f:!!form.fd});else post({t:'formdata',id:m.id,none:1});}
    else if(m.t==='blob')sendBlob(m);
    else if(m.t==='post')sendPost(m);
  };
  post({t:'hello'});
})();
""".trim()
    }

    private var handler: ScriptHandler? = null

    /** 막아 둔 파일의 자리 표시가 눌렸다 (W32). 메인 스레드. */
    var onOpenFile: ((String) -> Unit)? = null
}
