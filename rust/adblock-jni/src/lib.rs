//! Brave'in `adblock` motoru için ince bir JNI köprüsü.
//!
//! Motorun kendisi uBlock Origin filtre sözdizimini (ağ kuralları, kozmetik
//! filtreler, scriptlet ve redirect kaynakları) uygular. Buradaki kod yalnızca
//! Kotlin tarafına güvenli bir yüzey açar ve JNI sınır geçişlerini en aza
//! indirmek için CSS'i Rust tarafında birleştirir.

pub mod hosts;

use std::collections::HashSet;
use std::sync::Arc;

use adblock::lists::{FilterSet, ParseOptions};
use adblock::request::Request;
use adblock::resources::PermissionMask;
use adblock::Engine;

use jni::objects::{JClass, JObjectArray, JString};
use jni::sys::{jboolean, jint, jlong, jobjectArray, jstring, JNI_FALSE, JNI_TRUE};
use jni::JNIEnv;

/// `check_network_request` sonucunun bit maskesi (Kotlin tarafıyla ortak).
const R_MATCHED: jint = 1;
const R_EXCEPTION: jint = 1 << 1;
const R_IMPORTANT: jint = 1 << 2;
const R_REDIRECT: jint = 1 << 3;

/// Tek bir CSS bloğuna sığdırılacak azami seçici sayısı. Uzun seçici
/// listeleri zayıf cihazlarda stil çözümlemesini yavaşlattığı için bölünür.
const CSS_CHUNK: usize = 250;

/// 신뢰 권한 비트 (명세 10.2). `tools/scriptlets/build.mjs`의 `TRUSTED`와 같아야 한다.
/// 앱이 제공하는 목록만 이 권한으로 파싱한다. 사용자가 추가한 목록·직접 쓴 규칙은 권한 없음.
const TRUSTED_PERMISSION: u8 = 1;

/// scriptlet 조회 통로의 입력 길이 상한. 넘으면 아무것도 돌려주지 않는다.
const MAX_SCRIPTLET_URL: usize = 4096;

struct Handle {
    engine: Arc<Engine>,
}

/// Motor birden çok Java iş parçacığından aynı anda sorgulanıyor. Bu bağ,
/// `single-thread` özelliği (varsayılanlarda açık) yanlışlıkla gelirse
/// derlemeyi durdurur.
const _: fn() = || {
    fn assert_send_sync<T: Send + Sync>() {}
    assert_send_sync::<Engine>();
};

#[inline]
fn as_handle<'a>(ptr: jlong) -> Option<&'a Handle> {
    if ptr == 0 {
        None
    } else {
        unsafe { Some(&*(ptr as *const Handle)) }
    }
}

fn into_ptr(h: Handle) -> jlong {
    Box::into_raw(Box::new(h)) as jlong
}

fn jstr(env: &mut JNIEnv, s: &JString) -> String {
    env.get_string(s).map(|v| v.into()).unwrap_or_default()
}

/// Seçicileri `a,b,c{display:none!important}` bloklarına böler.
fn selectors_to_css(selectors: &HashSet<String>) -> String {
    if selectors.is_empty() {
        return String::new();
    }
    let mut out = String::with_capacity(selectors.len() * 24);
    for chunk in selectors
        .iter()
        .collect::<Vec<_>>()
        .chunks(CSS_CHUNK)
    {
        let mut first = true;
        for s in chunk {
            if !first {
                out.push(',');
            }
            out.push_str(s);
            first = false;
        }
        out.push_str("{display:none!important}");
    }
    out
}

fn string_array<'l>(env: &mut JNIEnv<'l>, items: &[String]) -> jobjectArray {
    let class = match env.find_class("java/lang/String") {
        Ok(c) => c,
        Err(_) => return std::ptr::null_mut(),
    };
    let empty = match env.new_string("") {
        Ok(s) => s,
        Err(_) => return std::ptr::null_mut(),
    };
    let arr: JObjectArray = match env.new_object_array(items.len() as i32, class, &empty) {
        Ok(a) => a,
        Err(_) => return std::ptr::null_mut(),
    };
    for (i, s) in items.iter().enumerate() {
        if let Ok(js) = env.new_string(s) {
            let _ = env.set_object_array_element(&arr, i as i32, js);
        }
    }
    arr.into_raw()
}

// ---------------------------------------------------------------- yaşam döngüsü
//
// Liste metni ve motor önbelleği Java yığınına hiç girmez: Kotlin yalnızca
// dosya yollarını verir, okuma ve yazma burada yapılır. Eskiden 8 MB'lık
// liste metni `readText` kopyaları, büyüyen bir `StringBuilder` ve
// `toString()` ile Java yığınında birkaç kez çoğalıyor (SM-G530FZ'de derleme
// sırasında Java yığını 6 → 68 MB), ardından JNI sınırında bir kez daha
// kopyalanıyordu; 12 MB'lık `engine.bin` de her soğuk açılışta önce Java
// `byte[]`'ına okunuyordu.

/// Java `String[]` dosya yollarını okur.
fn paths_of(env: &mut JNIEnv, paths: &JObjectArray) -> Vec<String> {
    let len = env.get_array_length(paths).unwrap_or(0);
    let mut out = Vec::with_capacity(len as usize);
    for i in 0..len {
        if let Ok(obj) = env.get_object_array_element(paths, i) {
            let js = JString::from(obj);
            out.push(jstr(env, &js));
        }
    }
    out
}

/// Dosyayı metin olarak okur. Geçersiz UTF-8 (bozuk liste) Kotlin'in
/// `readText`'i gibi yerine koyma karakteriyle okunur; geçerliyse kopya yok.
fn read_text(path: &str) -> Option<String> {
    let bytes = std::fs::read(path).ok()?;
    Some(match String::from_utf8(bytes) {
        Ok(s) => s,
        Err(e) => String::from_utf8_lossy(e.as_bytes()).into_owned(),
    })
}

/// Önce geçici dosyaya yazıp yerine taşır: yazma yarıda kesilirse eski
/// dosya bozulmaz. Yerine taşıma (yeni dosya düğümü) eşlenmiş eski önbelleği
/// kullanan motorun altındaki baytları da değiştirmez.
fn write_atomic(path: &str, parts: &[&[u8]]) -> bool {
    use std::io::Write;
    let tmp = format!("{path}.tmp");
    let written = std::fs::File::create(&tmp)
        .and_then(|mut f| {
            for p in parts {
                f.write_all(p)?;
            }
            f.sync_data()
        })
        .is_ok();
    written && std::fs::rename(&tmp, path).is_ok()
}

/// `engine.bin` başındaki dolgu. adblock'un başlığı 29 bayt; 3 bayt dolguyla
/// FlatBuffer verisi dosyanın 32. baytında, yani sayfa hizalı eşlemede 8
/// bayt hizalı bir adreste başlar ve kopyalanmadan kullanılabilir.
const CACHE_PAD: [u8; 3] = [0; 3];

/// Eşlenmiş önbellek dosyası; motor yaşadığı sürece eşleme açık kalır.
struct MappedCache {
    map: memmap2::Mmap,
}

impl AsRef<[u8]> for MappedCache {
    fn as_ref(&self) -> &[u8] {
        &self.map[CACHE_PAD.len()..]
    }
}

extern "C" {
    fn madvise(addr: *mut std::ffi::c_void, len: usize, advice: i32) -> i32;
}
const MADV_RANDOM: i32 = 1;
const MADV_DONTNEED: i32 = 4;

/// Listelerden yeni bir motor derler. Her liste ayrı eklenir; dosyalar tek
/// bir metinde birleştirilmez, bellekte aynı anda yalnızca bir listenin
/// metni durur.
#[no_mangle]
pub extern "system" fn Java_com_orbit_browser_adblock_NativeAdblock_nativeNewFromFiles(
    mut env: JNIEnv,
    _class: JClass,
    paths: JObjectArray,
    trusted_count: jint,
    extra: JString,
    optimize: jboolean,
) -> jlong {
    let paths = paths_of(&mut env, &paths);
    let extra = jstr(&mut env, &extra);
    let mut set = FilterSet::new(false);
    let trusted = ParseOptions {
        permissions: PermissionMask::from_bits(TRUSTED_PERMISSION),
        ..ParseOptions::default()
    };
    for (i, p) in paths.iter().enumerate() {
        if let Some(text) = read_text(p) {
            // 0.13'ten beri metin sahiplenilir; ayrı bir kopya oluşmaz.
            // 앞의 trusted_count개는 앱이 제공하는 목록이다 (신뢰 등급, 명세 10.2).
            let opts = if (i as jint) < trusted_count { trusted.clone() } else { ParseOptions::default() };
            set.add_filter_list(text, opts);
        }
    }
    if !extra.is_empty() {
        set.add_filter_list(extra, ParseOptions::default());
    }
    let engine = if optimize == JNI_TRUE {
        Engine::new_with_filter_set(set)
    } else {
        Engine::new_with_filter_set_no_optimize(set)
    };
    into_ptr(Handle {
        engine: Arc::new(engine),
    })
}

/// Önceden derlenmiş (serileştirilmiş) motoru dosyadan yükler. Soğuk
/// açılışta listeleri yeniden ayrıştırmaktan çok daha hızlıdır.
#[no_mangle]
pub extern "system" fn Java_com_orbit_browser_adblock_NativeAdblock_nativeFromCacheFile(
    mut env: JNIEnv,
    _class: JClass,
    path: JString,
) -> jlong {
    let path = jstr(&mut env, &path);
    let map = match std::fs::File::open(&path).and_then(|f| unsafe { memmap2::Mmap::map(&f) }) {
        Ok(m) => m,
        Err(_) => return 0,
    };
    if map.len() <= CACHE_PAD.len() || map[..CACHE_PAD.len()] != CACHE_PAD {
        return 0;
    }
    let (addr, len) = (map.as_ptr() as *mut std::ffi::c_void, map.len());
    unsafe {
        // Eşleştirme rastgele erişir: komşu sayfaların önden okunması
        // gereksiz yere bellek doldurur.
        madvise(addr, len, MADV_RANDOM);
    }
    let mut engine = Engine::default();
    match engine.deserialize_external(Box::new(MappedCache { map })) {
        Ok(in_place) => {
            if in_place {
                // Sağlama özeti dosyanın tamamını okuyup her sayfayı belleğe
                // getirdi. Sayfalar temiz ve dosya yedekli: bırakılır, yalnızca
                // eşleştirmenin dokunduğu kısım yeniden yüklenir.
                unsafe {
                    madvise(addr, len, MADV_DONTNEED);
                }
            }
            into_ptr(Handle {
                engine: Arc::new(engine),
            })
        }
        Err(_) => 0,
    }
}

/// Motoru serileştirip doğrudan dosyaya yazar.
#[no_mangle]
pub extern "system" fn Java_com_orbit_browser_adblock_NativeAdblock_nativeSerializeToFile(
    mut env: JNIEnv,
    _class: JClass,
    ptr: jlong,
    path: JString,
) -> jboolean {
    let h = match as_handle(ptr) {
        Some(h) => h,
        None => return JNI_FALSE,
    };
    let path = jstr(&mut env, &path);
    if write_atomic(&path, &[&CACHE_PAD, &h.engine.serialize()]) {
        JNI_TRUE
    } else {
        JNI_FALSE
    }
}

/// Listelerden saf `||host^` kurallarının hızlı yol tablosunu üretip
/// dosyaya yazar. İstisnalar listeler arası değerlendirildiği için
/// (bkz. [`hosts::build`]) metin burada tek parça birleştirilir; bu kopya
/// yalnızca yerel bellekte ve kısa ömürlü.
#[no_mangle]
pub extern "system" fn Java_com_orbit_browser_adblock_NativeAdblock_nativeHostsToFile(
    mut env: JNIEnv,
    _class: JClass,
    paths: JObjectArray,
    extra: JString,
    out_path: JString,
) -> jboolean {
    let paths = paths_of(&mut env, &paths);
    let extra = jstr(&mut env, &extra);
    let out_path = jstr(&mut env, &out_path);
    let size: u64 = paths
        .iter()
        .filter_map(|p| std::fs::metadata(p).ok())
        .map(|m| m.len() + 1)
        .sum();
    let mut text = String::with_capacity(size as usize + extra.len() + 1);
    for p in &paths {
        if let Some(t) = read_text(p) {
            text.push_str(&t);
            text.push('\n');
        }
    }
    text.push_str(&extra);
    let table = hosts::build(&text);
    drop(text);
    if write_atomic(&out_path, &[&hosts::to_bytes(&table)]) {
        JNI_TRUE
    } else {
        JNI_FALSE
    }
}

#[no_mangle]
pub extern "system" fn Java_com_orbit_browser_adblock_NativeAdblock_nativeFree(
    _env: JNIEnv,
    _class: JClass,
    ptr: jlong,
) {
    if ptr != 0 {
        unsafe {
            drop(Box::from_raw(ptr as *mut Handle));
        }
    }
}

extern "C" {
    fn mallopt(param: i32, value: i32) -> i32;
}

/// bionic `malloc.h`: önbellekler dahil boş sayfaların tamamı (API 34+) ve
/// yalnızca boş sayfalar (API 28+).
const M_PURGE_ALL: i32 = -104;
const M_PURGE: i32 = -101;

/// Ayırıcının elinde tuttuğu boş sayfaları sisteme geri verir.
///
/// Motor derlemesi birkaç yüz MB'lık geçici yapı kurup bırakıyor; scudo
/// bunları kendiliğinden geri vermediği için süreç RSS'i derlemenin
/// tepesinde takılı kalıyordu (ölçüm: 334 MB yığının 266 MB'ı boş). Eski
/// sürümlerde bilinmeyen parametre 0 döner ve hiçbir şey olmaz.
#[no_mangle]
pub extern "system" fn Java_com_orbit_browser_adblock_NativeAdblock_nativeReleaseFreeMemory(
    _env: JNIEnv,
    _class: JClass,
) {
    unsafe {
        if mallopt(M_PURGE_ALL, 0) == 0 {
            mallopt(M_PURGE, 0);
        }
    }
}

// ------------------------------------------------------------------ ağ filtresi

/// `WebViewClient.shouldInterceptRequest` içinden çağrılır; sıcak yoldur.
#[no_mangle]
pub extern "system" fn Java_com_orbit_browser_adblock_NativeAdblock_nativeMatch(
    mut env: JNIEnv,
    _class: JClass,
    ptr: jlong,
    url: JString,
    source_url: JString,
    request_type: JString,
    method: JString,
) -> jint {
    let h = match as_handle(ptr) {
        Some(h) => h,
        None => return 0,
    };
    let url = jstr(&mut env, &url);
    let source = jstr(&mut env, &source_url);
    let rtype = jstr(&mut env, &request_type);
    // Motor yöntemi küçük harfle bekliyor; bilinmeyen yöntemde `$method`
    // kuralları (engelleme de istisna da) hiç eşleşmez.
    let method = jstr(&mut env, &method).to_ascii_lowercase();

    let req = match Request::new(&url, &source, &rtype, &method) {
        Ok(r) => r,
        Err(_) => return 0,
    };
    let res = h.engine.check_network_request(&req);

    let mut flags = 0;
    // 0.13: `matched` alanı kalktı; eşleşen engelleme kuralı `filter`da.
    if res.filter.is_some() {
        flags |= R_MATCHED;
    }
    if res.exception.is_some() {
        flags |= R_EXCEPTION;
    }
    if res.important {
        flags |= R_IMPORTANT;
    }
    if res.redirect.is_some() {
        flags |= R_REDIRECT;
    }
    flags
}

/// redirect 리소스 (W14, 명세 10.2). 막힌 요청을 그냥 끊지 않고 필터가 지정한 대체 리소스
/// (`data:<mime>;base64,<본문>`)를 돌려준다. redirect가 없거나 예외 규칙에 걸리면 null.
/// [nativeMatch]가 R_REDIRECT를 알려 준 요청에만 부른다(차단 요청 중 일부라 비용이 작다).
#[no_mangle]
pub extern "system" fn Java_com_orbit_browser_adblock_NativeAdblock_nativeRedirect(
    mut env: JNIEnv,
    _class: JClass,
    ptr: jlong,
    url: JString,
    source_url: JString,
    request_type: JString,
    method: JString,
) -> jstring {
    let h = match as_handle(ptr) {
        Some(h) => h,
        None => return std::ptr::null_mut(),
    };
    let url = jstr(&mut env, &url);
    let source = jstr(&mut env, &source_url);
    let rtype = jstr(&mut env, &request_type);
    let method = jstr(&mut env, &method).to_ascii_lowercase();
    let req = match Request::new(&url, &source, &rtype, &method) {
        Ok(r) => r,
        Err(_) => return std::ptr::null_mut(),
    };
    let res = h.engine.check_network_request(&req);
    if res.exception.is_some() && !res.important {
        return std::ptr::null_mut();
    }
    match res.redirect {
        Some(data) => env.new_string(data).map(|s| s.into_raw()).unwrap_or(std::ptr::null_mut()),
        None => std::ptr::null_mut(),
    }
}

// -------------------------------------------------------------- kozmetik filtre

/// Sayfa için: [0] hazır CSS, [1] enjekte edilecek scriptlet JS,
/// [2] prosedürel filtreler (JSON), [3] generichide ("1"/"0").
#[no_mangle]
pub extern "system" fn Java_com_orbit_browser_adblock_NativeAdblock_nativeCosmetic(
    mut env: JNIEnv,
    _class: JClass,
    ptr: jlong,
    url: JString,
) -> jobjectArray {
    let h = match as_handle(ptr) {
        Some(h) => h,
        None => return std::ptr::null_mut(),
    };
    let url = jstr(&mut env, &url);
    let res = h.engine.url_cosmetic_resources(&url);

    let css = selectors_to_css(&res.hide_selectors);
    let script = res.injected_script.clone();
    let procedural = serde_json::to_string(&res.procedural_actions).unwrap_or_else(|_| "[]".into());
    let generichide = if res.generichide { "1" } else { "0" };
    // [4] 이 주소에서 풀린 일반 선택자(#@#). class/id 일반 CSS를 물을 때 그대로 돌려줘야 예외가 적용된다 (W21 H-5).
    let mut exc: Vec<String> = res.exceptions.iter().cloned().collect();
    exc.sort();
    let exceptions = exc.join("\n");

    string_array(
        &mut env,
        &[css, script, procedural, generichide.to_string(), exceptions],
    )
}

/// Sayfadaki gerçek `class`/`id` değerlerine göre genel kozmetik seçicileri
/// getirir. uBlock Origin'in yaptığı gibi; on binlerce seçiciyi baştan
/// enjekte etmek yerine yalnızca DOM'da karşılığı olanlar uygulanır —
/// düşük bellekli cihazlarda kritik fark budur.
#[no_mangle]
pub extern "system" fn Java_com_orbit_browser_adblock_NativeAdblock_nativeClassIdCss(
    mut env: JNIEnv,
    _class: JClass,
    ptr: jlong,
    classes: jobjectArray,
    ids: jobjectArray,
    exceptions: jobjectArray,
) -> jobjectArray {
    let h = match as_handle(ptr) {
        Some(h) => h,
        None => return std::ptr::null_mut(),
    };

    let classes = read_string_array(&mut env, classes);
    let ids = read_string_array(&mut env, ids);
    let exceptions: HashSet<String> = read_string_array(&mut env, exceptions).into_iter().collect();

    let selectors = h
        .engine
        .hidden_class_id_selectors(&classes, &ids, &exceptions);

    let set: HashSet<String> = selectors.into_iter().collect();
    string_array(&mut env, &[selectors_to_css(&set)])
}

fn read_string_array(env: &mut JNIEnv, arr: jobjectArray) -> Vec<String> {
    if arr.is_null() {
        return Vec::new();
    }
    let arr = unsafe { JObjectArray::from_raw(arr) };
    let len = env.get_array_length(&arr).unwrap_or(0);
    let mut out = Vec::with_capacity(len as usize);
    for i in 0..len {
        let obj = match env.get_object_array_element(&arr, i) {
            Ok(o) => o,
            Err(_) => continue,
        };
        let s = JString::from(obj);
        let owned: Option<String> = env.get_string(&s).ok().map(|v| v.into());
        // Her öğe bir yerel referans ve yerli çağrı bitene kadar yaşar.
        // Kozmetik betiği tek çağrıda 20.000'e kadar ad gönderebiliyor;
        // Android 7 ve öncesinde tablo 512 girdilik, taşarsa süreç çöker.
        let _ = env.delete_local_ref(s);
        if let Some(v) = owned {
            out.push(v);
        }
    }
    out
}

// ------------------------------------------------------------------- kaynaklar

/// Kaynakları motora yükler. Motor `Arc` arkasında paylaşıldığı için bu
/// yalnızca kurulum anında (henüz başka sorgu yokken) geçerlidir.
fn install_resources(ptr: jlong, resources: Vec<adblock::resources::Resource>) -> jboolean {
    let handle = match unsafe { (ptr as *mut Handle).as_mut() } {
        Some(h) => h,
        None => return JNI_FALSE,
    };
    match Arc::get_mut(&mut handle.engine) {
        Some(engine) => {
            engine.use_resources(resources);
            JNI_TRUE
        }
        None => JNI_FALSE,
    }
}

/// Hazır JSON kaynak paketi yükler.
#[no_mangle]
pub extern "system" fn Java_com_orbit_browser_adblock_NativeAdblock_nativeLoadResources(
    mut env: JNIEnv,
    _class: JClass,
    ptr: jlong,
    json: JString,
) -> jboolean {
    if ptr == 0 {
        return JNI_FALSE;
    }
    let text = jstr(&mut env, &json);
    match serde_json::from_str::<Vec<adblock::resources::Resource>>(&text) {
        Ok(resources) => install_resources(ptr, resources),
        Err(_) => JNI_FALSE,
    }
}

/// 리소스 모음(JSON)을 파일에서 읽어 넣는다. 1 MB 가까운 글자가 Java 힙을 거치지 않는다.
/// 엔진을 만들거나 캐시에서 읽은 직후, 공유되기 전에만 성공한다.
#[no_mangle]
pub extern "system" fn Java_com_orbit_browser_adblock_NativeAdblock_nativeLoadResourcesFile(
    mut env: JNIEnv,
    _class: JClass,
    ptr: jlong,
    path: JString,
) -> jboolean {
    if ptr == 0 {
        return JNI_FALSE;
    }
    let path = jstr(&mut env, &path);
    let text = match read_text(&path) {
        Some(t) => t,
        None => return JNI_FALSE,
    };
    match serde_json::from_str::<Vec<adblock::resources::Resource>>(&text) {
        Ok(resources) => install_resources(ptr, resources),
        Err(_) => JNI_FALSE,
    }
}

/// 문서 시작 동기 통로용 (명세 10.2): 주소 하나를 받아 그 문서에 넣을 scriptlet 글자만 돌려준다.
/// http(s)가 아니거나 너무 길면 빈 글자. 엔진 상태 외의 어떤 것에도 닿지 않는다.
#[no_mangle]
pub extern "system" fn Java_com_orbit_browser_adblock_NativeAdblock_nativeScriptlets(
    mut env: JNIEnv,
    _class: JClass,
    ptr: jlong,
    url: JString,
) -> jstring {
    let script = match as_handle(ptr) {
        Some(h) => {
            let url = jstr(&mut env, &url);
            let ok = url.len() <= MAX_SCRIPTLET_URL
                && (url.starts_with("https://") || url.starts_with("http://"));
            if ok {
                h.engine.url_cosmetic_resources(&url).injected_script
            } else {
                String::new()
            }
        }
        None => String::new(),
    };
    env.new_string(script)
        .map(|s| s.into_raw())
        .unwrap_or(std::ptr::null_mut())
}
