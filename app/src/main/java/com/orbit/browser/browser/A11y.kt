package com.orbit.browser.browser

import android.webkit.WebView
import com.orbit.browser.data.Prefs

/** 접근성 설정(글자 크기·최소 글꼴·강제 확대)을 WebView에 적용한다. */
object A11y {

    fun apply(web: WebView, prefs: Prefs) {
        val s = web.settings
        s.textZoom = prefs.textZoom
        s.minimumFontSize = prefs.minFontSize
        s.minimumLogicalFontSize = prefs.minFontSize
        s.setSupportZoom(true)
        s.builtInZoomControls = true
        s.displayZoomControls = false
    }

    private val USER_SCALABLE = Regex("""\s*user-scalable\s*=\s*(no|0)\s*""", RegexOption.IGNORE_CASE)
    private val MAX_SCALE = Regex("""maximum-scale\s*=\s*[^,;\s]+""", RegexOption.IGNORE_CASE)

    /** viewport content에서 확대 금지를 풀어 준다. 나머지 항목은 유지. */
    fun relaxViewport(content: String): String {
        val parts = content.split(',', ';')
            .map { it.trim() }
            .filter { it.isNotEmpty() && !USER_SCALABLE.matches(it) }
            .map { if (MAX_SCALE.matches(it)) "maximum-scale=10" else it }
        return parts.joinToString(", ")
    }

    /** 문서 시작 스크립트. head가 아직 없을 수 있어 DOMContentLoaded와 MutationObserver로 반복 적용. */
    fun forceZoomScript(): String = """
(function(){
  function fix(){
    var m=document.querySelectorAll('meta[name="viewport" i]');
    for(var i=0;i<m.length;i++){
      var c=m[i].getAttribute('content')||'';
      var n=c.split(/[,;]/).map(function(x){return x.trim();}).filter(function(x){
        return x && !/^user-scalable\s*=\s*(no|0)$/i.test(x);
      }).map(function(x){return /^maximum-scale\s*=/i.test(x)?'maximum-scale=10':x;}).join(', ');
      if(n!==c) m[i].setAttribute('content',n);
    }
  }
  try{ fix(); }catch(e){}
  document.addEventListener('DOMContentLoaded',function(){
    try{ fix(); }catch(e){}
    try{
      new MutationObserver(function(){ try{ fix(); }catch(e){} })
        .observe(document.head||document.documentElement,{childList:true,subtree:true,attributes:true,attributeFilter:['content']});
    }catch(e){}
  });
})();
""".trimIndent()
}
