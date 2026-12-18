# Wiki log

Append-only history of wiki updates. Past entries are never edited; correct with
a new entry.

## [2026-12-15] feature | "Cloud Drive" lists the device's cloud apps

Renamed the Browse "Google Drive" row to "Cloud Drive" and changed `DriveScreen` to enumerate the
installed cloud document providers instead of jumping straight to a generic picker. `CloudFiles.providers()`
(suspend, `Dispatchers.IO`) uses `queryIntentContentProviders(DOCUMENTS_PROVIDER)` + `DocumentsContract`
roots, keeping non-`FLAG_LOCAL_ONLY` roots minus the four AOSP local authorities (externalstorage/downloads/
media/mtp). Tapping an app opens the SAF picker jumped into it (`EXTRA_INITIAL_URI` via `pickIntent` +
`StartActivityForResult`); still no OAuth. Added a manifest `<queries>` for `DOCUMENTS_PROVIDER` (required
for the enumeration to return anything on API 30+). `assembleDebug` green; installed to device (A142).
Device-only to verify: the list shows the real cloud apps, `EXTRA_INITIAL_URI` actually lands in the chosen
provider (it's a hint — support varies), and no local-storage roots leak in. `tails:` "cloud" is a heuristic
(see data-integrations). Not committed; branch CodeOptimization.

## [2026-12-16] rebrand follow-up | LogoMark now renders the MACP logo

The 2026-12-14 rebrand swapped only the launch intro; `ui/Components.kt` `LogoMark` still drew the old
amber play-disc, so it showed on the login screen (`LoginScreen` 64.dp) and screen headers (`LocalScreens`
22.dp). `LogoMark` now renders `drawable/splash_logo` fit to its `size` box, so every in-app brand mark is
the new logo in one place. Verified by `assembleDebug`. (The Android-TV `tv_banner` drawable is a separate
marketing asset, not redrawn here.)

## [2026-12-14] rebrand | TG Player → MACP (Malayalam Android Community Player)

Full rebrand, verified by `assembleDebug` + `testDebugUnitTest` (both green).

- **Name**: `app_name` → `MACP`; `tagline` → `Malayalam Android Community Player` (was "A Video
  Player by Android Community"). The launch intro and all in-app/dialog/error copy now read "MACP".
- **Package**: Java package `app.tgplayer` → `app.macp` across main/debug/test source sets
  (`namespace` + `applicationId` both `app.macp`; `rootProject.name` → `MACP`; `Theme.TGPlayer` →
  `Theme.MACP`). `org.drinkless.tdlib` and `androidx.media3.*` were left untouched — their JNI is bound
  to those package paths, and no app code under `app.tgplayer` had native bindings.
- **Assets**: launcher icon is now the dark-tile "M" logo — adaptive `foreground` is a full-bleed
  mipmap raster (5 densities) from the supplied art, `background` kept the dark velvet gradient,
  `monochrome` regenerated as a white silhouette. Launch-intro mark replaced by `drawable/splash_logo`
  (transparent logo) in `ui/LaunchIntro.kt`. Old `ic_launcher_foreground/monochrome` vectors deleted.
- **Deliberately kept**: `SecretBox` Keystore alias `tgplayer_secret_v1` (opaque, renaming it only risks
  data-at-rest confusion); the `tgplayer-offers.vercel.app` proxy domain (a live endpoint). Changing
  `applicationId` means existing installs can't update in place — intended for the rebrand.

## [2026-12-08] feature+fix | Radio search by name or language, case- and whitespace-proof

`RadioBrowser.byName` became `find(text)`: runs a name search and a language search in parallel (`async`) and
`merge`s them (dedup by uuid, most-played first, capped at `LIMIT`) — so "malayalam" now finds the ~60 stations
*tagged* Malayalam, not just the handful with it in the name. The directory ANDs its own filters, hence two calls.
`Station.clicks` was added to order the merged list.
- **Case / whitespace** (`ui/RadioScreens.kt`): the search term is normalised once to `query.trim().lowercase()`
  (`term`), used for both the request and the result/empty-state logic. The directory returns nothing when a space
  or wrong case reaches it (verified on the live API: `language=malayalam` 74, `language=Malayalam` 0,
  `name=malayalam ` collapses 11→2) — the name filter is already case-insensitive, lower-casing makes the whole
  term uniform. The `LaunchedEffect` is keyed on the **raw** `query`, not `term`, so a backspace that only removes
  trailing whitespace still re-runs the search instead of leaving a stale result.

## [2026-12-08] fix | Pasted radio links no longer grow the read-ahead file forever

Follow-up to the internet radio entry below. A radio URL pasted in Browse → Network stream was read ahead to disk:
`HttpDownload` never sees an end, and `trim` keeps the current file, so it grew without bound while playing and
paused. Now `HttpDownload.open` treats a plain `200` with no `Content-Length` as live (`isLiveStream`, checked
against 11 popular stations' real headers: all `200`, no length, `icy-*` headers), marks itself `live` and throws
`LiveStreamException` (permanent, no retries). `RoutingDataSource.open` catches it, cancels read-ahead and opens
`StreamCache.plainHttp` with the same `DataSpec` (keeps Media3's ICY header). `StreamCache.readAhead` and
`HttpStreamDataSource.open` skip a download already known live. Still open: a pasted live link saves a history
position like any link (the Radio page's `live` flag avoids that). Test: `LiveStreamTest`; 52 unit tests green.

## [2026-12-08] feature | Internet radio (second hidden extra, code `iradio`)

`Unlock.RADIO` (code hash in `Unlocks.kt`, switch `Settings.internetRadio` under More → Unlocked). While on, the
Music tab's chip row ends with **Radio**, which swaps the tab for `RadioPage` (`ui/RadioScreens.kt`): favourites
(`Settings.radioFavourites`, JSON), then the most played stations for `Locale.getDefault().country`, or a debounced
name search.
- **Directory** (`data/RadioBrowser.kt`): Radio Browser API, clean room from api.radio-browser.info only (no code
  read from Traydio/tera/streborn/owntone; licences checked: MIT, MIT, Apache-2.0 + NOTICE, GPL-2.0). Server by
  reverse DNS of `all.api.radio-browser.info`, shuffled, the round-robin name as last resort (its cert is valid,
  checked with curl); `User-Agent: MACP/<version>`; `/json/url/<uuid>` on each play, as the API asks.
  `parseStations` drops non-http(s) streams, nameless or id-less rows, non-http favicons (crowd-edited data).
- **Playback**: `PlayerActivity.intent(..., live = true)` tags the items `MEDIA_TYPE_RADIO_STATION`
  (`MediaItem.isRadio()`, PlaybackService.kt). Radio items skip `StreamCache.readAhead` in both the activity and
  the service's transition listener (an endless stream would grow the read-ahead file without bound, since `trim`
  keeps the current file), never resume, and never write history.
- **Open**: a pasted radio link in Browse → Network stream still goes through read-ahead (pre-existing).
- **Play policy**: the Deceptive Behavior policy bans "hidden, dormant, or undocumented features"; owner went ahead with the code gate after that note, so
  disclose the extras in the store listing / reviewer notes before a Play release.

## [2026-12-08] feature | Custom Telegram api_id/api_hash at login

The Telegram login now has a second gate after the existing `AccountSafetyNotice` ("Before you sign in"):
`RecommendOwnApiDialog` ("Use your own Telegram API?") with **Use My Details** / **Continue with Defaults**.
- **Storage** (`Settings`): `telegramApiId` (int, 0 = none) and `telegramApiHash` (String, `SecretBox`-encrypted
  at rest, "" = none). On-device only.
- **Credentials** (`Telegram.tdlibParameters`): uses the custom pair when both are set, else `BuildConfig`/`Secrets`.
  Since TDLib takes `SetTdlibParameters` only once (at start, before the login screen shows), applying new
  creds needs `Telegram.restart()` — `TdApi.Close()` drops the client and `onUpdate` recreates it on
  `AuthorizationStateClosed`, re-requesting parameters. Safe only pre-sign-in (which is where login is).
- **UI** (`LoginScreen`): `ApiDetailsStep` (api_id + api_hash fields, Continue, Help, Back) replaces the phone
  step while `showApiScreen`. `ApiHelpDialog` links to my.telegram.org. Validation is **format only**
  (api_id = positive int, api_hash = 32 hex) — TDLib validates realness only at "Send code" (`API_ID_INVALID`).
  On that rejection with custom creds active, an "Edit API details" button bounces back to the step; the
  recommend dialog's Defaults clears the custom pair (and restarts if one was set).

## [2026-12-07] feature | Redeem code + seasonal effects (hidden extra)

More ends with a **Redeem code** row (dialog: trimmed, case-insensitive; unknown → "That code isn't valid").
`unlockseasons` unlocks `Unlock.SEASONS`, which then gets its own switch under More → Unlocked
(`Settings.seasonalEffects`, on after redeeming).
- **Storage** (`data/Unlocks.kt`): redeemed extras live in `filesDir/unlocks.bin`, written with `AtomicFile`
  and encrypted with `SecretBox`. The code is never in the APK: only a salted PBKDF2 hash (reuses
  TelegramLock's `hash`, 20k iterations). `tails:` an Easter-egg ceiling: a decompiler can brute-force a short code.
- **Effects** (`ui/Seasons.kt`): `SeasonalBox` replaces the root `Box` in `AppShell` and `TelegramSection`.
  Month → season, northern hemisphere (Dec–Feb winter, Mar–May spring, Jun–Aug summer, Sep–Nov autumn): snow
  plus a reindeer herd now and then (drawn *behind* the content, seen between cards), petals, fireflies, or
  leaves (drawn in front). Bits settle on `Modifier.ledge()` top edges (MediaCard, VideoTile, PosterCard,
  AlbumCard art, the nav pill), slide off on slow scrolls, fly off on flings, and drop when the card's top
  scrolls out. Taps burst them and drags sweep them (a non-consuming `PointerEventPass.Initial` observer).
  Bounded counts (70/24/16/18), a `withFrameNanos` loop under `repeatOnLifecycle(STARTED)` that redraws only
  the Canvas, and off when the animator duration scale is 0. Not in PlayerActivity (separate activity).

Tests: `UnlocksTest`, `SeasonsTest`.

## [2026-12-07] correction | theme
Claimed (architecture.md, entities/ui-compose.md): the theme is dark-only "Cinema". Actually: two dark
palettes the user picks, `AppTheme.CINEMA` and `AppTheme.SEATS` ("Box office"), saved in `Settings.theme`
(the 2026-12 entry below that added it didn't update those pages). Evidence: Theme.kt:103-117.

## [2026-12-07] feature | Jellyfin playback batch + release signing + OPT-6 part
Commits 3247adb..a3ca04e on `CodeOptimization`. Every endpoint was checked against the user's server's
own OpenAPI spec (`/api-docs/openapi.json`, Jellyfin 12.4, no login needed), which showed: no HLS
routes, and no `/PlayingItems` (so the old stop report had been failing silently).
- **Transcode fallback** — undecodable audio (DTS/TrueHD) or video → server progressive transcode;
  `TranscodeAwarePlayer` offsets positions and debounces seeks into new transcodes; kept out of read-ahead.
- **Server subtitle files**, **trickplay seek pictures** (`SeekThumbs`, tile decode only), **chapter
  names / list / chapter skip**, all from one cached `GET /Items/{id}` (`parsePlayback`, tested).
- **Reports** via `/Sessions/Playing` start/progress/stopped, one play session per item.
- **OPT-6 (part)** — position readers in `Live { }` scopes; `version++` and queue keys still deferred.
- **Release signing** — optional `release.*` keys in local.properties; debug-key fallback unchanged.
- Test-only dependency `org.json:json` for JVM tests. See [[entities/player-engine]],
  [[entities/data-integrations]], [[security]], [[synthesis/optimization-targets]].
Not verified against a live server or on a device: no login was used (the password is the owner's),
and the transcode `copy` codec values and mediaSourceId = item id are standard Jellyfin behaviour,
unchecked here.

## [2026-12-07] feature | Chapter tick marks on the video seek bar (Jellyfin)
The official Jellyfin client shows chapter marks on the scrubber; ours didn't. Added them,
reusing the exact `skippable` (intro/recap) pattern since chapters are the same shape of
server-side timeline data. New `Jellyfin.chapters(itemId): List<Long>` (start times in ms)
hits `/Items/{id}?userId=…&fields=Chapters` and reads `Chapters[].StartPositionTicks/10000`;
names dropped (marks, not labels). `PlayerActivity` loads it alongside skip ranges in
`loadSkipRanges` (same media-change trigger, same per-item guard), exposed via new
`PlayerHost.chapters`. `SeekBar` gained a defaulted `chapters` param and draws dark 1.5dp
`Canvas` notches at `start/duration`, inside the background-track Box so they share
coordinates with the buffered bar (marks under the played accent are masked — only upcoming
chapters show, which is what matters). Source is Jellyfin-only: Media3 exposes no container
chapters API, so local/Telegram/SMB files simply get no marks ("if available"). Music
`SeekArea` call updated to `onSeek = onSeek` (named) so the new param doesn't shift it.
tails: no scrub-time chapter-name tooltip and no tap-to-chapter — marks only, matching the
request. Verified: `:app:compileDebugKotlin` BUILD SUCCESSFUL; on-device look not tested
(user tests on device).

## [2026-12-05] feature | Music Now-Playing layout switch (prototype)
Prototype from a UI/UX study of two music apps (OpenTune, melo). `MusicPlayerScreen`
was one fixed arrangement; it now has three the user picks live: **Classic** (the old
screen, default), **Minimal** (300dp cover, no album line, no tools row), **Immersive**
(cover fills the screen as the backdrop, controls docked at the bottom, strong scrim).
The big `Column` body was refactored into reusable leaf composables (`TopRow`,
`SwipeCover`, `TitleTexts`, `SeekArea`, `Transport`, `ToolsRow`) so the layouts share
code; CLASSIC/MINIMAL differ only by a `compact` flag, IMMERSIVE swaps the backdrop and
docks controls. New `private enum MusicLayout`; choice persists in `Settings.musicLayout`
(int ordinal, 0=Classic, same delegate pattern as `theme`). A new top-bar `ViewAgenda`
button opens a `LayoutSheet` picker (4th `MusicSheet.LAYOUT`). Behaviour of Classic is
unchanged. tails: Immersive has no cover swipe-to-skip (use the buttons) — scoped out of
the prototype. Verified: `:app:compileDebugKotlin` BUILD SUCCESSFUL; on-device look not
tested (user tests on device).

## [2026-12-05] feature | Multi-provider online subtitles (user-triggered)
Generalised `OnlineSubtitles` (was OpenSubtitles-only, auto-on-load) into a VLSub-
style provider model in new `player/SubtitleProviders.kt`: a `SubtitleProvider`
interface + `SubtitleFinder` coordinator over four sources — `OnlineSubtitles`
(OpenSubtitles, movie-hash + title), `SubdlProvider` (title → ZIP), `WyzieProvider`
(TMDb/IMDB id, resolved from the title via `Tmdb.movie/show`), `SubvaultProvider`
(gestdown/Addic7ed proxy, TV only, no key). The sources are NOT interchangeable, so
`applicable(q)` filters the pool per video; **auto find** shuffles the applicable
providers and takes the first with any result ("random, not 1·2·3; fall through on
empty"), **search-and-find** queries all applicable in parallel and merges. Live
API contracts were verified before coding (subdl `subtitles[].url` is a relative
`dl.subdl.com` ZIP; wyzie returns a bare array of direct-srt `url`s; gestdown is
`/shows/search` → `/subtitles/get/{id}/{s}/{e}/{Lang}` → `/subtitles/download`).
`normalize()` unzips (`PK` magic) or passes raw through.

Keys: `wyzie.apiKey`/`subdl.apiKey` in local.properties → XOR-masked `BuildConfig`
(`Secrets.wyzie/subdl`), same obfuscation trade-off as OpenSubtitles. **Free-credit
guard:** nothing searches on playback — `PlayerActivity.reattachCachedSubtitle`
only restores a previously picked sub from the 30-day on-disk cache (local, no
network). Both lookups are tapped from the Subtitles sheet (`OnlineSubtitleSection`
in PlayerControls). Removed the now-dead `Settings.findSubtitlesOnline` toggle and
its MoreScreen entry. tails: downloaded subs assumed UTF-8 (as before); per-provider
language mapping is best-effort (subdl UPPER, wyzie BCP47, gestdown English name).

## [2026-12-05] feature | Pinned Saved Messages + videos-sent-as-files under Videos
Added `LibrarySource.savedMessages(): ChatItem?` (TelegramSource resolves the
self-chat via `GetMe` → `CreatePrivateChat(myId, force=true)`, labelled
"Saved Messages"; DemoSource returns its sample self-chat). `ChatsScreen` pins it
above the list (deduped from the main list by id) so saved videos/files are one
tap away.

The chat **Videos** tab now folds in videos sent as files (documents with a video
mime/extension, which `toMediaItem` already maps to `MediaKind.VIDEO`). Per-chat,
message ids run newest-first in step with date, so `chatVideos` pages both
`SearchMessagesFilterVideo` and `SearchMessagesFilterDocument` from one shared
`fromMessageId` and merges via the pure, tested `mergeVideoPage` kernel: a page is
complete only down to the higher of the two cursors, the rest waits for the next
page (Pager dedups the boundary). `MediaFilter.VIDEOS.matches` extended so new
video-files prepend live too. tails: per-chat only — the global Home/Search feed
still lists true videos; a date-cursor merge there is the upgrade path. Audio
files stay under Files/Music (not requested).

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
app/src/main/java/app/macp/player/PlaybackService.kt:71-75. Page now notes it limits use, not
distribution exposure.

## [2026-11-28] build | FFmpeg rebuilt from source without AAC; release R8 fixed
- New `native/ffmpeg/build.sh` (WSL + NDK r27c): FFmpeg 6.0.1 + Media3 1.11.1 JNI glue, pinned
  sha256s, asserts LGPL (CONFIG_GPL/NONFREE 0), expected decoders present, aac/aac_latm absent,
  arm64 16 KB alignment. Replaced both `libffmpegJNI.so` (1.63→1.44 MB arm64). Decoders: ac3 eac3
  truehd mlp dca mp3 vorbis opus flac alac pcm_mulaw pcm_alaw. Why: AAC is patent-pool and every
  Android device decodes it natively; AC-3/E-AC-3 kept by user decision. See [[licensing-patent-risk]].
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

## [2026-11-29] legal | Dropped dca/truehd/mlp decoders; kept AC-3/E-AC-3
Patent de-risk (owner delegated the call). Moved `dca truehd mlp` from `DECODERS` to `OMIT` in
`native/ffmpeg/build.sh`; kept `ac3 eac3`. Rationale (web-verified): AC-3 decoding patents expired
Mar 2017 (royalty-free); E-AC-3's last patent expired ~Jan 2026 [likely] — so keeping them is no
patent exposure. The `dca` decoder also decodes a still-patented lossless extension with no core-only
build; `truehd`/`mlp` are newer and still patented → dropped. Key point: there is **no** open-source
decoder that avoids these patents — they are on the *format*, and FFmpeg already is the free LGPL
implementation; only expiry or not-distributing-the-decoder changes the exposure. On devices without a
native decoder the dropped formats just won't play. No Java change: `FfmpegLibrary.supportsFormat` gates
on native `ffmpegHasDecoder`, so a decoder absent from the `.so` is auto-unadvertised (same pattern as
the already-omitted aac/h264 in `getCodecName`). **Pending:** the `.so` is NOT rebuilt —
`native/ffmpeg/build.sh` must be rerun (WSL + NDK r27c) for the removal to ship; until then the shipped
`libffmpegJNI.so` still contains dca/truehd/mlp.

## [2026-11-29] legal | Scrubbed audio-codec brand names from the repo and app
Owner decision: refer to the bundled formats by **technical name only** (AC-3 / E-AC-3) and keep the
product brand names out of the app, README, docs and wiki (trademarks persist after patents expire, so
names removed site-wide as a precaution, not only in UI). Replaced brand names with technical names /
FFmpeg codec ids (dca/truehd/mlp) across README.md, docs/user-guide.md, PlaybackService &
EqualizerProcessor comments, proguard-rules.pro, native/ffmpeg/build.sh comments, MORNING.md, PLAN.md
and the wiki (overview/architecture/dependencies/index/log/[[licensing-patent-risk]] — incl. dropping
the patent-holder column and the trademark note). Left functional tokens untouched: `Naming.kt`
filename-cleanup patterns (scene-release tags) and Media3's `MimeTypes.AUDIO_*` API constants. Prior
commit messages not rewritten (history left intact).

## [2026-11-30] fdroid | TDLib buildable from source (native/tdlib/build.sh)
F-Droid forbids prebuilt native blobs. Of the three committed `.so` libs, `libtdjni.so` had no
build script and no recorded version. Identified it from the blob itself: `llvm` strings report
TDLib **1.8.70** + **OpenSSL 3.5.9**, and the repo's `Client.java` is byte-identical to TDLib stock
at commit `65497f3` (the last commit on the 1.8.70 line, parent of the 1.8.71 version bump). Added
`native/tdlib/build.sh` wrapping TDLib's own `example/android` Dockerfile — pins commit `65497f3`,
`OPENSSL_VERSION=openssl-3.5.9`, `ANDROID_STL=c++_static`, `TDLIB_INTERFACE=Java`, and NDK **r28c**
(`28.2.13676358`) so output is 16 KB page-aligned by default (r27- would need linker flags TDLib's
`build-tdlib.sh` doesn't pass; confirmed via Android NDK r28 changelog + 16 KB page-size docs). The
script rebuilds `libtdjni.so` for arm64-v8a + armeabi-v7a and regenerates `TdApi.java`/`Client.java`
from the same commit (they must match the `.so`). Docker-only: no local NDK/gperf/php/perl needed.
**Not build-verified end to end here** (no Docker host / hours-long build); constructed from TDLib's
own pinned, documented recipe, with in-script asserts (version string, file presence). Remaining
F-Droid blockers: `libdav1dJNI.so` (dav1d, no build script), `play-services-cast` (proprietary),
and the missing FLOSS `LICENSE`. Updated [[dependencies]] and [[licensing-patent-risk]].

## [2026-11-30] fdroid | dav1d buildable from source (native/dav1d/build.sh)
Second of the two unscripted blobs. Identified from `libdav1dJNI.so`: strings report dav1d **1.5.5**
and clang **19.0.1** (= NDK r28c). The JNI glue is Media3's `decoder_av1` module (package
`androidx.media3.decoder.av1`, matching the repo), but it is **unreleased** — absent from the
media3 1.11.1 tag, so pinned to androidx/media commit `73b2872` (main, 2026-11-27). Added
`native/dav1d/build.sh` mirroring `native/ffmpeg/build.sh`: fetches the five jni files
(dav1d_jni.cc, cpu_info.cc/h, CMakeLists.txt, build_dav1d.sh; sha256-pinned), clones dav1d 1.5.5
(`0218c8dd`) + cpu_features v0.9.0 (`ba4bffa`), runs Media3's build_dav1d.sh (meson → static
`libdav1d.a`), then CMake-links `libdav1dJNI.so` for arm64-v8a + armeabi-v7a with
`-Wl,-z,max-page-size=16384` (16 KB). One edit to the fetched build_dav1d.sh: `sed` drops its
x86/x86_64 ABIs (not shipped) to avoid the x86-only nasm dependency. Verifies the dav1d version
string + arm64 alignment, strips, writes into jniLibs. **Not build-verified end to end** (Windows,
no NDK/meson here); same unrun-locally status as the ffmpeg script. Needs Linux/macOS + NDK (r28c),
cmake>=3.21, meson, ninja. Updated [[dependencies]], [[licensing-patent-risk]], [[fdroid-readiness]].
All three ARM native libs now have source-build scripts; remaining F-Droid blockers: Cast (B2),
Telegram api keys (B3), and the missing FLOSS LICENSE.

## [2026-11-30] fix | deleted local files lingered in "Continue watching"
Bug (reported, repro'd with local music): a deleted local file kept showing in the Video tab's
Continue-watching hero. Root cause: the `history` table (Store, keyed by `file://` uri) keeps a row
per played file and is never pruned on delete, and `VideoTab`'s `continuing` (LocalScreens.kt) filtered
only by progress — no file-existence check. The sibling `LibraryScreens` "Continue watching" is safe
because it intersects history with the live disk catalog; the Video hero skipped that. (Music lands in
this hero too — `continuing` has no media-kind filter — which is why a music file reproduced it.) Fix:
new `fileUriPresent(uri)` in LocalMedia.kt (keeps non-`file://` network links, drops missing `file://`
paths via `File(path).exists()`, matching `LocalMedia.videos()`), applied in `VideoTab` off the main
thread (sequence + take(15)). Test: `FileUriPresentTest` (3 cases). Telegram "Continue watching"
(progress table) and the Library shelf were already correct, so unchanged.

## [2026-11-30] debt | MediaSession leaks mediaId (=URL) to trusted controllers (P4 privacy)
Reported by a tester: another app can read the playing item's URL + playlist/source name via the media
controller. Confirmed: every MediaItem sets `mediaId = uriString` (PlayerActivity buildItem), and the
mediaId is shared with controllers. `onGetSession` (PlaybackService.kt) already limits this to the app
itself + "trusted" controllers (system, MEDIA_CONTENT_CONTROL, or notification-access apps), so it is
NOT readable by arbitrary apps. No credential leak [verified]: network-drive URLs are
`smb://host/share/path` with credentials in app-private prefs, not the URL; API keys not exposed.
Leak is limited to file path / host / Telegram ids + title/source metadata → genuinely P4. Deferred
(deliberate): fixing means decoupling mediaId from the URL, which ripples into the history/resume
keying just reworked on 2026-11-30 — not worth the risk now. Marked with a `tails:` note at the
mediaId site (PlayerActivity buildItem); upgrade path = opaque mediaId + key history on
`localConfiguration.uri`. [[fdroid-readiness]] unrelated; no page change needed.

## [2026-11-30] feature | multi-select + delete in the Video tab
Testers wanted to select and delete files from the player. Added multi-select + delete to the Video
grid (LocalScreens VideoTab): long-press a tile → selection mode (checkmarks, a SelectionBar with count /
Cancel / Delete; Back exits). Delete goes through Android's own one-tap confirm dialog via
`MediaStore.createDeleteRequest` — no new permission, Play-safe (works under the app's READ_MEDIA_* +
scoped storage). New: `LocalItem.contentUri` (MediaStore `content://` id, captured in `LocalMedia.videos()`),
and top-level `mediaDeleteRequest()` / `mediaDeleteNow()` in LocalMedia.kt. After a confirmed delete the
grid re-queries (a `refresh` key) and the row is gone; deleted files also drop out of Continue watching
(the 2026-11-30 `fileUriPresent` filter). Scope limits (deliberate): **videos only** for now — Music can
reuse the same helpers next; **folders / non-media files are out** (Android won't allow deleting them
without all-files access, which Play restricts, or a per-folder SAF grant — see [[fdroid-readiness]] storage
notes). `tails:` on `mediaDeleteRequest`: pre-Android-11 delete (Q recovery / legacy WRITE) not handled,
`mediaDeleteNow` is a best-effort fallback. Compile-verified; not yet device-tested.

## [2026-11-30] feature | auto frame-rate matching (Tier 2)
Enthusiast polish from the feature research's high-impact tier: switch the display to the playing video's
frame rate so 24/25/30 fps film stops juddering on a 60 Hz panel. One-call approach via
`window.attributes.preferredRefreshRate` (WindowManager.LayoutParams, API 21+) in PlayerActivity.applyFrameRate(),
applied on `onVideoSizeChanged` / `onMediaItemTransition` and when the toggle flips; 0 restores the system
default. The video's fps comes from the ExoPlayer (`player.videoFormat?.frameRate`), which the UI's
MediaController can't read — so PlaybackService exposes it through the same companion-bridge pattern as
skip-silence (`frameRateOf` set in onCreate, `videoFrameRate()` reader, cleared in onDestroy → no leak).
Off by default (progressive disclosure; a non-seamless switch flashes). Toggle in the player OptionsSheet
("Match frame rate"), which now takes `host` to reach the Activity window; new `Settings.matchFrameRate`,
`PlayerHost.matchFrameRate`/`setMatchFrameRate`. `tails:` on applyFrameRate: the system picks the nearest
mode and may ignore it (60 Hz-only panels, user "force 60 Hz"); upgrade = per-mode `preferredDisplayModeId`
or `Surface.setFrameRate` with CHANGE_FRAME_RATE_ALWAYS. Built + installed on the test phone (A142).

Tier 2 ("high-impact bets") status after this: subtitle-styling panel ✅, night-mode DRC ✅, frame-rate
matching ✅; HW/SW decoder toggle ❌ not feasible (no bundled software H.264/HEVC decoder — would need GPL
FFmpeg video, conflicts with the LGPL/F-Droid goal, see [[licensing-patent-risk]]). Still open as real
project-sized builds, not minimal (Media3 1.11.1 gives neither cheaply): **chapters** (no Player chapters
API; needs container parsing — MP4 chpl/chapter-track + MKV Chapters) and **dual/secondary subtitles**
(TextRenderer + DefaultTrackSelector render one text track; a second needs custom compositing). Left for
the user to greenlight as dedicated work.

## [2026-11-30] feature | second theme + runtime theme switch

Was dark-only "Cinema" (one `object Cinema` of `val Color`s). Added a second palette and a live
switcher, modelled on the seats.movie ticket app the user liked: ink-black + one coral brand accent
("Box office"). Refactor in `ui/Theme.kt`: colours now live in a `class Palette` (same field names);
two instances `cinemaPalette` (velvet/amber, unchanged values) and `seatsPalette` (coral/black);
`enum AppTheme(label, palette)` { CINEMA, SEATS }. `object Cinema` kept its name and all 14 members but
each is now a getter over `var theme by mutableStateOf(AppTheme.CINEMA)` — so the ~280 `Cinema.X` call
sites across 19 files are untouched, and swapping `theme` recomposes the whole app (every colour read is
inside a @Composable). `CinemaTheme` builds the Material `darkColorScheme` from the live palette via
`remember(palette)` (was a top-level `val colors`). Persisted as `Settings.theme` (int ordinal, 0=Cinema);
`Cinema.loadSaved()` applied after `Settings.init` in MainActivity + PlayerActivity (PlaybackService has no
UI, skipped). Switcher: "Appearance > Theme" in MoreScreen, reusing `PillTabs(AppTheme.entries, …)`.
Typography (Montserrat ExtraBold) and shapes stay shared — they already fit both looks; theme = colours only.
Accessibility: seats coral carries near-black ink (`OnAccent #2A0D06`, ~5.5:1) not white (white fails 4.5:1
on small `PillTabs` labels), matching how Cinema already treats its bright AccentFill. compileDebugKotlin
green; not yet run on device.

## [2026-12-01] feature | Browse multi-select, hide rework, network delete + Drop It

Long-press in Browse used to toggle a folder's hidden flag (`excludedFolders`, which only dimmed it from
Videos/Music and left it in Browse with a label, and `isExcluded` matched children-only). Reworked into
full multi-select across the Video grid, internal-storage `FileBrowser` and `NetworkBrowser` (all
LocalScreens.kt), sharing one pinned `SelectionBar` — a Column above the list, not a scrolling grid item
(fixes an earlier scroll-jump and keeps the bar on screen; the Video bar keeps text buttons, Browse goes
icon-only to fit four actions). Actions: Drop It, Hide, Delete, Cancel. Hide now adds the item to
`excludedFolders` (local paths AND network URIs) and `LocalMedia.isExcluded` was broadened to match an
entry exactly or as a parent, so hidden items drop out of Browse entirely as well as Videos/Music; managed
and unhidden in a new More → "Hidden folders" screen (MoreScreen.kt). Delete: internal uses the MediaStore
system dialog (`LocalMedia.contentUrisFor` resolves paths → content URIs) + best-effort recursive
`File.deleteRecursively` for folders/non-media (scoped storage limits non-owned non-media); network adds
`NetworkDrives.delete(uri, isDir)` — SMB `rm`/`rmdir(recursive)`, FTP/FTPS and SFTP recurse folder-by-folder.
Drop It can now send network files: `NetworkDrives.sizeOf()`/`openInput()` (self-closing per-protocol streams
reusing the Smb/Ftp/Sftp data-source patterns), `DropIt.describe`/`send` branch on scheme; folders can't be
sent (files only). Built green; verified on device (internal + network drives) by the user. Commits dd56e11
(Video pin+Drop It), 559e2e2 (internal), 5ee2644 (network) on feature/browse-multiselect.

## [2026-12-02] security | Secrets encrypted at rest (SecretBox) + account-safety sign-in notice

Added `SecretBox` (data/): an AES-256-GCM key in the AndroidKeyStore, encrypt/decrypt of small strings
with an `enc1:` marker so pre-existing plaintext is read as-is and re-encrypted on the next write. Wired
transparently into `Settings.jellyfinJson` and `Settings.networkDrivesJson`, so the Jellyfin access token
and SMB/FTP/SFTP passwords are no longer plaintext in app-private prefs (call sites in Jellyfin.kt /
NetworkDrives.kt unchanged). Platform crypto only — no new dependency or licence notice. Protects data at
rest only; the debug signing key and root-at-runtime stay the dominant risks (see security.md). The
forthcoming Google Drive refresh token will reuse SecretBox. Also added `AccountSafetyNotice`
(Components.kt): a polite, non-blocking sign-in disclaimer (independent app, uses the service's own login,
not responsible if an account is limited/blocked), shown on the Telegram `LoginScreen` and reused for the
Google Drive sign-in. compileDebugKotlin green; the encrypt round-trip is device-only (no AndroidKeyStore
on the JVM), not yet run on device. Not committed; branch CodeOptimization.

## [2026-12-02] feature | Google Drive (and cloud) source via Storage Access Framework

Added a "Google Drive" source to the Browse tab. Chose the **free, zero-config** path after confirming
(web search, Dec 2026) that in-app folder browsing needs the restricted `drive.readonly` scope, which for a
**public Play Store** app triggers Google OAuth verification + a likely annual CASA security assessment
(~$500–$4,500/yr to a third-party assessor; a client-only/no-backend exemption may apply but is unconfirmed).
`drive.file` + the web Picker avoids cost but can't read a picked folder's existing contents and is a clunky
WebView on Android. So instead used the **Storage Access Framework**: `CloudFiles` (`.local`) launches
`ActivityResultContracts.OpenMultipleDocuments(["video/*","audio/*"])`, takes a persistable read grant, and
stores `content://` URI + display name in `Settings.driveFilesJson`. New `DriveScreen` (CloudScreens.kt,
mirrors JellyfinScreen/NetworkBrowser) lists them, plays via `PlayerActivity.intent` (content:// already
handled by `RoutingDataSource`→`DefaultDataSource`), long-press removes (releases the grant). BrowseTab gets
a `drive` state + row. No OAuth, account, API key, Google Cloud project, verification or cost — the official
Drive app serves the file, so there's also no in-app login and no account-ban exposure (the disclaimer the
user asked for applies only to the Telegram login, already shipped). Also covers OneDrive/Dropbox/etc. — any
DocumentsProvider. compileDebugKotlin green. Device-only risks to test: Drive's provider may buffer/seek
slowly for large video; needs the Google Drive app installed. Not committed; branch CodeOptimization.

## [2026-12-02] feature | Google Drive confirm popups (responsibility + download notice)

Verified on device that the SAF path works but confirmed its two ceilings: you can't add a Drive *folder*
(Drive's provider doesn't offer SAF tree access) and a Drive file downloads fully before it plays (non-seekable
provider stream — no progressive streaming). Both would need the restricted `drive.readonly` + Drive REST API,
which for a public Play Store app means OAuth verification + a possible recurring CASA cost; user chose to keep
the free SAF path and instead warn the user. Added a reusable `DismissibleNotice` (Components.kt): AlertDialog
with an "I Agree"/"OK" + Cancel pair and a "Don't show this again" checkbox; `onConfirm` reports the tick so the
caller persists a skip. Two uses: (1) a responsibility notice gating entry to the Drive screen (BrowseTab row:
shown unless `Settings.driveNoticeAck`; I Agree → enter, Cancel → stay), (2) a "downloads before it plays"
heads-up gating playback of a Drive file (DriveScreen: shown unless `Settings.driveDownloadNoticeAck`; OK → play,
Cancel → not). Supersedes the prior entry's note that only Telegram shows a notice. assembleDebug green; installed
to phone A142. Not committed; branch CodeOptimization.

## [2026-12-02] feature | One-tap "Dialogue clarity" audio preset

Reviewed a shared doc proposing a DFX-style audio enhancer for the player. The DSP it recommends for video
(night-mode DRC + limiter, voice/dialogue boost, loudness boost, EQ) already exists in `AudioFx` /
`EqualizerProcessor`, so instead of a redundant new engine, added a one-tap macro over the existing controls.
`AudioFx.setDialogueClarity(on)` flips the "Voice" EQ preset and the night-mode limiter together;
`AudioFx.dialogueClarity` is true only while both are active. New "Dialogue clarity" Switch in `OptionsSheet`
(PlayerControls.kt), two-way-synced with the existing Night mode switch. No new DSP, no new dependency.
assembleDebug green; installed to phone A142. Not committed; branch CodeOptimization.

## [2026-12-02] feature | Incognito, clear Continue watching, finished-exclusion

Three history/privacy changes:
- **Incognito** (first item in More → Privacy): `Settings.incognito`; `Store.saveHistory`/`saveProgress`
  early-return while it's on, so every caller (player 15-tick checkpoints, onStop, STATE_ENDED, mark-watched,
  Jellyfin resume sync) writes nothing. Playback leaves no trace; turning it off just resumes recording —
  nothing to undo, since nothing was written. Resume still *reads* existing positions.
- **Clear Continue watching** (More submenu): `ContinueWatchingScreen` lists the continue-watching entries
  (Telegram positions resolved to titles via `Library.message`, plus local/link `history` under 95%) with a
  per-item checkbox, multi-select and a Delete N action. New `Store.removeProgress(ref)` deletes one Telegram
  progress row; local reuses `removeHistory`.
- **Finished → out of Continue watching**: already excluded at ≥95% by `continueWatching()` and replayed from
  the start (PlayerActivity:254/:343 drop a saved position when fraction ≥ 0.95). Added
  `onPlaybackStateChanged` → on `STATE_ENDED`, `saveProgress()`, so a file played to the end is reliably
  marked finished (position = duration) and leaves the list.

assembleDebug green; installed to phone A142. Not committed; branch CodeOptimization.

## [2026-12-15] feature | Save as audio, Cut, DLNA casting, Locker

Added the four UPlayer-comparison features judged worth having (tag editor and media server skipped):
- **Save as audio / Cut** (`local/MediaTools.kt`, `ui/MediaToolsUi.kt`): Media3 Transformer, output .m4a/.mp4
  filed in Music/MACP or Movies/MACP through MediaStore. New dependency `media3-transformer`; its Guava
  annotation jars credited in the notices. See [[media-tools]].
- **DLNA casting** (`player/Dlna.kt`, `DlnaButton.kt`): SSDP (multicast + /24 unicast) discovery, AVTransport
  `SimpleBasePlayer` swapped in as the MediaSession's player. CastServer gained DLNA headers; `castMimeOf`
  and `lanAddress` shared. See [[player-engine]].
- **Locker** (`local/Locker.kt`, `ui/LockerScreen.kt`): app-private storage behind the screen lock, copy-then-
  system-delete moves, no history. New `USE_BIOMETRIC` permission. See [[media-tools]].
Tests: `DlnaTest` (5), `MediaToolsTest` (2) green. Device behaviour not yet tested. Branch MediaTools, uncommitted.

## [2026-12-16] fix | IPTV channel lists in Network stream

Free-TV/IPTV's `playlist.m3u8` failed with Media3's "Input does not start with the #EXTM3U header": its
`#EXTM3U` line carries `x-tvg-url="…"`, and `HlsPlaylistParser.checkPlaylistHeader` wants a line break right
after the tag. The file is also not one stream but 2,190 channels. `data/IptvPlaylist.kt` now reads .m3u/.m3u8
links from the sheet first and shows the channels (search by name/group); real HLS (any `#EXT-X-` tag) plays as
before. See [[data-integrations]]. Tests: `IptvPlaylistTest` (2); real list parsed to 2,181 http channels.

## [2026-12-16] fix | Channel picker Back, stuck player errors

- Back from a channel now lands on the channel list: the sheet stays open under the player, and its state
  (`network`, list URL, filter) is `rememberSaveable` because MainActivity (no `configChanges`) is recreated
  after a landscape video. `IptvPlaylist.cached` restores the parsed list without a second download.
- Player error card: cleared on `onPlayerErrorChanged(null)` (Play after an error re-prepares), and has a
  close button. `ERROR_CODE_BEHIND_LIVE_WINDOW` (live stream stalled past its window) now rejoins the live
  edge (`seekToDefaultPosition()` + `prepare()`) instead of showing an error.

## [2026-12-16] feature | Website in `website/`

A static landing page and privacy-policy page for MACP, built in this repo so it shares the wiki. No build
step and no database (downloads go to GitHub `releases/latest`; Supabase not needed). Concept: the app's
sources as channels on a pixel-art TV pinned beside a TV-guide listing; the remote, digit keys and scrolling
tune it. Pixel art comes from `website/tools/sprites.mjs` (writes `img/*.svg`). `privacy.html` is converted
from `docs/privacy-policy.md`, so the two must change together. Checked with the design skill's inspector at
1440/768/390 (0 FAIL; brand violet/cream and the illustration-only imagery allowed on purpose). See [[website]].

## [2026-12-16] change | Website recoloured to navy and cornflower blue

Owner asked to follow the colour pattern of their pixel-garden reference: navy ink and cornflower/sky blues
on off-white instead of the logo's gold and violet. Tokens in `website/css/site.css` renamed to match
(`--blue`, `--sky`, `--accent`…), sprite palette in `website/tools/sprites.mjs` swapped and `img/*.svg`
regenerated, primary buttons now dark blue with paper text. Inspector at 1440/768/390: 0 FAIL. See [[website]].

## [2026-12-16] change | Website: the TV becomes a tablet

Owner asked to replace the hero TV with a phone or tablet. A landscape tablet was chosen because the existing
26×19 screen pictures fit its screen unchanged. `tools/sprites.mjs` draws `tablet.svg` (slim bezel, rounded
corners, side camera, no stand: with a stand it read as a desktop monitor); screen sprites renamed `tv-*` →
`screen-*`; the TV-only static flash and CRT scanlines removed; copy now says sources instead of channels.
The on-screen label is screen-reader-only (the Now playing bar shows the name). Inspector: 0 FAIL. See [[website]].

## [2026-12-18] feature | "Haze" glass theme with cover tint (clean room)
**Provenance.** Built only from `D:\Savad\MyownMusicPayer\CLEANROOM_SPEC.md` section 1, by a session that never
opened, listed or searched the decompiled MinioS code (`decompiled_*`) or its APK, never looked at the app, and used
only public Android/Compose docs plus MACP's own code. The spec's numbers were treated as rough ranges; every value
below is our own pick. Our name ("Haze"), our icons (Material Rounded, already in the app), our font (Montserrat).

**What.** New `AppTheme.HAZE` (appended, so saved ordinals keep their meaning). `Palette` gained `Sheet`, `Dialog`
(default to `Panel`/`PanelHigh`, so Cinema and Box office are unchanged) and `Backdrop` (non-null = glass). Every
sheet/dialog/menu `containerColor` moved to `Cinema.Sheet`/`Cinema.Dialog` (mechanical token swap across ~20
files) so they stay solid when `Panel` is see-through. `Modifier.stage()` for page roots, `hazeBackdrop` and
`artTint` in Theme.kt; Now Playing tint in `MusicPlayerScreen`; wallpaper blur in `PlayerActivity.showWallpaper`
(music only; video keeps the opaque window). See [[ui-compose]] "Glass theme".

**Values we chose.**
- Stage `#1B212B`; backdrop slate `#283140` (no cover); Text `#F6F8FB`; TextDim `#A7B2BF`; Accent fill `#F1F5F9`,
  accent text `#E4EEF6`, ink on accent `#111821`; Danger `#FF7A70`.
- Surfaces: Panel white α 0x14 (~8%), PanelHigh α 0x2B (~17%), Line α 0x1F (~12%); Sheet `#F61A2029` (~96%),
  Dialog `#FA1F2630` (~98%). No tonal elevation; 1 dp `Line` border on the Now Playing cover.
- Backdrop gradient: tint at 0 → tint×0.56 at 0.42 → tint×0.13 at 1; white radial glow α 0.085 centred at
  (20% w, 5% h), radius 0.72 × the longer side.
- Cover tint: 12×12 downscale on `Dispatchers.Default`, average → HSV, saturation ×1.25 capped 0.46, brightness
  fixed 0.36; animates over 650 ms, FastOutSlowIn.
- Wallpaper blur (API 31+, `isCrossWindowBlurEnabled` + listener): radius 90 px, window veil `#9E0B0E13` (~62%),
  gradient drawn at α 0.62 over it.

Verified: `assembleDebug` OK, `ArtTintTest` 3/3 pass, installed on the A142 (`adb install -r` Success). The owner
then tested it by hand on the A142 (theme pick, per-song tint, sheets, video unaffected): all fine. The A142 reports `mBlurEnabled=false` (no SurfaceFlinger background
blur), so it shows the opaque-gradient fallback; the wallpaper-blur path is untested on any device.

## [2026-12-18] feature | Frosted bottom dock on Haze
Owner asked for the bottom menu bar to be more blurred on the Haze theme. The dock (`PillNavBar`) was 8% white over
the page, so content showed sharp through it. Now, on a glass theme, the page (`AppShell` tabs, Telegram tabs) is
recorded into a `GraphicsLayer` (`recordPage`/`rememberPageLayer` in Theme.kt) and the dock draws that layer, offset to
its own position, with a 24 dp `BlurEffect` (TileMode.Clamp) and a 50% `Stage` veil, under the existing Panel fill and
hairline. Built from public Compose docs (GraphicsLayer record/drawLayer, RenderEffect); values ours. Cinema and Box
office unchanged. Verified: `assembleDebug` OK, installed on the A142; on-screen look not yet checked by the owner.

## [2026-12-18] feature | "Eclipse" true-black theme and denser music lists (clean-room spec §1 extras)
Owner asked to finish section 1's optional extras. Same provenance as the Haze entry: `CLEANROOM_SPEC.md` only,
values ours. **Eclipse** (`AppTheme.ECLIPSE`, appended): Stage `#000000`, Panel white α 0x17 (~9%), PanelHigh α 0x29
(~16%), Line α 0x24 (~14%), accent `#F4F4F6` with ink `#0A0A0C`, Text `#F7F7F8`, TextDim `#9C9CA4`, Danger `#FF6E66`,
solid Sheet `#0E0E10` / Dialog `#151518`, no `Backdrop` (pages stay pure black, so the player keeps the blurred-cover
look). New `Palette.seeThrough` (Panel has alpha) now gates no-elevation and the frosted dock, so Eclipse's dock frosts
too; `glass` still gates backdrop/tint/wallpaper. **Music lists**: songs, playlists and artists use
`ListRow(dense = true)` (one-line 13 sp SemiBold title, 3 dp padding) with 46 dp covers, in every theme; chips and
buttons were already pills and radii already 10-16 dp, so unchanged. Verified: `assembleDebug` OK, `app.macp.ui.*`
tests 7/7, installed on the A142; on-screen look not yet checked by the owner.

## [2026-12-18] feature | Now Playing as a sheet over the shell (clean-room spec §2)
**Provenance.** Built from `CLEANROOM_SPEC.md` section 2 only, by the same session that never opened the decompiled
MinioS code or its APK; public Compose/AndroidX docs plus MACP's own code. Values ours.

**What.** The Music tab's mini-player used to start `PlayerActivity` (a new window plus the system transition) just
to show Now Playing. Now `AppShell` hosts `NowPlayingSheet` (MusicScreens.kt): `MusicPlayerScreen` in a full-screen
sheet that slides up on a spring (damping 0.86, stiffness 380), follows a vertical drag (closes on a fling over
1800 px/s or past a third of the height), darkens the page behind up to 60%, rounds its top corners (24 dp) while
moving, and follows predictive back (sinks up to 20% of the height, then closes; a cancelled gesture springs back).
Used `Animatable` + `draggable` rather than `AnchoredDraggable` (the spec's suggestion): two anchors only, and it
avoids the API churn of `AnchoredDraggableState` across Compose versions. The sheet has its own `MediaController`
and a music-only `SheetHost`. Outside the shell (`LocalOpenNowPlaying` null) the mini-player still opens the
player screen. **Not changed:** tapping a song in a list still starts `PlayerActivity`, which builds the playlist.
**Limits:** sleep timer / A-B loop end when the sheet closes; no Telegram download progress or Jellyfin progress
reports from the sheet. Verified: `assembleDebug` OK, installed on the A142; gestures not yet tried by the owner.

## [2026-12-18] feature | Lyrics in Now Playing (clean-room spec §3)
**Provenance.** Built from `CLEANROOM_SPEC.md` section 3 only, by the session that never opened the decompiled MinioS
code or its APK, plus LRCLIB's own public API docs (lrclib.net/docs.md) and Media3 class signatures. Values ours.

**What.** New **Lyrics** tool (fifth in the tools row; tools narrowed 76 → 64 dp so five fit a 360 dp phone) opens a
sheet. Sources in order: the file's tags (new `PlaybackService.currentTags()`), a same-name `.lrc` file, then LRCLIB.
Synced lyrics highlight the current line, auto-scroll (not while the listener scrolls) and seek on tap; credit
"Lyrics: LRCLIB (lrclib.net)". **Values chosen:** title overlap ≥ 0.6, artist ≥ 0.5 (shared words over the longer
side), length within 8 s (LRCLIB itself allows ±2 s on `/api/get`, so `/api/search` is the fallback), misses re-asked
after 14 days, User-Agent `MACP/<version> (Android media player)` (LRCLIB asks clients to name themselves; no homepage
URL added, to keep the owner's GitHub handle out of every request: add one if wanted). Not done: lyrics.ovh fallback
(plain only, unreliable), SYLT binary synced frames, LRC `[offset:]`. **Privacy:** LRCLIB row added to
`docs/privacy-policy.md` and `website/privacy.html` (effective date left to the session editing those files);
`docs/user-guide.md` Music section updated. Verified: `assembleDebug` OK, all 71 unit tests pass (`LyricsTest` 5/5),
installed on the A142; not yet tried on screen by the owner.

## [2026-12-18] feature | Fuzzy search for romanised Indian names (clean-room spec §7)
**Provenance.** Built from `CLEANROOM_SPEC.md` section 7 only, by the session that never opened the decompiled MinioS
code or its APK. Folds and thresholds ours.

**What.** New `data/Fuzzy.kt`: `fold` (NFD, accents off, lower case; zh→l, ck→k, ee→i, oo→u, sh/ch/th/dh/bh/kh/gh/ph →
s/c/t/d/b/k/g/p, w→v, z→j, q→k, repeated until stable, doubled letters single), `grade` (EXACT field == query >
CONTAINS > SIMILAR: each typed word is a word's start or within 1 edit (4+ letters) / 2 edits (8+) of it or its start,
for ≥ 3/5 of the words), `filter` (best grade first, ties keep order). Used by the Music tab's search (now `remember`ed
per query) and, from the Android Auto change, by the car's search and voice "play X". Verified: 78/78 unit tests
(`FuzzyTest` 3/3), `assembleDebug` OK, installed on the A142; not yet tried on screen.

## [2026-12-18] feature | Android Auto browsing (clean-room spec §4)
**Provenance.** Built from `CLEANROOM_SPEC.md` section 4 only, by the session that never opened the decompiled MinioS
code or its APK, plus Media3 1.11.1 class signatures (javap) and our own code. Tree and values ours.

**What.** `PlaybackService` now extends `MediaLibraryService` with `CarLibrary` as the library callback; manifest adds
the browse actions and the `automotive_app_desc` meta-data. Tree: Recently played (cap 100), Playlists, Albums,
Artists, All songs, Radio favourites (unlocked only); "Play all" heads each song list; list content style; pages
honour the car's page size. Search and voice "play X" use `Fuzzy` (a playlist graded CONTAINS or better, else the
matching songs). Locker files never appear (MediaStore only). Reused: `albums()`/`artists()` from MusicScreens (made
internal). Not done: album art in lists, history for car plays, Telegram downloads.
Verified: 78/78 unit tests (`CarTreeTest` 4/4), `assembleDebug` OK, installed on the A142, the phone lists
PlaybackService as a MediaBrowserService; not yet tried in a car or the Desktop Head Unit.
