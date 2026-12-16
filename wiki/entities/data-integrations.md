---
tags: [entity, data, integrations, tdlib]
sources: [app/src/main/java/app/macp/data, app/src/main/java/app/macp/local, app/src/main/java/app/macp/Telegram.kt, app/src/main/java/org/drinkless/tdlib/Client.java]
updated: 2026-12-07
---

# Data & integrations (`app.macp.data` + `.local` + TDLib)

## Persistence (three mechanisms by data type)

- **SQLite** — `Store` (plain `SQLiteOpenHelper`, not Room; Store.kt:24). DB
  `library.db` v3; tables `saved`, `progress`, `history`, `playlist(_song)`. All
  access `suspend` on `Dispatchers.IO`; every write bumps
  `version: StateFlow<Int>` (Store.kt:28,247) so Compose re-queries.
- **SharedPreferences** — `Settings` (one `"settings"` file): scalar delegates
  + hand-serialized blobs (`recentUrls`/`libraryFolders` newline-joined;
  `networkDrivesJson`/`jellyfinJson`/`driveFilesJson` raw JSON). The secret-bearing
  ones (`jellyfinJson` token, `networkDrivesJson` passwords) are encrypted at rest via
  `SecretBox` (AES-256-GCM, AndroidKeyStore; `enc1:` marker, legacy plaintext auto-migrates
  on next write). `TelegramLock` uses a separate file; stores only a PBKDF2-HMAC-SHA256
  hash (150k iters) + lockout backoff.
- **Flat files + JSON** — `MediaLibrary` under `filesDir/library/`: `files.txt`
  (TAB `uri\tms\tname`), `matches.json`, `telegram.json` cursors, `tmdb/` cache.
  Catalog held as `MutableStateFlow<Catalog?>`; `Catalog` derives
  genres/metaByUri/recentlyAdded `by lazy` (Library.kt:56-72). `Library` is a
  thin read-model over a swappable `LibrarySource` (Telegram in prod, sample in
  debug).

## Integrations

- **TDLib** (`Telegram.kt`, `Client.java`) — one global client; one shared daemon
  thread for all clients; `onUpdate` on that thread only `tryEmit`s into a
  `SharedFlow` (buffer 64, DROP_OLDEST) — never blocks native. `send()` bridges
  callback→coroutine via `suspendCancellableCoroutine`; `TdlibDataSource` uses a
  blocking `runBlocking { send }` on its Media3 thread. DB unencrypted in
  `noBackupFilesDir/tdlib` (`tails:` noted).
- **Jellyfin playback API (2026-12-07)** — checked against the server's own `/api-docs/openapi.json`
  (12.4). `playback(id)` = `GET /Items/{id}` (returns all fields; no `fields` param) parsed by the pure
  `parsePlayback` into runtime, `Chapter`s, external text `JellyfinSubtitle`s and the smallest
  `Trickplay` set (tested in `JellyfinTest`). `subtitleUrl` → `/Videos/{id}/{id}/Subtitles/{i}/Stream.{fmt}`
  (anonymous); `trickplaySheet` → `/Videos/{id}/Trickplay/{w}/{n}.jpg` via the auth header;
  `transcodeUrl` → `/Videos/{id}/stream.mkv?static=false&videoCodec=copy|h264&audioCodec=copy|aac&startTimeTicks=…`;
  `report(PlayEvent)` → `POST /Sessions/Playing[/Progress|/Stopped]`. The old `DELETE /PlayingItems` is
  gone from 12.4 (it failed silently before). mediaSourceId is assumed equal to the item id.
- **Jellyfin / TMDb** — raw `HttpURLConnection` + `org.json`. TMDb has a 14-day
  SHA-1 disk cache (`cacheDir`), serves cache offline. TMDb funcs are **plain
  blocking** (callers must dispatch).
- **Network drives** — smbj (pooled `DiskShare`), commons-net FTP (per-op),
  sshj SFTP (pooled, host-key TOFU). All on `Dispatchers.IO`. `delete(uri, isDir)`
  removes files/folders (SMB `rm`/`rmdir(recursive)`; FTP/SFTP recurse by hand);
  `sizeOf()`/`openInput()` (self-closing per-protocol streams, reusing the
  data-source patterns) let DropIt send network files.
- **ServerDiscovery** — `NsdManager` Bonjour; pre-14 single-flight resolver
  serialized via a `pending` deque.
- **DropIt** — `ServerSocket` HTTP server on a cached thread pool + UDP /24
  unicast beacon on port 48662 every 2 s (multicast dropped by routers — see
  [[lan-mdns]] memory). MediaStore writes to `Download/Drop It`. Sends local
  (`file://` / content) **and** network files; `describe`/`send` branch on scheme
  and read network sources via `NetworkDrives.sizeOf`/`openInput`.
- **Cloud files (SAF)** — `CloudFiles` (`.local`): the Browse row "Cloud Drive" (`DriveScreen`)
  lists the device's cloud apps via `CloudFiles.providers()` — `queryIntentContentProviders`
  for `DOCUMENTS_PROVIDER` (needs the manifest `<queries>` entry on API 30+), each provider's
  roots queried via `DocumentsContract.buildRootsUri`, dropping `FLAG_LOCAL_ONLY` roots and the
  four AOSP local authorities so only real clouds remain. Tapping one launches the picker with
  `EXTRA_INITIAL_URI` set to that root (`CloudFiles.pickIntent` + `StartActivityForResult`).
  Picked files take a persisted read grant (`takePersistableUriPermission`), kept as `content://`
  URI + name in `Settings.driveFilesJson`; played through Media3's `DefaultDataSource` like any
  content URI (`RoutingDataSource` `else` branch). No OAuth/account/API key — deliberately the free
  path; in-app folder browsing would need the restricted `drive.readonly` scope + Google verification/CASA.
- **IPTV channel lists (2026-12-16)** — `IptvPlaylist` (`.data`): the Network stream sheet reads any
  `.m3u`/`.m3u8` link first (`HttpURLConnection`, 8 MB cap). Any `#EXT-X-` tag = real HLS → the player
  gets the link unchanged; otherwise its `#EXTINF` + http(s) entries become a searchable channel picker,
  each channel played `live = true` (no read-ahead/resume/history, like radio). Why: Media3's
  `HlsPlaylistParser.checkPlaylistHeader` needs a line break right after `#EXTM3U`, so lists like
  Free-TV/IPTV (`#EXTM3U x-tvg-url="…"`) failed with "Input does not start with the #EXTM3U header".

## Threading invariants

No `GlobalScope`; no `runBlocking` on Main; disk/net off Main; PBKDF2 on Default.

## Hotspots (see [[synthesis/optimization-targets]])

`NetworkDrives.all()` and `Jellyfin.server` re-parse their JSON on **every** file
op / poster (NetworkDrives.kt:82-89, Jellyfin.kt:56-59); TMDb lookups are
sequential blocking per item with per-title genre-file re-reads
(MediaLibrary.kt:187-202,306-322, Tmdb.kt:146-147); `MediaLibrary.build()` runs
twice per scan re-parsing everything (MediaLibrary.kt:173-174); the DropIt /24
sweep is a constant 2 s poll of ~254 hosts.
