---
tags: [entity, ui, compose]
sources: [app/src/main/java/app/macp/ui, app/src/main/java/app/macp/player/PlayerControls.kt, app/src/main/java/app/macp/player/MusicPlayerScreen.kt, app/src/main/java/app/macp/player/PlayerActivity.kt]
updated: 2026-12-18
---

# UI / Compose (`app.macp.ui` + player screens)

Single-activity Jetpack Compose + Material3. **No Navigation component, no
ViewModels, no Coil.** Plain Compose state + `produceState`/`collectAsState` over
global singletons (`Store`, `Telegram`, `MediaLibrary`, `Settings`, `AudioFx`).

## Navigation

- `AppShell` (AppShell.kt:91) — `MainTab` enum + `when(tab)` dispatch;
  `rememberSaveable selected`; `telegram` flag gates `TelegramSection`.
- `TelegramRoot` (TelegramRoot.kt:94) — nested shell, HOME/CHATS/SEARCH/LIBRARY;
  nullable `openChat`/`sheetItem` select screens; `PillNavBar` animates in the
  draw phase (no recomposition).
- `Pager<C>` (MediaGrid.kt:65) — `@Stable` cursor-paging holder; `LiveMessages`
  prepends/removes from the TDLib update flow.
- Screens are one file per tab: `LocalScreens` (Video/Browse), `MusicScreens`,
  `LibraryScreens`, `JellyfinScreens`, `MoreScreen`, `DropItScreen`; Telegram
  screens in `Screens.kt`; shared tiles in `Components.kt`.
- **Now Playing sheet** (MusicScreens.kt `NowPlayingSheet`): tapping the Music tab's mini-player opens Now
  Playing over the shell instead of starting `PlayerActivity`. `AppShell` provides `LocalOpenNowPlaying`
  (null elsewhere → the mini-player falls back to `PlayerActivity.openCurrent`). The sheet is an `Animatable`
  offset on a spring with a vertical `draggable` (fling or a third down closes), a darkening scrim, and a
  `PredictiveBackHandler` that sinks it with the gesture. It has its own `MediaController` and a music-only
  `SheetHost : PlayerHost` (video members inert). Starting a song from a list still opens `PlayerActivity`, which
  builds the playlist. Limits: the sleep timer / A-B loop die when the sheet closes (they live in
  `MusicPlayerScreen`); no Telegram download progress or Jellyfin progress reports from the sheet.
- Multi-select (Video grid, Browse `FileBrowser` + `NetworkBrowser`) shares one
  pinned `SelectionBar` (a Column above the list, not a scrolling item): Drop It /
  Hide / Delete. Long-press enters it. Hide writes `Settings.excludedFolders`
  (local paths **and** network URIs); hidden items drop out of Browse and the
  media lists (`LocalMedia.isExcluded`, exact-or-parent) and are unhidden in
  More → Hidden folders.

## Image loading (hand-rolled, four loaders)

Each is a `@Composable` with a `remember`-seeded state + `LaunchedEffect` decode:
`TdImage` (TDLib), `NetThumb` (SMB/FTP/SFTP frames via `MediaMetadataRetriever`,
`Semaphore(2)`), `WebImage` (HTTP via `HttpURLConnection`), `LocalThumb`
(on-device). Each keeps an in-memory `LruCache<ImageBitmap>`; NetThumb/WebImage
add a SHA-1 disk cache; negative-result `HashSet`s avoid retrying misses.
`SponsoredAds` renders **text only** (no image).

## State

Global singletons + `Store.version: StateFlow<Int>` (bumped per write) drive
re-query via `produceState(..., version)`. Theme: four dark palettes the user picks in More → Appearance,
`AppTheme.CINEMA`, `AppTheme.SEATS` ("Box office"), `AppTheme.HAZE` ("Haze") and `AppTheme.ECLIPSE` ("Eclipse",
true black for OLED: Haze-style see-through white surfaces, flat `#000` pages, no backdrop), stored as the `Settings.theme`
ordinal (append new entries, never reorder). Every call site reads `Cinema.X`.

## Glass theme ("Haze")

A `Palette` with `Backdrop` set is a glass theme (`Palette.glass`). Built 2026-12-18 from the clean-room spec only
(see [[log]]); the values are ours.

- **Surfaces:** `Panel`/`PanelHigh`/`Line` are white at low alpha (~8 / ~17 / ~12%), so cards and chips are
  see-through over the backdrop. Accent is soft white with dark ink on it. No tonal elevation (`surfaceTint`
  transparent); depth comes from hairlines.
- **Sheets and dialogs stay solid:** every `containerColor` uses `Cinema.Sheet` (bottom sheets) or `Cinema.Dialog`
  (dialogs, menus), and the scheme's `surfaceContainer*` map to them. They default to `Panel`/`PanelHigh`, so Cinema
  and Box office look unchanged. **New sheets/dialogs must use these, not `Panel`/`PanelHigh`**, or they turn
  see-through on Haze.
- **Backdrop:** page roots (`AppShell`, `TelegramRoot`) use `Modifier.stage()`: flat `Stage`, or on glass
  `hazeBackdrop` (vertical fall tint → near-black plus a faint top-left white glow, painted in `drawBehind` so an
  animating tint never recomposes).
- **Now Playing tint:** `MusicPlayerScreen` (stacked layouts) downsizes the cover to 12×12 on
  `Dispatchers.Default`, `artTint` keeps the average's hue, lifts saturation ×1.25 capped at 0.46, fixes brightness
  at 0.36; the colour animates over 650 ms (FastOutSlowIn). No cover → the theme's slate `Backdrop`. Immersive layout
  still uses the cover itself. Check: `ArtTintTest`.
- **Wallpaper blur (Android 12+):** `PlayerActivity.showWallpaper` makes the window translucent, adds
  `FLAG_SHOW_WALLPAPER`, a ~62% dark veil and `setBackgroundBlurRadius(90)`, only while audio-only, not in PiP, on a
  glass theme and while `isCrossWindowBlurEnabled` (tracked by `addCrossWindowBlurEnabledListener`, since battery
  saver turns blur off). Video always gets the opaque black window back.
- **See-through vs glass:** `Palette.seeThrough` (`Panel` has alpha) drives no tonal elevation and the frosted dock;
  `Palette.glass` (`Backdrop` set) adds the lit backdrop, cover tint, wallpaper blur and cover hairline. Haze is
  both; Eclipse is see-through only.
- **Frosted dock:** `PillNavBar(page = ...)` with see-through panels draws the page under it blurred (24 dp `BlurEffect`, Clamp)
  under a 50% `Stage` veil. The page is recorded once with `Modifier.recordPage(rememberPageLayer())` (a
  `GraphicsLayer`; the dock re-draws the same display list, so scrolling updates it without re-recording). The bar
  must sit outside the recorded Box. Android 11 and older: no blur, just the veil.

Music search (songs, albums, artists, playlists) runs through `Fuzzy.filter` (data/Fuzzy.kt): accents stripped,
romanised spellings folded (zh→l, aspirates sh/ch/th/dh/bh/kh/gh/ph → one letter, ck→k, ee→i, oo→u, w→v, z→j, q→k,
doubled letters single), graded exact > contains > similar (a typo per 4+ letters, two per 8+, or 3/5 of the words),
best first; remembered per query. Check: `FuzzyTest`.

Music lists (songs, playlists, artists) use `ListRow(dense = true)`: one-line 13 sp SemiBold title, 3 dp row padding,
46 dp covers (`RowArt`), in every theme. Other `ListRow` callers keep the roomier default.

## Seasonal effects (hidden extra)

`SeasonalBox` (Seasons.kt) is the root Box of `AppShell` and `TelegramSection`. Once a code unlocks it
(`data/Unlocks.kt`, More → Redeem code) and the switch is on, it draws season particles that settle on
`Modifier.ledge()` top edges (cards, nav pill) and react to taps and scrolls. When it's off it's a plain Box and
`ledge()` does nothing. New card types should add `.ledge()` to their artwork box.

## Internet radio (hidden extra)

Code `iradio` unlocks `Unlock.RADIO`; with its More switch on, the Music tab shows a **Radio** chip that swaps in
`RadioPage` (RadioScreens.kt). Stations come from `data/RadioBrowser.kt` and play via
`PlayerActivity.intent(..., live = true)`, which marks them `isRadio()` so they bypass disk read-ahead and history.
The chip sits below the file-access gate, so without file permission the Radio chip isn't reachable.

## Hotspots (see [[synthesis/optimization-targets]])

Dominant compounding issue on the Telegram grid: `MediaItem`/`ChatItem` are
Compose-**unstable** (carry `TdApi.File?` + `ByteArray?`, no `@Immutable`), so
cards never skip (Library.kt:13-57); `MediaActions` is rebuilt on a 2 s download
poll (TelegramRoot.kt:103-118) forcing the whole grid to recompose; `TdImage`
decodes the mini-thumb JPEG in a `remember` on the **main thread**
(TdImage.kt:38). Also: uncached `filter`/map-merge in `VideoTab`
(LocalScreens.kt:166-173), whole-tree `version++` + 250 ms polls in the player
screens (MusicPlayerScreen.kt:110-127, PlayerControls.kt:146-158), unkeyed
`QueueSheet` reading the player per item.

Already good: most lists are keyed, `derivedStateOf` paging, off-main decodes in
the non-Td loaders, draw-phase nav animation.
