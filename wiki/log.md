# Wiki log

Append-only history of wiki updates. Past entries are never edited; correct with
a new entry.

## [2026-11-27] init | Wiki scaffolded
Created wiki from a full codebase scan of the Development branch (via three
parallel subsystem maps: player engine, UI/Compose, data+integrations). Pages: 9
(overview, architecture, conventions, dependencies; entities player-engine,
ui-compose, data-integrations; synthesis/optimization-targets; index).

Key findings:
- Focused single-module app: ~10k lines of real Kotlin (Compose + Media3);
  `org/drinkless/tdlib/TdApi.java` (~164k lines) is generated, not hand-edited.
- Deliberate minimalism: no ViewModels, no Navigation component, no Coil, no
  Room, no DI. State lives in global singletons + a `Store.version` StateFlow.
- One owned `ExoPlayer` in `PlaybackService`; `RoutingDataSource` picks a delegate
  per URI scheme; disk read-ahead for progressive http.
- Threading is clean: no `GlobalScope`, no `runBlocking` on Main.
- Build: no R8/minify/shrink; ABI already lean (two ARM ABIs); minimal
  `gradle.properties`.
- Ranked optimization targets captured in synthesis/optimization-targets (drives
  the CodeOptimization branch): grid recomposition, read-ahead range store,
  per-item config JSON re-parse, library-scan TMDb, equalizer inner loop; APK
  size via R8 (deferred, needs device test) and icon trim.

## [2026-11-27] opt | CodeOptimization branch — safe optimizations landed
Implemented on branch `CodeOptimization` (off Development); `./gradlew :app:testDebugUnitTest
:app:assembleDebug` green, all unit tests pass.
- OPT-2: extracted the [[player-engine]] read-ahead range store into a pure `RangeSet`
  (player/RangeSet.kt) — O(1) contiguous-tail append + running `downloaded` total; added
  `RangeSetTest` (6 tests). StreamCache.kt now delegates.
- OPT-3: `Jellyfin.server` and `NetworkDrives.all()` cache their parsed value keyed on the raw
  JSON string (re-parse only when it changes).
- OPT-4: `Tmdb.genres()` memoized; `MediaLibrary.build()` is now `suspend` with bounded-parallel
  TMDb (Semaphore, 6); `Tmdb.get` uses a unique temp file so parallel writers can't collide.
- OPT-5: `EqualizerProcessor.queueInput` bulk-copies via `ShortArray`/`FloatArray` (identical
  output; `EqualizerProcessorTest` still passes).
- OPT-1 (part): `MediaItem`/`ChatItem` `@Immutable`, `MediaActions` `@Stable`; `TdImage`
  mini-thumb decode moved off the main thread. Per-item download-progress scoping deferred.
- OPT-10: gradle.properties parallel/caching/configuration-cache.
Deferred: OPT-6, OPT-7, OPT-8 (R8). OPT-9 not feasible (see [[synthesis/optimization-targets]]).

## [2026-11-27] audit | Full Ponytail audit + must-fixes landed
Ran a whole-repo four-pillar audit (three parallel passes). Repo healthy; 18 findings. Verified
sound (kept as-is): Secrets canary, TelegramLock (constant-time, 150k PBKDF2), SFTP TOFU, CastServer
(token-gated, LAN-only, no traversal), all deps used (media3-hls/dash load reflectively). The OPT
changes were re-verified clean.

Fixed the 5 must-fixes (+ the clear() race) — build + unit tests green:
- Downloads crash: `Pager.refresh()` now `distinctBy { it.key }` (file-based downloads vs message-based
  key gave duplicate LazyGrid keys). MediaGrid.kt.
- fd leak: `HttpDownload.close()` added, called from `StreamCache.trim()`/`clear()` before deleting the
  file; `clear()` is now `@Synchronized`. StreamCache.kt.
- Jellyfin cleartext: `signIn` tries https first, falls back to http only on a connection failure (never
  on a 401). Jellyfin.kt.
- Data loss: `matches.json`/`files.txt`/`telegram.json` now written via temp+rename
  (`File.writeTextAtomically`), matching Tmdb.get. MediaLibrary.kt.
- OOM: TdImage/NetThumb/LocalThumb caches byte-sized (maxMemory/8 + sizeOf) like WebImage.

## [2026-11-27] audit | Should-fixes landed
Build + unit tests green.
- #6 catalog clobber: `load()`'s standalone offline build re-checks `_catalog` after building and only
  publishes if still null, so a concurrent `scan()` catalog isn't overwritten with stale. MediaLibrary.kt.
- #8 DropIt progress: `_receiving` updated via `MutableStateFlow.update {}` (atomic) at all three sites.
- #9 DropIt `/ask`: untrusted body parsed with runCatching → 400, `files` capped at 1000 and parsed
  with opt* (no per-field throw). DropIt.kt.
- miss-set leak (part of #10): `noThumb`/`noNetThumb` are now bounded `LruCache(512)`, not growing HashSets.

Open: nice-to-haves (#13 sha1 util, #14 http error typing, #15 bare close, #16 LIMIT bind, #17 Settings
JSON, #18 wiki security page) and #12 queue-key (needs a composite key or duplicate mediaId re-crashes
like #1).

## [2026-11-27] doc | F-Droid readiness page added
Added [[fdroid-readiness]] after verifying against F-Droid's Inclusion Policy and the Jellyfin
precedent (web search). Two hard blockers: (B1) prebuilt native `.so` blobs checked into the repo
(libtdjni/libdav1dJNI/libffmpegJNI) — F-Droid builds from source, so each needs a source-build
recipe; (B2) `media3-cast` pulls Google's proprietary Cast SDK — must be removed/flavored, as
Jellyfin did. Plus B3: the build-injected Telegram API keys. No code changed; checklist recorded for
later. Listed under Distribution in [[index]].

## [2026-11-27] refactor | Consolidation refactors (#10, #11) landed
Build + unit tests green; behaviour preserved (wants on-device confirmation of scroll/player redraw).
- #10 shared `ThumbBox` (ui/ThumbBox.kt): the state-seed + LaunchedEffect + Box/Image/placeholder
  skeleton the single-bitmap loaders shared now lives once; WebImage/LocalThumb/NetThumb became a
  `seed` + `load` lambda (each keeping its own cache, disk/net fetch, Semaphore, miss-set). TdImage
  stays bespoke (its blurred mini-thumb underlay is a two-layer render only it needs — not forced in).
- #11 `rememberPlayerEvents(player)` (in MusicPlayerScreen.kt): the identical `version++` Player.Listener
  DisposableEffect that MusicPlayerScreen and MiniBar both had is now one helper. PlayerOverlay is left
  as-is (poll-only, no listener to dedup).

## [2026-11-28] doc | Licensing & patent-risk page added
Added [[licensing-patent-risk]] from the 2026-11-27 patent review, re-checked against the binary:
`libffmpegJNI.so` (arm64) contains ff_ac3/eac3/truehd/mlp/dca/aac decoders (patent-pool audio —
the one real exposure, intentional per README:19), no h264/hevc decoders, no GPL/nonfree strings
(→ likely LGPL; no build script in repo to confirm). No open-source-licences screen, no top-level
LICENSE. Also records Telegram api_id revocation risk and trademark/piracy notes. No code changed.
Listed under Distribution in [[index]].

## [2026-11-28] correction | licensing-patent-risk de-risk list
Claimed: "prefer MediaCodec, FFmpeg as fallback" was not done. Actually: it is the default
(EXTENSION_RENDERER_MODE_ON; Settings.preferFfmpeg switches to PREFER). Evidence:
app/src/main/java/app/tgplayer/player/PlaybackService.kt:71-75. Page now notes it limits use, not
distribution exposure.

## [2026-11-28] build | FFmpeg rebuilt from source without AAC; release R8 fixed
- New `native/ffmpeg/build.sh` (WSL + NDK r27c): FFmpeg 6.0.1 + Media3 1.11.1 JNI glue, pinned
  sha256s, asserts LGPL (CONFIG_GPL/NONFREE 0), expected decoders present, aac/aac_latm absent,
  arm64 16 KB alignment. Replaced both `libffmpegJNI.so` (1.63→1.44 MB arm64). Decoders: ac3 eac3
  truehd mlp dca mp3 vorbis opus flac alac pcm_mulaw pcm_alaw. Why: AAC is patent-pool and every
  Android device decodes it natively; Dolby/DTS kept by user decision. See [[licensing-patent-risk]].
- Release build had been failing since e28d754 (R8: missing javax.el from smbj's mbassador) →
  `-dontwarn javax.el.**`.
- R8 also stripped the members the ffmpeg/dav1d JNI looks up by name (growOutputBuffer,
  VideoDecoderOutputBuffer fields, Dav1dDecoder.releaseInputBuffer…) → FFmpeg audio and AV1 would
  fail in release only. Added keeps for `androidx.media3.decoder.{ffmpeg,av1}.**` + Media3 buffer
  classes; usage.txt confirms none removed now. Device playback not yet verified.
- [[fdroid-readiness]]: ffmpeg source build done (TDLib, dav1d still prebuilt).

## [2026-11-28] correction | dependencies: R8 status
Claimed: "No R8/minify … No proguard-rules.pro in the repo". Actually: R8 on since e28d754 with
app/proguard-rules.pro. Evidence: app/build.gradle.kts:77 (`isMinifyEnabled = true`).

## [2026-11-28] feature | Open-source licence notices in the app
The APK carried almost no third-party notices (AGP drops META-INF licence files; no licences screen),
breaching attribution terms of Apache-2.0 (incl. commons NOTICE files), MIT, BSD-2 (dav1d), OFL
(Montserrat) and LGPL-2.1 (FFmpeg). Added `res/raw/third_party_notices.txt` (exact licence texts:
local jars/FFmpeg source + 4 fetched: OFL, dav1d COPYING, mbassador, Boost; Google's AAR
third_party_licenses de-duplicated), a "More → Open-source licences" screen (`LicencesScreen` in
MoreScreen.kt, lazy per-paragraph), and `checkLicenseNotices` in app/build.gradle.kts (fails the build
on an uncredited Maven group; verified pass + fail). About text: FFmpeg 6.0 → 6.0.1. Still open: the
app's own LICENSE (owner undecided) and attaching the FFmpeg tarball to releases. See
[[licensing-patent-risk]].

## [2026-11-28] release | FFmpeg source attached to GitHub releases (LGPL §6)
Uploaded ffmpeg-6.0.tar.xz + ffmpeg-6.0.1.tar.xz (official ffmpeg.org tarballs) to v0.1-dev and
v0.1-dev.2 and appended an "FFmpeg source code (LGPL)" note to both release texts: their old prebuilt
libffmpegJNI.so reports only Lavc60.3.100, so the exact point release can't be pinned. Future releases
attach the tarball build.sh uses (release step in [[conventions]]); the in-app FFmpeg notice now says
the source is attached to every release.

## [2026-11-28] compliance | Telegram API terms, trademark and piracy risks
Audited the app against Telegram's API terms + obtaining_api_id page: compliant on own api_id,
unofficial disclosure, title/logo, sponsored messages, no status interference. Fixes: readable
sign-in error when Telegram rejects the app's api_id (`LoginScreen.loginError`, API_ID_INVALID /
API_ID_PUBLISHED_FLOOD); content notice ("doesn't host or provide any videos or music") in About and
README; Play checklist now requires the Telegram-API line first in the store description, lists
monetization (sponsored messages), forbids piracy framing, and records Telegram's 10-day breach
notice to the developer account. Not done: user-supplied api_id fallback (optional). See
[[licensing-patent-risk]].

## [2026-11-28] security | Attack-surface review; three should-fixes landed
Reviewed manifest/exported components, credential storage, TLS, SQL, Drop It and Cast servers, network
clients. No must-fixes. Fixed: (1) Jellyfin no longer falls back to http silently — `NoHttps` +
"Sign in without encryption?" dialog (`JellyfinTest`); (2) `PlaybackService.onGetSession` serves only
this app and `isTrusted` controllers; (3) `PlayerActivity.dropForeignExtras` ignores private extras on
intents without `Settings.playerIntentKey`. Open: debug-key release signing (owner). New page
[[security]] (closes audit item #18).

## [2026-11-28] feature | More playable extensions listed; WMV/WMA explained
`Library.kt` browse lists gained mpg/mpeg/vob/divx/f4v and mka/m4b/ac3/eac3/amr (+ container types for
Telegram/network streams); `unsupportedFormat` gives WMV/WMA a clear message in the player
(LibraryTest). Verified on device (A142, Android 16) with generated clips. Platform findings, recorded in
the Library.kt comment and docs/user-guide.md "Known limits": Android's media index types .vob/.divx/.eac3 as
octet-stream, so phone folders on Android 11+ hide them (media-only permissions); Media3's PsExtractor
accepts MPEG-2 program streams only (MPEG-1 .mpg sniff = false, MPEG-2 = true; checked with PsExtractor.sniff).

## [2026-11-29] build | GitHub Actions CI added
Added `.github/workflows/ci.yml`: on PRs and pushes to `Development`/`main`, runs
`./gradlew testDebugUnitTest assembleDebug` on `ubuntu-latest` (JDK 17). The build error()s at
configure time without `telegram.apiId`/`apiHash` (build.gradle.kts:16), which blocks the tests too,
so CI writes a placeholder `local.properties` (apiId=1 / non-empty apiHash) — no GitHub secrets, the
CI APK just can't reach Telegram, which is fine for a compile+test gate. Installs preview SDK
`platforms;android-37` / `build-tools;37.0.0` via `sdkmanager --channel=3` (compileSdk 37 / buildTools
37.0.0 are preview). Gap it does NOT close: the on-device release smoke test (JNI/Compose on a real
phone). Not verified here — a GitHub Actions run (first push) is the check; the preview-SDK fetch is the
likeliest first-run failure. Noted in [[conventions]] Git/release.
