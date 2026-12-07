# scriptlet·redirect 리소스 고지

`app/src/main/assets/adblock/resources.json`은 `tools/scriptlets/build.mjs --ubo`로 만든다. 버전 해시 `4887a7ac19c8e4bb`, 항목 228개.

| 출처 | 고정 | 라이선스 | 항목 |
|---|---|---|---|
| [brave/adblock-resources](https://github.com/brave/adblock-resources) `dist/resources.json` | `c5d44edb831e78260cc1c2c1ca71bfd30f195857` | MPL-2.0 | 24 |
| 이 저장소 `tools/scriptlets/local` (qrbit-ad-skip.js, qrbit-rate-sync.js, qrbit-sound-click.js) | — | GPL-3.0 | 3 |
| [gorhill/uBlock](https://github.com/gorhill/uBlock) `src/js/resources`, `src/web_accessible_resources` | `1.77.4` | GPL-3.0 | 201 |

uBlock Origin의 scriptlet을 포함하므로 앱은 GPL-3.0으로 배포한다 (명세 13.3).

`requiresTrust` scriptlet은 `permission = 1`로 표시하고, 엔진은 앱이 제공하는 목록에만 이 권한을 준다 (명세 10.2 신뢰 등급).
