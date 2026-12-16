---
tags: [entity, local, transformer, privacy]
sources: [app/src/main/java/app/macp/local/MediaTools.kt, app/src/main/java/app/macp/local/Locker.kt, app/src/main/java/app/macp/ui/MediaToolsUi.kt, app/src/main/java/app/macp/ui/LockerScreen.kt]
updated: 2026-12-15
---

# Media tools: Save as audio, Cut, Locker (2026-12-15)

Reached from the ⋮ in the Video tab's and Browse folders' selection bar
(`SelectionBar(tools = …)` in LocalScreens.kt); Cut also from a song's menu in Music.
Local phone files only (`LocalItem` with a path), not Telegram/network items.

## Save as audio / Cut — `MediaTools`
- Media3 **Transformer** (`media3-transformer`, same version as the rest of Media3):
  phone's own MediaCodec, no FFmpeg. `setRemoveVideo` for audio; `ClippingConfiguration`
  for a cut, with `experimentalSetTrimOptimizationEnabled` so a cut video is copied and
  only re-encoded up to the first keyframe.
- Output is **.m4a / .mp4, never .mp3** — Android has no MP3 encoder.
- Exported to `cacheDir/export`, then copied into `Music/MACP` or `Movies/MACP` via
  MediaStore (`publishToMediaStore`, IS_PENDING) — no storage permission, Android 10+.
- One batch at a time; `ExportStrip` (AppShell, above the tab bar) shows progress and
  Cancel. Runs without a foreground service (tails: may be killed in the background).
- Transformer pulled in Guava's annotation jars (findbugs, errorprone, j2objc,
  checker-qual): credited in `third_party_notices.txt` for `checkLicenseNotices`.

## Locker — `Locker` + `LockerScreen`
- Files live in `filesDir/locker` (app-private; invisible to gallery, other apps, USB).
- Opens behind the **phone's own screen lock** (platform `BiometricPrompt`,
  BIOMETRIC_WEAK | DEVICE_CREDENTIAL) — no app PIN, so nothing to forget and lose
  files over. Relocks on leaving and on app background (not while its video plays).
- Move in = copy + size check, then Android's delete dialog for the originals; a
  refused dialog removes the copies (`pending` survives recreation) — a file is never
  in neither place. Move out = `publishToMediaStore` to Movies/Music MACP, then delete.
- **Uninstall / Clear storage deletes locked files**: warned before the first move
  (`Settings.lockerNoticeAck`) and in the Locker header.
- Android 11+ only (needs `createDeleteRequest`). `PlayerActivity.saveProgress` skips
  history for locker files, so they never show in Continue watching.
