# Wiki index

LLM-maintained knowledge base for MACP. The AI owns these pages; the human
reads them. See `AGENTS.md` for the rules, `log.md` for history.

## Core

- [[overview]] — what MACP is: one player, many sources (phone, Telegram,
  SMB/FTP/SFTP, Jellyfin, web, Library).
- [[architecture]] — three OS components, owned Media3 player, hand-rolled
  Compose UI over globals; playback data flow and threading invariants.
- [[conventions]] — package layout, style, `tails:` comments, git/release flow.
- [[dependencies]] — toolchain, libraries, native ABIs, build facts for optimization.

## Entities

- [[player-engine]] — `app.macp.player`: Media3 core, routing, DataSources,
  read-ahead cache, equalizer, cast, extractors, subtitles.
- [[ui-compose]] — `app.macp.ui` + player screens: manual nav, four image
  loaders, state over globals, the four themes (incl. the "Haze" glass theme with cover tint and true-black "Eclipse").
- [[media-tools]] — Save as audio / Cut (Media3 Transformer → Music|Movies/MACP) and
  the Locker (private storage behind the phone's screen lock).
- [[data-integrations]] — persistence (SQLite/Prefs/files), TDLib, Jellyfin/TMDb
  HTTP, LAN drives, DropIt.

## Synthesis

- [[synthesis/optimization-targets]] — ranked, evidence-cited performance/size
  hotspots across all layers (drives the CodeOptimization work).

## Distribution

- [[fdroid-readiness]] — why the app isn't F-Droid-ready (prebuilt native blobs +
  the proprietary Google Cast dependency) and the two workstreams to fix it.
- [[security]] — attack-surface review: what's verified sound, what was fixed, what's open
  (release signing key).
- [[licensing-patent-risk]] — patent-pool audio decoders in the bundled FFmpeg
  (AC-3/E-AC-3 kept; dca/truehd/mlp + AAC dropped), FFmpeg LGPL, attribution, Telegram ToS.
- [[website]] — the public site in `website/`: static pages on Vercel, the pixel-TV concept,
  generated sprites, the privacy-policy page Play needs.

## Related (project memory)

LAN mDNS multicast is dropped by the router → DropIt uses UDP unicast.
