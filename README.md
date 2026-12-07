# 큐티 브라우저 (QTie Browser)

Android System WebView 기반의 가벼운 Android 브라우저입니다. [Orbit Browser 2.7](https://github.com/egeeuzun/orbit)(MPL-2.0)을 바탕으로 만들었고, Brave `adblock-rust` 엔진과 uBlock Origin scriptlet으로 광고를 막습니다.

> 이 문서는 지금 앱에 있는 기능만 적습니다. 원본 Orbit에서 뺀 기능(페이지 번역, 주소창 위치 선택, 저장소 권한, 터키어 UI 등)과 Android 5~9 지원은 들어 있지 않습니다.

- 소스 코드: <https://github.com/cihkill3/qtie_browser>
- 문의·오류 신고: <https://github.com/cihkill3/qtie-browser/issues> (공개 게시판이니 개인정보를 적지 마세요)
- 개인정보 처리방침: <https://cihkill3.github.io/qtie-browser/privacy/> · [English](https://cihkill3.github.io/qtie-browser/privacy/en/)
- 개발자: cihkill

## 지원 환경
- Android 10 이상 (minSdk 29)
- arm64-v8a, x86_64 (네이티브 라이브러리는 16KB 페이지 정렬)
- 시크릿 탭은 WebView 다중 프로필을 지원하는 WebView(대략 123 이상)에서만 열립니다. 저장소 분리를 보장할 수 없으면 시크릿 탭을 열지 않습니다.

## 주요 기능
- **광고 차단:** 요청 차단(빠른 호스트 표 + 전체 엔진), 요소 숨김(iframe 포함), 문서 시작 scriptlet, 사이트 예외, 필터 목록 카탈로그·사용자 목록·사용자 규칙, 자동 갱신(실패 시 이전 세대 유지).
- **화면:** 탭 줄, 위쪽 주소창(북마크 추가·목록 버튼), 손가락을 따라 움직이는 상단·하단 바, 구성 가능한 하단바(메인/서브 줄), 크기 4단계, 큰 터치 영역, 위쪽 찾기 바, 당겨서 새로고침.
- **로컬 페이지:** 저장한 항목 격자(3~6열, 끌어서 정렬), 자주 가는 사이트(구분 표시), 웹 다크 모드를 따르는 어두운 화면.
- **제스처:** 주소창·하단바 가로 밀기로 탭 전환, 파이 컨트롤, 화면 가장자리 그리기 제스처.
- **기록·북마크:** 탭별 최근 20개 기록 창과 재시작 뒤 복원(POST 항목은 다시 묻기), 북마크 폴더(끌어서 폴더로 옮기기), 방문 기록(날짜·시간).
- **백업:** JSON 백업·복원(범주 선택, 실패 시 되돌림), TF 브라우저/Mod 백업 가져오기.
- **기타:** 웹 다크 모드, 글자 크기·최소 글꼴·강제 확대, 재생 중인 탭은 휴면 제외, 웹앱 창, 다운로드 확인, 한국어·영어 UI.

## 빌드
필요한 것: JDK 21, Android SDK(`local.properties`의 `sdk.dir`), 네이티브 라이브러리를 소스로 다시 만들려면 Rust와 `cargo-ndk`(없으면 저장소의 `.so`를 씁니다).

```sh
./gradlew :app:assembleDebug
```

네이티브 빌드 입력은 `rust/adblock-jni`의 `src`, `Cargo.toml`, `Cargo.lock`, `vendor/`(수정한 adblock-rust 소스)입니다.

release 서명은 저장소 최상위의 `keystore.properties`(틀: `keystore.properties.example`) 또는 환경 변수 `RELEASE_STORE_FILE` / `RELEASE_STORE_PASSWORD` / `RELEASE_KEY_ALIAS` / `RELEASE_KEY_PASSWORD`로 넣습니다. 둘 다 없으면 서명하지 않은 산출물이 나옵니다. 키와 비밀번호는 저장소에 넣지 않습니다.

scriptlet·redirect 리소스(`app/src/main/assets/adblock/resources.json`)는 `tools/scriptlets/build.mjs --ubo`로 다시 만듭니다(`docs/third-party/scriptlets.md`).

## 검사
```sh
./gradlew :app:testDebugUnitTest :app:lintDebug
```
- Rust 빠른 호스트 표 시험: `rustc --edition 2021 --test rust/adblock-jni/src/hosts.rs`.

## 문서
- 구성 요소 라이선스: `NOTICE.md`, 아이콘 고지: `docs/third-party/icons.md`, scriptlet 고지: `docs/third-party/scriptlets.md`
- adblock-rust에 넣은 수정: `docs/engine-patches.md`
- 개인정보 처리방침 원문: `docs/release/privacy-policy.ko.md`, `docs/release/privacy-policy.en.md`
- Orbit Browser의 변경 기록(2.7까지): `CHANGES.md`

공개 저장소에는 앱을 빌드하는 데 필요한 소스와 위 문서만 있습니다. 개발 과정의 계획서·검증 도구·스토어 등록 자료는 들어 있지 않습니다.

## 📜 Licenses & Open Source

This fork (QTie Browser, modified from Orbit Browser 2.7 since November 2026 by cihkill) is distributed as a whole under the **GNU General Public License v3.0 (GPL-3.0)** because it bundles uBlock Origin scriptlets (GPL-3.0). Files from Orbit Browser and their modifications remain under the **Mozilla Public License 2.0 (MPL 2.0)**. See `NOTICE.md`.

### Open Source Libraries & Components:
- **Orbit Browser:** Mozilla Public License 2.0 (MPL 2.0)
- **Brave adblock-rust Engine:** Mozilla Public License 2.0 (MPL 2.0) — Native C++/Rust adblock JNI engine by Brave Software.
- **uBlock Origin scriptlets & redirect resources (bundled):** GNU General Public License v3.0 (GPLv3) — gorhill/uBlock 1.77.4.
- **uBlock Origin Filter Lists:** GNU General Public License v3.0 (GPLv3) — Community filter lists by Raymond Hill (gorhill) & contributors.
- **AndroidX & Jetpack Libraries:** Apache License 2.0 — Core-KTX, AppCompat, RecyclerView, WebKit, Lifecycle.
- **Google Material Components:** Apache License 2.0 — Material Design 3 UI components & BottomSheet dialogs.
- **Kotlin Standard Library:** Apache License 2.0 — Language runtime & tools by JetBrains.
- **Material Symbols Rounded:** Apache License 2.0 — UI icons.
- **Bootstrap, jQuery, Lodash, React, Vue (bundled copies in `assets/libcache`):** MIT License.
- **Rust crates linked into `libadblock_jni.so`:** MIT / Apache-2.0 / Unicode-3.0 / MPL-2.0 (see `rust/adblock-jni/Cargo.lock`).

---
