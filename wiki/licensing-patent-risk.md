---
tags: [distribution, legal, licensing, codecs]
sources: [app/src/main/jniLibs/arm64-v8a/libffmpegJNI.so, app/src/main/java/androidx/media3/decoder/ffmpeg, README.md, app/src/main/java/app/tgplayer/ui/SponsoredAds.kt]
updated: 2026-11-28
---

# Licensing & patent risk

**Status: analysis only, no code changed.** Engineering read, not legal advice — a
where-to-look list, not a ruling. Checked against the shipped binaries on 2026-11-28.

## Patented codecs (the real exposure)

The bundled FFmpeg (`libffmpegJNI.so`, built by `native/ffmpeg/build.sh`) ships software
**audio** decoders for patent-pool formats [verified with llvm-nm, 2026-11-28]:

| Decoder symbol | Format | Patent holder / pool | Status |
|---|---|---|---|
| `ff_ac3_decoder`, `ff_eac3_decoder` | Dolby Digital / Dolby Digital Plus | Dolby Labs | kept (feature) |
| `ff_truehd_decoder`, `ff_mlp_decoder` | Dolby TrueHD / MLP | Dolby Labs | kept (feature) |
| `ff_dca_decoder` | DTS | DTS / Xperi | kept (feature) |
| `ff_aac_decoder`, `ff_aac_latm_decoder` | AAC | MPEG pool (Via-LA) | **removed 2026-11-28** — every Android device decodes AAC itself |

Patent-free decoders also shipped: mp3 (patents expired 2017), vorbis, opus, flac, alac, G.711
(pcm_mulaw/alaw). The "AAC (Advanced Audio Coding)" text still in the `.so` is FFmpeg's codec
name table (`libavcodec/codec_desc.c`), not decoder code.

- This is **intentional**: it is a headline feature (README.md:19, "built-in decoders
  for Dolby Digital, DTS and TrueHD").
- FFmpeg pays no royalties; the **distributor carries the patent risk** — i.e. us.
- Small free app → enforcement is rare in practice. If the app **monetizes or scales**,
  this is the most likely future legal problem; Dolby and DTS run licensing programs.

**Already done:** phone decoders first — `EXTENSION_RENDERER_MODE_ON` by default, FFmpeg
only when the device can't decode (`Settings.preferFfmpeg` flips it; PlaybackService.kt:71-75).
This limits *use* but not the exposure: the decoder code still ships inside the APK, and
distributing an implementation is what patents cover.

**Ways to actually reduce it:**
1. ~~Rebuild FFmpeg with fewer decoders~~ — **done 2026-11-28**: AAC removed; Dolby/DTS kept
   by decision. To drop more, edit `DECODERS` in `native/ffmpeg/build.sh` and rerun it.
2. Drop the bundled Dolby/DTS/TrueHD decoders (loses the feature).
3. License them from Dolby / DTS.

**Not a concern:**
- **AV1** (`libdav1dJNI.so`, dav1d) — royalty-free by design (AOMedia).
- **H.264 / HEVC video** — decoded by the phone's own decoders. The bundled FFmpeg has
  no video decoders (`ff_h264_decoder` / `ff_hevc_decoder` absent [verified]) and only
  an audio renderer is wired (`androidx/media3/decoder/ffmpeg/FfmpegAudioRenderer.java`).

## Copyright-licence risk (separate from patents)

- **FFmpeg GPL vs LGPL — resolved.** Now built from source by `native/ffmpeg/build.sh`, which
  fails unless `config.h` has `CONFIG_GPL 0` and `CONFIG_NONFREE 0` → **LGPL** [verified],
  so the app need not be open source. LGPL still requires shipping FFmpeg's licence notice
  and letting users swap the library (it is a separate `.so`, so that holds).
- **Attribution — resolved 2026-11-28.** Before, the APK carried almost no notices (AGP drops
  META-INF licence files) and there was no licences screen. Now `res/raw/third_party_notices.txt`
  ships in the APK and shows under **More → Open-source licences** (`MoreScreen.kt`
  `LicencesScreen`). It covers:
  - native: FFmpeg 6.0.1 (LGPL-2.1+, with source URL + build script), dav1d 1.5.5 (BSD-2),
    TDLib (Boost), OpenSSL 3.5.9 inside TDLib (Apache-2.0); TDLib uses the system `libz.so`;
  - font: Montserrat (OFL-1.1, copyright line from the shipped TTF);
  - Maven groups (Apache-2.0 unless noted): androidx.*, Kotlin/kotlinx/JetBrains, Guava,
    JSpecify, javax.inject, com.hierynomus, commons-net + commons-io (with their NOTICE text),
    Firebase encoders/datatransport, Bouncy Castle (MIT), mbassador (MIT), SLF4J (MIT);
  - Google Play services Cast (proprietary, Android SDK License) plus the open-source
    components Google lists in each AAR's `third_party_licenses.txt` (de-duplicated).
  Full Apache-2.0, LGPL-2.1 and OFL-1.1 texts are printed once at the end.
- **Keeping it current.** `checkLicenseNotices` (app/build.gradle.kts, runs before every build)
  fails when the release classpath has a Maven group not named on a `Maven:` line. Native libs,
  the font and Google's AAR notices are a hand-curated snapshot: refresh them when FFmpeg, dav1d,
  TDLib or play-services-cast versions change (unzip `third_party_licenses.{json,txt}` from the
  AARs in the Gradle cache).
- **LGPL source offer — done 2026-11-28.** LGPL-2.1 §6 wants the source offered from the same
  place as the binary, so every GitHub release with an APK attaches the FFmpeg tarball (release
  step in [[conventions]]); the in-app notice says so and also links ffmpeg.org + our build script.
  v0.1-dev and v0.1-dev.2 shipped the old prebuilt FFmpeg, which reports only libavcodec
  60.3.100 (shared by 6.0 and 6.0.1; its "6.0" string is a channel-layout name, not a version),
  so both tarballs are attached there, with a note in the release text.
- **The app's own licence — open decision.** The GitHub repo is public with **no `LICENSE`**, i.e.
  all rights reserved: nobody may reuse or redistribute the code, and F-Droid can't list it
  (needs a FLOSS licence). Options weighed 2026-11-28: Apache-2.0 (matches most deps, no conflict
  with the proprietary Cast SDK), GPL-3.0 (needs a Cast exception), MIT. Owner hasn't chosen.

## Other future risks (not patents)

Audited 2026-11-28 against https://core.telegram.org/api/terms and
https://core.telegram.org/api/obtaining_api_id.

- **Telegram API terms — compliant.** Own api_id (not a public sample; checked without printing
  it); "unofficial app built on the Telegram API" on the sign-in screen (`LoginScreen.kt`), About
  and README (terms §2.2); no "Telegram" in the title, no Telegram logo (§2.3–2.4); sponsored
  messages shown and viewed (`ui/SponsoredAds.kt`, §3.3); chats opened/closed like official apps,
  no read/online-status tampering (`ui/Screens.kt` OpenChat/CloseChat, §1.4); no AI use (§1.5).
  Store-description duties (§2.2 prominence, §3.2 list every monetization method) are in
  `docs/google-play-checklist.md`.
- **api_id revocation — the remaining operational risk.** Breach notices go to the Telegram
  account that registered the app; API access ends **10 days** after an unanswered notice (§4).
  That account must stay active and be read (in the Play checklist). If it happens anyway,
  sign-in errors `API_ID_INVALID` / `API_ID_PUBLISHED_FLOOD` now show a plain "Telegram isn't
  accepting sign-ins from this version… update the app" message (`LoginScreen.kt` `loginError`)
  instead of the raw code. Not done (bigger, optional): let users enter their own api_id/hash
  as a fallback. Users' accounts on unofficial clients are "put under observation" by Telegram
  — a property of every third-party client, not fixable here.
- **Trademark — compliant.** "TG Player" + amber play icon; terms only forbid the word
  "Telegram" in titles [verified]. "TG" is a common abbreviation; whether a reviewer reads it as
  Telegram branding is [uncertain] — renaming is the owner's call, not needed by the terms.
- **Piracy misuse — mitigated.** No public channel search or discovery: `Library.kt`'s
  `SearchMessages` only covers chats the user already joined. Added a "doesn't host or provide
  any videos or music; only play content you have the rights to" notice to More → About and the
  README, and store-description + screenshot rules to the Play checklist.

## Checklist

- [x] FFmpeg built from source, LGPL enforced, AAC removed (`native/ffmpeg/build.sh`, 2026-11-28).
- [x] Open-source licences screen + bundled notices + build check (2026-11-28).
- [ ] Choose a licence for TG Player's own code and add `LICENSE` (needed for F-Droid).
- [x] FFmpeg source attached to both existing releases; release step added to [[conventions]] (2026-11-28).
- [ ] Decide on the Dolby/DTS/TrueHD decoders before any monetization or large-scale
      release (MediaCodec-first fallback is the cheapest de-risk).
