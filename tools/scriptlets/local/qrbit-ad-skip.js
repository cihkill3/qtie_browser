/*
 * qrbit-ad-skip — 플레이어가 광고 표시 상태일 때 광고 구간을 빨리 넘긴다 (명세 10.3 D-05 보강, W19).
 * 사이트 전용 값(플레이어 선택자, 광고 상태 class, 건너뛰기 버튼)은 앱이 아니라 필터 목록 규칙의 인자로 받는다.
 *
 *   example.com##+js(qrbit-ad-skip, <플레이어 선택자>, <광고 class 공백 구분>[, <건너뛰기 버튼 선택자>[, <끝으로 옮길 최대 길이 초>]])
 *
 * 광고 상태인 동안: 음소거, 재생 속도 16배, 건너뛰기 버튼 누르기, (4번째 인자 > 0이고 영상 길이가 그 이하면) 끝 직전으로 옮기기.
 * 광고가 끝나면 광고 시작 때의 음소거와 속도로 되돌린다. 광고 중에 페이지나 사용자가 소리를 켰으면(이 scriptlet이
 * 건 음소거가 풀려 있으면) 끝난 뒤에도 켠 채로 둔다 (W20-7). 앱의 두 손가락 속도(D-32) 값이 있으면(video.__orbitRate,
 * 광고 중에 바꾼 것 포함) 그 값으로 되돌린다.
 * 광고 중에는 video.__orbitAd = true로 표시해 앱의 속도 유지 처리(VideoSeek)가 16배를 되돌리지 않게 한다.
 * 신뢰 권한(permission 1): 앱이 제공하는 목록의 규칙만 부를 수 있다 (명세 10.2).
 * 저작: 이 저장소(GPL-3.0). 새로 작성했다.
 */
function qrbitAdSkip(player = '', adClasses = '', skip = '', maxSeek = '') {
    if ( typeof player !== 'string' || player === '' ) { return; }
    const classes = String(adClasses).split(/\s+/).filter(c => c !== '');
    if ( classes.length === 0 ) { return; }
    if ( window.__qrbitAdSkip ) { return; }
    window.__qrbitAdSkip = true;
    const limit = Math.max(0, parseFloat(maxSeek) || 0);
    let saved = null;
    const isAd = p => classes.some(c => p.classList.contains(c));
    const restore = ( ) => {
        const s = saved; saved = null;
        try { s.v.muted = s.muted; } catch(ex) { }
        const r = s.v.__orbitRate;
        try { s.v.playbackRate = typeof r === 'number' && r > 0 ? r : s.rate; } catch(ex) { }
        setTimeout(( ) => { s.v.__orbitAd = false; }, 500);
    };
    const tick = ( ) => {
        let p = null, v = null;
        try { p = document.querySelector(player); v = p && p.querySelector('video'); } catch(ex) { return; }
        const ad = p !== null && v !== null && isAd(p);
        if ( saved !== null && (ad === false || saved.v !== v) ) { restore(); }
        if ( ad === false ) { return; }
        if ( saved === null ) { saved = { v, muted: v.muted, rate: v.playbackRate }; }
        v.__orbitAd = true;
        if ( v.muted === false ) {
            if ( saved.ours ) { saved.muted = false; }
            v.muted = true;
        }
        saved.ours = true;
        if ( v.playbackRate !== 16 ) { try { v.playbackRate = 16; } catch(ex) { } }
        const d = v.duration;
        if ( limit > 0 && isFinite(d) && d > 0 && d <= limit && v.currentTime < d - 0.3 ) {
            try { v.currentTime = d - 0.1; } catch(ex) { }
        }
        if ( skip !== '' ) {
            let b = null;
            try { b = p.querySelector(skip) || document.querySelector(skip); } catch(ex) { }
            if ( b !== null ) { b.click(); }
        }
    };
    setInterval(tick, 100);
}
