# adblock-rust 수정 기록 (명세 10.6, D-23)

기준: `adblock` 0.13.6 crate. 수정 사본은 `rust/adblock-jni/vendor/adblock`이고, `Cargo.toml`의 `[patch.crates-io]`로 연결한다. 엔진 버전을 올릴 때 아래를 다시 적용한다. 고친 곳은 소스에 `ORBIT PATCH` 표시가 있다 (`grep -rn "ORBIT PATCH" rust/adblock-jni/vendor/adblock`).

| 파일 | 수정 | 이유 |
|---|---|---|
| `src/engine.rs` `Engine::deserialize_external` | 캐시 바이트를 복사하지 않고 `owner`(읽기 전용 mmap 등)에서 그대로 쓴다. 정렬이 안 맞으면 복사로 대체하고 `Ok(false)` | 엔진의 가장 큰 구조를 파일 기반 메모리로 두어, 메모리가 부족할 때 커널이 페이지를 버릴 수 있게 한다 |
| `src/flatbuffers/unsafe_tools.rs` `Storage` | 바이트 보관을 `Owned(Vec<u8>)` / `External(Box<dyn AsRef<[u8]>>)` 두 가지로 | 위 기능의 저장소. owner는 수명 동안 주소가 바뀌지 않아야 한다(`Vec`, `Box<[u8]>`, mmap) |
| `src/flatbuffers/unsafe_tools.rs` (124, 142행 부근) | `owner.as_ref()[start..]`를 복사 없이 감싸는 생성자와, FlatBuffer 검증을 거치는 변형 | 위와 같음 |

## 빌드 설정

- 기능: `default-features = false` + `embedded-domain-resolver`, `full-regex-handling`, `css-validation`. 기본 기능의 `single-thread`는 엔진을 `Sync`가 아니게 만들어 뺐다(여러 스레드의 `shouldInterceptRequest`가 엔진을 함께 읽음).
- `panic = "abort"`. JNI 입력 검사로 panic 경로를 막는다.
- cargo-ndk `-P 29`, `.cargo/config.toml`에서 `-z max-page-size=16384` (16KB 페이지 정렬). ABI는 arm64-v8a, x86_64.
- 호스트 Rust 도구는 `x86_64-pc-windows-gnu` (MSVC 없이 빌드).
