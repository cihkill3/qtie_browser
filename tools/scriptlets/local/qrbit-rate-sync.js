/*
 * qrbit-rate-sync — 앱이 영상 재생 속도를 정했을 때(탭에 기억한 속도를 새 영상에 적용, 두 손가락 속도 조절) 사이트 플레이어가
 * 따로 쥐고 있는 속도 상태도 같은 값으로 맞춘다 (명세 5.19, W23). 맞추지 않으면 재생은 그 속도로 되지만 사이트의 속도 메뉴에는
 * 예전 값이 남는다. 사이트 전용 값(플레이어 선택자, 메서드 이름, 받는 범위)은 앱이 아니라 필터 목록 규칙의 인자로 받는다.
 *
 *   example.com##+js(qrbit-rate-sync, <플레이어 선택자>, <속도를 넣는 메서드>[, <속도를 읽는 메서드>[, <최소>[, <최대>]]])
 *
 * 앱은 속도를 정할 때 영상 요소에 'orbit-rate' 이벤트(detail.rate)를 보낸다. 이 scriptlet은 그 값이 범위 안이면
 * 플레이어의 메서드로 넣는다(읽는 메서드가 있고 이미 같은 값이면 넣지 않는다). 범위 밖 값(플레이어가 받지 않는 속도)은
 * 넣지 않는다: 영상 요소의 속도만 그 값으로 남는다. 플레이어가 아직 없으면 잠깐(5초) 기다린다.
 * 신뢰 권한(permission 1): 앱이 제공하는 목록의 규칙만 부를 수 있다 (명세 10.2).
 * 저작: 이 저장소(GPL-3.0). 새로 작성했다.
 */
function qrbitRateSync(player = '', setter = '', getter = '', min = '', max = '') {
    const name = /^[A-Za-z_$][\w$]*$/;
    if ( typeof player !== 'string' || player === '' ) { return; }
    if ( typeof setter !== 'string' || name.test(setter) === false ) { return; }
    if ( typeof getter !== 'string' || (getter !== '' && name.test(getter) === false) ) { getter = ''; }
    if ( window.__qrbitRateSync ) { return; }
    window.__qrbitRateSync = true;
    const lo = parseFloat(min) > 0 ? parseFloat(min) : 0.0625;
    const hi = parseFloat(max) > 0 ? parseFloat(max) : 16;
    let want = 0;
    let timer = 0;
    let tries = 0;
    const push = ( ) => {
        let p = null;
        try { p = document.querySelector(player); } catch(ex) { return true; }
        if ( p === null || typeof p[setter] !== 'function' ) { return false; }
        try {
            if ( getter !== '' && typeof p[getter] === 'function' && Math.abs(p[getter]() - want) <= 0.01 ) { return true; }
            p[setter](want);
        } catch(ex) { }
        return true;
    };
    document.addEventListener('orbit-rate', ev => {
        const r = ev && ev.detail && ev.detail.rate;
        if ( typeof r !== 'number' || !(r >= lo && r <= hi) ) { return; }
        want = r;
        tries = 0;
        clearInterval(timer);
        if ( push() ) { return; }
        timer = setInterval(( ) => { if ( push() || ++tries >= 20 ) { clearInterval(timer); } }, 250);
    }, true);
}
