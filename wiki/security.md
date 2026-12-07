---
tags: [security]
sources: [app/src/main/AndroidManifest.xml, app/src/main/java/app/tgplayer/local/DropIt.kt, app/src/main/java/app/tgplayer/player/CastServer.kt, app/src/main/java/app/tgplayer/player/PlaybackService.kt, app/src/main/java/app/tgplayer/player/PlayerActivity.kt, app/src/main/java/app/tgplayer/data/Jellyfin.kt, app/src/main/java/app/tgplayer/data/SecretBox.kt, app/src/main/java/app/tgplayer/data/Settings.kt, app/build.gradle.kts]
updated: 2026-12-02
---

# Security

Attack-surface review, 2026-11-28. **No must-fix issues open.** Earlier fixes: the five must-fixes of
the 2026-11-27 audit and the SSRF-via-redirect fix in `StreamCache.open()` (f0fe5e9) — see [[log]].

## Checked and sound

| Surface | Why it holds | Where |
|---|---|---|
| Stored secrets | Jellyfin token + drive passwords encrypted at rest (AES-256-GCM, AndroidKeyStore) via `SecretBox`; TDLib login in app-private storage; `allowBackup="false"`; nothing sensitive logged | `SecretBox.kt`, `Settings.kt`, AndroidManifest.xml |
| App lock | salted PBKDF2, constant-time compare | `TelegramLock.kt` |
| TLS | no trust-all TrustManager / HostnameVerifier anywhere | grep, whole app |
| SQL | bound parameters | `Store.kt` |
| Drop It receiver (LAN HTTP) | site/link-local peers only; only while the screen is open; user Accept + random 128-bit token; `safeName` strips folders/dots (tested in `DropItTest`); exact sizes; 30 s timeouts; header and body caps | `local/DropIt.kt` |
| Cast server (LAN HTTP) | random 128-bit token per session, LAN address only, serves only registered entries (no request paths) | `player/CastServer.kt` |
| SFTP | host key pinned on first use (TOFU) | `NetworkDrives.kt` |
| API keys | XOR-masked in BuildConfig, not plain text in the APK (obfuscation only — see [[licensing-patent-risk]]) | `app/build.gradle.kts`, `Secrets.kt` |
| Public discovery | none: Telegram search covers joined chats only | `data/Library.kt` |

## Fixed 2026-11-28

- **Jellyfin cleartext downgrade.** A scheme-less address used to fall back to http silently when https
  didn't connect, so an on-path attacker could block https and read the password + token. Now https
  only; `Jellyfin.httpsUnreachable` → `NoHttps`, and the sign-in sheet asks "Sign in without
  encryption?" before retrying with an explicit `http://`. Test: `JellyfinTest`.
- **Media session open to every app.** `onGetSession` returned the session to any controller, so any
  installed app could read what's playing (titles from private chats) and control playback. Now only
  this app and `ControllerInfo.isTrusted` controllers (system, MEDIA_CONTENT_CONTROL, notification
  access). Lock screen / shade / Bluetooth use the platform session and are unaffected.
- **Exported player trusted internal extras.** `PlayerActivity` (exported for "Open with") read its
  private extras (Telegram chat/message, playlist, open-only) from any app. Now every in-app intent
  carries `Settings.playerIntentKey` (random, app-private, survives restarts); `dropForeignExtras`
  clears extras on any intent without it, leaving only the VIEW data URI.

## Changed 2026-12-02

- **Secrets encrypted at rest.** The Jellyfin access token and network-drive passwords were in plain
  app-private prefs (readable on a rooted phone, from a dumped backup, or via `adb run-as` on a *debug*
  build). Now encrypted with an AES-256-GCM key held in the AndroidKeyStore (`SecretBox`), applied
  transparently at the `Settings.jellyfinJson` / `Settings.networkDrivesJson` boundary — call sites
  unchanged. Pre-existing plaintext values are read as-is and re-encrypted on the next write (marker
  prefix `enc1:`). Limits: protects data **at rest** only — root at runtime can use the key, and an
  update signed with the debug key runs as the same app and reads it anyway (see the signing-key item
  below, which dominates). The same `SecretBox` will hold the Google Drive token. Verified: compiles;
  the encrypt/decrypt round-trip is device-only (no AndroidKeyStore on the JVM) — sign in, force-stop,
  reopen.

## Open (owner decisions / accepted)

- **Release signed with the debug key** (`app/build.gradle.kts` release `signingConfig`). Anyone
  with that keystore (password `android`) can sign an update that installs over users' copies and reads
  the app's data, including the Telegram login. Needs a real release key — owner's decision; users
  reinstall once. Since 2026-12-07 the build takes one from `local.properties` (`release.storeFile`,
  `release.storePassword`, `release.keyAlias`, `release.keyPassword`); with none set it still falls back
  to the debug key, so this stays open until the owner creates the key.
- **Jellyfin token in URLs** — the direct-play and transcode stream URLs carry `api_key` (the player's
  HTTP stack can't add the auth header). They live only in the player's `localConfiguration`, never in
  history (`mediaId` is `jellyfin://item/<id>`). Trickplay sheets and API calls use the header; the
  subtitle stream route needs no token, so its URL has none.
- **Accepted:** TDLib database unencrypted (app sandbox protects it unless rooted;
  `databaseEncryptionKey` tails note in `Telegram.kt`); `usesCleartextTraffic` on for home media
  servers; FTP is plain by protocol (FTPS offered).
