---
tags: [entity, player, media3]
sources: [app/src/main/java/app/macp/player, app/src/main/AndroidManifest.xml]
updated: 2026-12-18
---

# Player engine (`app.macp.player`)

Media3/ExoPlayer core. One player, owned by `PlaybackService`; `PlayerActivity`
is a remote via `MediaController`. See [[architecture]].

## Pieces

- **PlaybackService** — builds/owns `ExoPlayer` (+`CastPlayer`), `MediaSession`,
  the renderers factory (injects `EqualizerProcessor`, forces dav1d/ffmpeg),
  `PlayableFirstLoadControl`, and drives read-ahead on item transitions
  (PlaybackService.kt:37-139).
- **PlayerActivity / PlayerHost** — intents → `buildItem` (tgmsg:// / jellyfin://
  rewrite, sidecar subtitle scan, `MediaId`=URI history key,
  PlayerActivity.kt:229-342); pre-registers read-ahead + warms TDLib head.
- **RoutingDataSource** — per-`open()` scheme switch to the right delegate
  (RoutingDataSource.kt:25-40). The `Factory` decides nothing.
- **DataSources** — `TdlibDataSource` (GetFile + DownloadFile + poll
  prefix-size), `HttpStreamDataSource` (plays from the filling read-ahead file),
  `SmbDataSource` (1 MiB chunk cache), `FtpDataSource`, `SftpDataSource`
  (16-deep read-ahead stream).
- **StreamCache / HttpDownload** — disk read-ahead for progressive http: one
  daemon thread per URI, `Range` GETs, sparse `RandomAccessFile`, downloaded
  ranges persisted to a `.ranges` sidecar, oldest-first trim to `cacheLimitGb`.
  Live streams (`isLiveStream`: plain 200, no length, i.e. internet radio) throw `LiveStreamException`;
  `RoutingDataSource` catches it and plays the URI from `plainHttp` instead, and `readAhead` skips it after.
  Radio-page stations never get here: they're tagged `isRadio()` and skip read-ahead up front.
- **PlayableFirstLoadControl** — `LoadControl` delegate that keeps loading past
  the byte target until enough *duration* is buffered, so video-only byte fills
  don't stall playback.
- **EqualizerProcessor / AudioFx / EqualizerSheet** — 10-band RBJ peaking EQ as a
  `BaseAudioProcessor` in the sink; `AudioFx` holds the volatile `Eq` snapshot
  (swapped whole) + `LoudnessEnhancer` boost. Unit test:
  `app/src/test/java/app/macp/player/EqualizerProcessorTest.kt`.
- **CuelessMatroskaExtractor** — gives Cue-less MKVs a guessing seek map.
- **CastServer / CastItemConverter / CastTracks** — per-session LAN HTTP server
  streaming phone-only sources to Chromecast; SRT→WebVTT on the fly. Media responses
  also carry the DLNA `transferMode`/`contentFeatures` headers (DLNA TVs need them).
- **Dlna / DlnaPlayer / DlnaButton** — DLNA casting (2026-12-15), see below.
- **SubtitleFinder / SubtitleProviders** — VLSub-style online subtitles across four
  providers (`OnlineSubtitles`=OpenSubtitles hash+name, `SubdlProvider` title→ZIP,
  `WyzieProvider` TMDb/IMDB id via `Tmdb`, `SubvaultProvider` gestdown TV-only).
  `applicable(q)` filters the pool; auto-find = random+fall-through, search = merge
  all. User-triggered only (free API credits); picks cached 30 days and re-attached
  on replay with no network (`PlayerActivity.reattachCachedSubtitle`). UI in
  `OnlineSubtitleSection` (PlayerControls).

## Android Auto browsing (2026-12-18)

`PlaybackService` is a `MediaLibraryService`; its session is a `MediaLibrarySession` whose callback is `CarLibrary`
(CarLibrary.kt). Manifest: the service also answers `androidx.media3.session.MediaLibraryService` and
`android.media.browse.MediaBrowserService`, and `<meta-data com.google.android.gms.car.application>` points at
`res/xml/automotive_app_desc.xml` (`uses name="media"`). Access is still `onGetSession` (own app or trusted controller).
- Tree: Recently played (history ∩ songs, 100), Playlists, Albums, Artists, All songs, Radio favourites (only while
  Internet radio is unlocked). Song lists start with "Play all". Plain list style, no cover art in lists.
- Only MediaStore songs (`LocalMedia.songs`, cached 60 s) are listed, so Locker files never appear; playlist paths
  missing from MediaStore drop out.
- Ids: `<list>\u001F<path|station uuid|*>` (`CarTree.entry/split`). `onSetMediaItems` turns a picked entry into its
  whole list from that song (resuming like the player); a voice query (empty id + `requestMetadata.searchQuery`)
  becomes `CarTree.voice` (a playlist graded `Fuzzy.CONTAINS` or better, else the matching songs). Car search and
  voice use `data/Fuzzy.kt`, the same romanised-name matcher as the Music tab's search. Items that already carry a
  URI (the app's own screens) pass straight through to Media3's defaults.
- tails: car plays aren't written to history (the player screen does that); no album art in lists. Check: `CarTreeTest`.

## Lyrics (2026-12-18)

`Lyrics.find` (Lyrics.kt), asked by Now Playing's **Lyrics** tool (`LyricsSheet` in MusicPlayerScreen.kt), takes the
first source that has lyrics:
1. **Tags** via `PlaybackService.currentTags()` (the ExoPlayer's `Format.metadata`; tags don't cross to a
   `MediaController`). Media3 1.11 has no USLT parser, so MP3 `USLT` arrives as a `BinaryFrame` decoded by `usltText`;
   MP4 `©lyr` is a `TextInformationFrame("USLT")`; also `TXXX` LYRICS/UNSYNCED LYRICS and Vorbis `LYRICS`.
2. **Sidecar** `Song.lrc` / `Song.LRC` beside a `file://` song.
3. **LRCLIB** (`/api/get`, then `/api/search`), only when the sheet opens and never for Locker songs or radio.
   Names are cleaned (`cleanTitle`/`cleanArtist`/`queryNames`); a record is accepted only if not instrumental,
   title words overlap ≥ 0.6, artist ≥ 0.5, and length within 8 s; synced beats plain. Results and misses are
   cached in `cacheDir/lyrics/<sha1(mediaId)>` (empty file = miss, re-asked after 14 days); network errors aren't.
`parse` handles LRC (several stamps per line, info tags, word stamps) or plain text. Check: `LyricsTest`. The privacy
policy lists LRCLIB. `MetadataRetriever` isn't in the Media3 modules we ship (1.11), hence the service accessor.

## DLNA casting (2026-12-15)

For TVs without Chromecast. `Dlna.search` sends an SSDP M-SEARCH for MediaRenderer
both multicast **and unicast to every /24 address** (the home router drops multicast
between Wi-Fi clients, same as DropIt), keeps LAN answers whose LOCATION host is the
responder, and reads the description with regex (no XML parser → no XXE); the
AVTransport control URL must be on the same host. `DlnaPlayer` is a Media3
`SimpleBasePlayer` over AVTransport SOAP (SetAVTransportURI with DIDL-Lite, Play,
Pause, Seek REL_TIME, Stop; GetTransportInfo + GetPositionInfo polled each second,
calls serialised on one thread). `PlaybackService.playOnDlna(device)` swaps the
**session's** player (`MediaSession.setPlayer`) to it with the queue and position, so
every controller drives the TV; null swaps back to the phone's CastPlayer, paused.
Files reach the TV through `CastServer` like Chromecast; http(s) go as-is. Not yet:
subtitles, TV volume. Pure parts tested in `DlnaTest`.

## Jellyfin playback (2026-12-07)

All in `PlayerActivity`, fed by one `Jellyfin.playback(itemId)` call per item (cached) — see
[[data-integrations]].

- **Chapters** — `PlayerHost.chapters: List<Chapter>`: notches on `SeekBar`, the chapter name in the
  scrub label, a Chapters list in the options sheet, and the skip buttons step chapters when there's
  no playlist.
- **Trickplay** — `SeekThumbs` keeps each sheet as JPEG bytes and decodes one tile with
  `BitmapRegionDecoder` (a full sheet would be ~23 MB); shown above the bar while dragging.
- **Server subtitle files** — external text `MediaStreams` become `SubtitleConfiguration`s: the first
  item before it plays, the rest of the queue in the background (`serverSubtitles`).
- **Transcode fallback** — `onTracksChanged` → `transcodeIfUndecodable`: when no audio or no video
  track passes `isTrackSupported` (DTS/TrueHD aren't in the bundled FFmpeg), or a decoder fails, the
  item's URI is swapped for `Jellyfin.transcodeUrl` (progressive MKV; the 12.4 server has no HLS).
  It can't seek, so `TranscodeAwarePlayer` (a `ForwardingPlayer` given to the controls and to
  `saveProgress`) adds the start offset and turns seeks into a new transcode after a 400 ms debounce.
  Transcode URLs skip `StreamCache` read-ahead (no byte ranges). Notification/lock screen show the
  transcode's own clock (`tails:`).
- **Reports** — `trackJellyfinItem` / `reportJellyfin`: STARTED on a new item, PROGRESS every 10 s, on
  pause/play and per checkpoint, STOPPED on moving on, at the end, on closing; one play session id per
  item, shared with its transcode. Tied to the screen: background play after it closes isn't reported.
- **Recomposition** — `Live { }` (PlayerControls.kt) puts position readers in their own scope, so the
  250 ms tick redraws only the bar and times (OPT-6, part).

## Hotspots (see [[synthesis/optimization-targets]])

Read-ahead range store is O(n log n)+alloc per 128 KB write and O(n) per 40 ms
poll (StreamCache.kt:264-293, HttpStreamDataSource.kt:55-80); `.ranges` re-read
and rewritten per file × fragmentation; blocking poll loops on loader threads
(TdlibDataSource.kt:111-139, self-flagged); per-sample `ByteBuffer` calls on the
audio thread (EqualizerProcessor.kt:60-75); CastServer per-request DataSource +
in-memory VTT + unbounded thread pool.
