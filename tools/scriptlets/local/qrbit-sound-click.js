/*
 * qrbit-sound-click — 소리 있는 재생이 허용될 때만, 페이지가 띄운 "소리 켜기" 버튼을 한 번 눌러 준다 (명세 5.18, W20-7).
 * 사이트 전용 값(버튼 선택자)은 앱이 아니라 필터 목록 규칙의 인자로 받는다.
 *
 *   example.com##+js(qrbit-sound-click, <버튼 선택자>[, <기다릴 최대 시간 초. 기본 0 = 제한 없음>])
 *
 * 새로 연 페이지를 소리 없이 재생하면서 "눌러서 소리 켜기" 버튼을 띄우는 사이트에서 쓴다.
 * 브라우저가 소리 있는 재생을 허용하지 않는 상태에서 스크립트로 소리를 켜면 재생이 멈춘다. 그래서 버튼이 보이면
 * 먼저 소리 크기 0인 짧은 무음 오디오를 재생해 보고(허용되지 않으면 play()가 거부된다), 허용될 때만 누른다.
 * 문서마다 한 번만 판정한다. 보이지 않는 탭에서는 누르지 않는다.
 * 신뢰 권한(permission 1): 앱이 제공하는 목록의 규칙만 부를 수 있다 (명세 10.2).
 * 저작: 이 저장소(GPL-3.0). 새로 작성했다.
 */
function qrbitSoundClick(selector = '', seconds = '') {
    if ( typeof selector !== 'string' || selector === '' ) { return; }
    if ( window.__qrbitSoundClick ) { return; }
    window.__qrbitSoundClick = true;
    const limit = Math.max(0, parseFloat(seconds) || 0) * 1000;
    const t0 = Date.now();
    let waiting = true;
    let timer = 0;
    const stop = ( ) => { waiting = false; clearInterval(timer); };
    const find = ( ) => {
        let b = null;
        try { b = document.querySelector(selector); } catch(ex) { return undefined; }
        return b !== null && b.getClientRects().length !== 0 ? b : null;
    };
    const tick = ( ) => {
        if ( waiting === false ) { return; }
        if ( limit > 0 && Date.now() - t0 > limit ) { stop(); return; }
        if ( document.visibilityState !== 'visible' ) { return; }
        const b = find();
        if ( b === undefined ) { stop(); return; }
        if ( b === null ) { return; }
        stop();
        try {
            const a = new Audio('data:audio/wav;base64,UklGRrQBAABXQVZFZm10IBAAAAABAAEAQB8AAEAfAAABAAgAZGF0YZABAACAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICA');
            a.volume = 0;
            const p = a.play();
            if ( p === undefined || typeof p.then !== 'function' ) { return; }
            p.then(( ) => {
                try { a.pause(); } catch(ex) { }
                const c = find();
                if ( c ) { c.click(); }
            }, ( ) => { });
        } catch(ex) { }
    };
    timer = setInterval(tick, 250);
}
