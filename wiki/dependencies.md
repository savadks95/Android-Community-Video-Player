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

## Native (`app/src/main/jniLibs/`)

`arm64-v8a` + `armeabi-v7a` only (no x86). Each ABI ships:
`libtdjni.so` (TDLib), `libdav1dJNI.so` (AV1 video), `libffmpegJNI.so`
(Dolby/DTS/TrueHD audio). Custom Media3 renderers for these live in
`androidx/media3/decoder/{av1,ffmpeg}/`.

`libffmpegJNI.so` is built from source by `native/ffmpeg/build.sh` (Linux/WSL + NDK r27c):
FFmpeg 6.0.1, LGPL (script fails on GPL/nonfree), Media3 1.11.1's unmodified JNI glue,
minSdk 26, 16 KB page-aligned. Decoders: ac3 eac3 truehd mlp dca mp3 vorbis opus flac alac
pcm_mulaw pcm_alaw. AAC is deliberately left out — see [[licensing-patent-risk]].
TDLib and dav1d are still prebuilt blobs.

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
