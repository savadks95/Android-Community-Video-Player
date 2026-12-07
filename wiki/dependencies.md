---
tags: [dependencies, build]
sources: [gradle/libs.versions.toml, app/build.gradle.kts, gradle.properties]
updated: 2026-11-28
---

# Dependencies & build

Version catalog: `gradle/libs.versions.toml`. Build: `app/build.gradle.kts`.

## Toolchain

| Thing | Version | Note |
|---|---|---|
| AGP | 9.5.1 | AGP 9 compiles Kotlin itself (built-in Kotlin) |
| Kotlin / Compose compiler plugin | 2.4.21 | only the Compose compiler plugin is added |
| Compose BOM | 2026.11.01 | Compose 1.13; needs compileSdk 37.2 |
| Media3 | 1.11.1 | exoplayer, ui, session, hls, dash, cast |
| Java | 17 | source/target |

## Libraries

- **Media3** (`exoplayer`, `ui`, `session`, `hls`, `dash`, `cast`) — playback,
  media session, adaptive streaming, Chromecast.
- **Compose** — `material3`, `material-icons-extended` (⚠ large: thousands of
  vector icons; see [[opt-apk-size]]), `activity-compose`.
- **androidx.annotation** — TDLib's generated `TdApi.java` uses `@IntDef`.
- **smbj** 0.15.0 (`com.hierynomus`) — SMB2/3 for network drives.
- **commons-net** 3.13.0 — FTP/FTPS.
- **sshj** 0.41.2 (`com.hierynomus`) — SFTP.
- **BouncyCastle** — pinned to 1.86 for all modules via `resolutionStrategy`
  (smbj and sshj pull different releases; classes moved between jars in 1.85).
- **junit** 4.13.2 — test only.
- **org.json** 20260814 — test only: android.jar ships only stubs of `org.json`, and `JellyfinTest` parses saved server replies.

## Native (`app/src/main/jniLibs/`)

`arm64-v8a` + `armeabi-v7a` only (no x86). Each ABI ships:
`libtdjni.so` (TDLib), `libdav1dJNI.so` (AV1 video), `libffmpegJNI.so`
(AC-3/E-AC-3 audio). Custom Media3 renderers for these live in
`androidx/media3/decoder/{av1,ffmpeg}/`.

`libffmpegJNI.so` is built from source by `native/ffmpeg/build.sh` (Linux/WSL + NDK r27c):
FFmpeg 6.0.1, LGPL (script fails on GPL/nonfree), Media3 1.11.1's unmodified JNI glue,
minSdk 26, 16 KB page-aligned. Decoders: ac3 eac3 mp3 vorbis opus flac alac pcm_mulaw
pcm_alaw. AAC and the dca/truehd/mlp decoders are deliberately left out (patent-encumbered)
— see [[licensing-patent-risk]].
`libtdjni.so` is built from source by `native/tdlib/build.sh` (Docker only, no local NDK):
TDLib 1.8.70 (commit `65497f3`), OpenSSL 3.5.9 linked static (c++_static), via TDLib's own
`example/android` Dockerfile, NDK r28c (16 KB-aligned by default). The script also regenerates
`org/drinkless/tdlib/{TdApi,Client}.java` from the same commit — the `.so` and the bindings must
match. Pin found from the blob itself (reports 1.8.70 + OpenSSL 3.5.9; repo `Client.java` is
byte-identical to TDLib stock at `65497f3`).

`libdav1dJNI.so` is built from source by `native/dav1d/build.sh` (Linux/macOS + NDK, r28c
recommended): dav1d 1.5.5 (BSD-2) + Media3's `decoder_av1` JNI glue (pinned commit `73b2872`,
Apache-2.0) + google/cpu_features v0.9.0, mirroring Media3's documented build (build_dav1d.sh →
static `libdav1d.a` via meson, then CMake links `libdav1dJNI.so`, 16 KB-aligned). Version/toolchain
read from the blob (dav1d 1.5.5, clang 19.0.1 = NDK r28c). All three ARM `.so`s now build from source;
only the proprietary Cast dep and the missing `LICENSE` still block F-Droid — see [[fdroid-readiness]].

The native libs find their Java classes, callbacks and buffer fields **by name**, so
`app/proguard-rules.pro` keeps `androidx.media3.decoder.{ffmpeg,av1}.**` and the Media3 buffer
classes; drop those rules and FFmpeg/AV1 silently fail in release builds only.

## Build facts relevant to optimization

- **R8 is on for release** (`isMinifyEnabled = true`, `app/proguard-rules.pro`, since
  e28d754). Keep rules cover TDLib, sshj/smbj/BouncyCastle and the decoder JNI classes.
  See [[opt-apk-size]].
- **No ABI splits** — but ABI set is already minimal (both ARM ABIs needed:
  Redmi-class 32-bit devices need `armeabi-v7a`).
- `gradle.properties` is minimal (`-Xmx4g`, `useAndroidX=true`) — missing common
  build-speed flags (parallel, caching, configuration-cache). See [[opt-build]].
- `packaging.resources.excludes` strips duplicate BouncyCastle licence files.

See [[opt-apk-size]], [[opt-build]].
