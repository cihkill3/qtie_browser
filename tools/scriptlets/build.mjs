// scriptlet·redirect 리소스 모음 생성 (명세 10.2). 출처 커밋을 고정한다.
//
//   node tools/scriptlets/build.mjs          Brave 모음만 (MPL-2.0)
//   node tools/scriptlets/build.mjs --ubo    + uBlock Origin scriptlet·redirect 리소스 (GPL-3.0)
//   node tools/scriptlets/build.mjs --local  받지 않고, 지금 resources.json의 앱 자체 scriptlet(local/)만 갈아 끼운다
//
// 앱 자체 scriptlet: tools/scriptlets/local/*.js (함수 하나, 신뢰 권한). 어느 모드든 끝에 더한다.
//
// 출력: app/src/main/assets/adblock/resources.json  (adblock-rust Resource 배열)
//       app/src/main/assets/adblock/resources.version (내용 해시 16자. 엔진 캐시 키에 들어간다)
//       docs/third-party/scriptlets.md              (출처·커밋·라이선스 고지)
//
// 받은 원본은 임시 폴더에만 풀고, 실행하는 것은 uBO의 scriptlet 정의 모듈(함수 목록을 내보내는
// 순수 ES 모듈)뿐이다. 그 함수들은 여기서 실행하지 않고 toString() 한 글자만 담는다.
import { execFileSync } from 'node:child_process';
import { createHash } from 'node:crypto';
import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import { pathToFileURL } from 'node:url';

const BRAVE_SHA = 'c5d44edb831e78260cc1c2c1ca71bfd30f195857'; // brave/adblock-resources
const UBO_TAG = '1.77.4';                                     // gorhill/uBlock
const TRUSTED = 1;                                            // PermissionMask 비트: 앱 제공 목록만

// Brave 모음에서 넣지 않는 것 (W32, 사용자 결정): 특정 영상 사이트(YouTube) 전용 기능 스크립트.
// 스토어 판은 특정 사이트 전용 재생 기능(백그라운드 재생·자동 PIP 등)을 싣지 않는다. 여기서 빼야 다음 갱신 때 다시 들어오지 않는다.
const EXCLUDE = new Set([
  'brave-auto-pip.js',
  'brave-video-bg-play.js',
  'brave-video-bg-play-update.js',
  'brave-youtube-playback-speed-fix.js',
  'brave-yt-sabr-fix.js',
  // W34 (사용자 결정): 남아 있던 같은 종류 둘도 뺀다
  'brave-youtube-navigation-fix.js',
  'brave-youtube-theater-fix.js',
]);

const ROOT = path.resolve(path.dirname(new URL(import.meta.url).pathname.replace(/^\/([A-Za-z]:)/, '$1')), '../..');
const withUbo = process.argv.includes('--ubo');
const localOnly = process.argv.includes('--local');
const LOCAL_DIR = path.join(ROOT, 'tools/scriptlets/local');
const tmp = fs.mkdtempSync(path.join(os.tmpdir(), 'scriptlets-'));

async function get(url) {
  const r = await fetch(url);
  if (!r.ok) throw new Error(`${r.status} ${url}`);
  return Buffer.from(await r.arrayBuffer());
}

const out = [];
const seen = new Set();
function add(res) {
  if (seen.has(res.name)) return;
  seen.add(res.name);
  out.push(res);
}

const assets = path.join(ROOT, 'app/src/main/assets/adblock');
const localNames = new Set(fs.readdirSync(LOCAL_DIR).filter(f => f.endsWith('.js')));
let brave = [];
let uboCount = 0;
if (localOnly) {
  // 지금 모음에서 앱 자체 항목만 빼고 그대로 둔다. 고지의 출처별 수는 이전 고지에서 읽는다.
  const cur = JSON.parse(fs.readFileSync(path.join(assets, 'resources.json'), 'utf8'));
  cur.filter(r => !localNames.has(r.name) && !EXCLUDE.has(r.name)).forEach(add);
  const prev = fs.readFileSync(path.join(ROOT, 'docs/third-party/scriptlets.md'), 'utf8');
  // 이전 고지의 수에서, 이번에 처음 빠지는 것만큼 줄인다
  brave = { length: Number((prev.match(/MPL-2\.0 \| (\d+)/) || [])[1] || 0) - cur.filter(r => EXCLUDE.has(r.name)).length };
  uboCount = Number((prev.match(/gorhill\/uBlock.*GPL-3\.0 \| (\d+)/) || [])[1] || 0);
} else {
// 1) Brave 모음
brave = JSON.parse((await get(
  `https://raw.githubusercontent.com/brave/adblock-resources/${BRAVE_SHA}/dist/resources.json`)).toString('utf8'));
brave = brave.filter(r => !EXCLUDE.has(r.name));
brave.forEach(add);

// 2) uBO scriptlet + redirect 리소스
if (withUbo) {
  const tgz = path.join(tmp, 'ubo.tgz');
  fs.writeFileSync(tgz, await get(`https://codeload.github.com/gorhill/uBlock/tar.gz/refs/tags/${UBO_TAG}`));
  execFileSync('tar', ['-xzf', 'ubo.tgz'], { cwd: tmp });
  const src = path.join(tmp, `uBlock-${UBO_TAG}`, 'src');

  const { builtinScriptlets } = await import(pathToFileURL(path.join(src, 'js/resources/scriptlets.js')).href);
  for (const s of builtinScriptlets) {
    const isFn = typeof s.fn === 'function';
    // 엔진은 `##+js(이름)`으로 부르는 본체(*.js)를 application/javascript로만 주입한다.
    // fn/javascript는 의존 함수(*.fn) 전용이다(adblock-rust supports_scriptlet_injection).
    const isHelper = s.name.endsWith('.fn');
    const res = {
      name: s.name,
      aliases: s.aliases || [],
      kind: { mime: isHelper ? 'fn/javascript' : 'application/javascript' },
      content: Buffer.from(isFn ? s.fn.toString() : String(s.fn)).toString('base64'),
    };
    if (s.dependencies?.length) res.dependencies = s.dependencies;
    if (s.requiresTrust) res.permission = TRUSTED;
    add(res);
    uboCount++;
  }

  const redirects = (await import(pathToFileURL(path.join(src, 'js/redirect-resources.js')).href)).default;
  const mime = { '.js': 'application/javascript', '.gif': 'image/gif', '.png': 'image/png',
    '.html': 'text/html', '.txt': 'text/plain', '.json': 'application/json', '.mp3': 'audio/mp3',
    '.mp4': 'video/mp4', '.xml': 'text/xml', '.css': 'text/css' };
  for (const [name, details] of redirects) {
    const file = path.join(src, 'web_accessible_resources', name);
    if (!fs.existsSync(file)) continue;
    const ext = path.extname(name);
    if (!mime[ext]) continue;
    const res = {
      name,
      aliases: details.alias ? [].concat(details.alias) : [],
      kind: { mime: mime[ext] },
      content: fs.readFileSync(file).toString('base64'),
    };
    if (details.dependencies?.length) res.dependencies = details.dependencies;
    add(res);
    uboCount++;
  }
}

}
fs.rmSync(tmp, { recursive: true, force: true });

// 3) 앱 자체 scriptlet (이 저장소, GPL-3.0). 함수 하나짜리 파일, 신뢰 권한.
const local = [];
for (const f of [...localNames].sort()) {
  const body = fs.readFileSync(path.join(LOCAL_DIR, f), 'utf8').replace(/^\/\*[\s\S]*?\*\/\s*/, '');
  if (!/^function\s+[A-Za-z0-9_$]+\s*\(/.test(body)) throw new Error(`${f}: 함수 정의로 시작해야 한다`);
  seen.delete(f);
  add({ name: f, aliases: [], kind: { mime: 'application/javascript' }, content: Buffer.from(body).toString('base64'), permission: TRUSTED });
  local.push(f);
}

const json = JSON.stringify(out);
const version = createHash('sha256').update(json).digest('hex').slice(0, 16);
fs.mkdirSync(assets, { recursive: true });
fs.writeFileSync(path.join(assets, 'resources.json'), json);
fs.writeFileSync(path.join(assets, 'resources.version'), version);

const notice = `# scriptlet·redirect 리소스 고지

\`app/src/main/assets/adblock/resources.json\`은 \`tools/scriptlets/build.mjs${withUbo || uboCount ? ' --ubo' : ''}\`로 만든다. 버전 해시 \`${version}\`, 항목 ${out.length}개.

| 출처 | 고정 | 라이선스 | 항목 |
|---|---|---|---|
| [brave/adblock-resources](https://github.com/brave/adblock-resources) \`dist/resources.json\` | \`${BRAVE_SHA}\` | MPL-2.0 | ${brave.length} |
| 이 저장소 \`tools/scriptlets/local\` (${local.join(', ')}) | — | GPL-3.0 | ${local.length} |
${withUbo || uboCount ? `| [gorhill/uBlock](https://github.com/gorhill/uBlock) \`src/js/resources\`, \`src/web_accessible_resources\` | \`${UBO_TAG}\` | GPL-3.0 | ${uboCount} |\n` : ''}
${withUbo || uboCount ? 'uBlock Origin의 scriptlet을 포함하므로 앱은 GPL-3.0으로 배포한다 (명세 13.3).\n' : 'uBlock Origin scriptlet은 포함하지 않았다. `##+js(...)` 규칙 중 Brave 모음에 없는 이름은 동작하지 않는다.\n'}
Brave 모음에서 넣지 않은 것(특정 영상 사이트 전용 기능, \`build.mjs\`의 \`EXCLUDE\`): ${[...EXCLUDE].join(', ')}.

\`requiresTrust\` scriptlet은 \`permission = ${TRUSTED}\`로 표시하고, 엔진은 앱이 제공하는 목록에만 이 권한을 준다 (명세 10.2 신뢰 등급).
`;
fs.mkdirSync(path.join(ROOT, 'docs/third-party'), { recursive: true });
fs.writeFileSync(path.join(ROOT, 'docs/third-party/scriptlets.md'), notice);
console.log(`resources: ${out.length} (brave ${brave.length}, ubo ${uboCount}) version ${version} ${(json.length / 1024) | 0} KB`);
