# 라이선스 고지

**이 앱(배포되는 APK/AAB 전체)은 GNU General Public License v3.0(GPL-3.0)으로 배포한다.** 전문: [LICENSE](LICENSE).

uBlock Origin의 scriptlet·redirect 리소스(GPL-3.0)를 앱에 넣기 때문이다 (명세 10.2, 13.3, D-21). 대응 소스는 공개 저장소 <https://github.com/cihkill3/qtie_browser>이며 버전마다 태그로 제공한다.

이 앱은 Orbit Browser 2.7(커밋 `af58989`)을 2026년 11월부터 고쳐 만든 것이다. 고친 사람: cihkill (GitHub `cihkill3`).

## 구성 요소별 라이선스

| 구성 요소 | 라이선스 | 비고 |
|---|---|---|
| Orbit Browser 2.7 (Ege Uzun, github.com/egeeuzun/orbit, 커밋 `af58989`) 에서 온 파일과 그 수정본 | MPL-2.0 | 파일별로 MPL-2.0 유지. MPL-2.0 3.3절(Secondary License)에 따라 GPL-3.0 앱에 함께 배포. 전문: [LICENSES/MPL-2.0.txt](LICENSES/MPL-2.0.txt) |
| 이 fork에서 새로 쓴 파일 | MPL-2.0 | 별도 표시가 없으면 MPL-2.0. 앱 전체 배포는 GPL-3.0 |
| brave/adblock-rust (`rust/adblock-jni/vendor/adblock`, 수정본) | MPL-2.0 | |
| brave/adblock-resources (`assets/adblock/resources.json` 일부. 특정 영상 사이트 전용 리소스 7개는 넣지 않는다) | MPL-2.0 | [docs/third-party/scriptlets.md](docs/third-party/scriptlets.md) |
| gorhill/uBlock scriptlet·redirect 리소스 (`assets/adblock/resources.json` 일부) | GPL-3.0 | 같은 문서. 전문: [LICENSES/GPL-3.0.txt](LICENSES/GPL-3.0.txt) |
| 필터 목록 (내려받는 데이터) | 목록별 (uBlock filters·List-KR 등 GPL-3.0, EasyList 계열 GPL-3.0/CC BY-SA 등) | 앱에 넣지 않고 실행 시 내려받는다. 목록별 고지는 필터 설정 화면과 `config/filter-catalog.json` |
| AndroidX, Material Components, Kotlin 표준 라이브러리 | Apache-2.0 | |
| Material Symbols Rounded | Apache-2.0 | `docs/third-party/icons.md` |
| 이 fork의 scriptlet 3개 (`tools/scriptlets/local`, `assets/adblock/resources.json` 일부) | GPL-3.0 | [docs/third-party/scriptlets.md](docs/third-party/scriptlets.md) |
| Rust crate 의존성 (`rust/adblock-jni/Cargo.lock`의 100개, `libadblock_jni.so`에 정적으로 들어간다) | MIT, Apache-2.0, MIT OR Apache-2.0, Unicode-3.0, MPL-2.0, Unlicense OR MIT | 2026-12-07에 crate별 `license` 값을 확인했다. GPL-3.0과 맞지 않는 것은 없다 |
| Bootstrap 5.3.3 (`assets/libcache`) | MIT | Copyright 2011-2024 The Bootstrap Authors |
| jQuery 3.7.1 (`assets/libcache`) | MIT | Copyright OpenJS Foundation and other contributors |
| Lodash 4.17.21 (`assets/libcache`) | MIT | Copyright OpenJS Foundation and other contributors |
| React·React DOM 18.3.1 (`assets/libcache`) | MIT | Copyright (c) Facebook, Inc. and its affiliates |
| Vue 3.4.38 (`assets/libcache`) | MIT | Copyright (c) 2018-present, Yuxi (Evan) You and Vue contributors |
| 앱 아이콘·로고 (`ic_launcher_*`, `ic_app_logo`, `mipmap-*`) | 이 fork의 저작물 | 앱과 함께 GPL-3.0으로 배포한다. "큐티 브라우저 / QTie Browser" 이름은 상표로 쓰는 표시이며 라이선스가 이름 사용을 허락하는 것은 아니다 |

`assets/libcache`의 라이브러리는 "최적화 팩"을 켰을 때 페이지가 요청한 같은 버전의 공개 CDN 파일 대신 기기 안 사본을 주는 데 쓴다. 파일은 배포본 그대로다.
