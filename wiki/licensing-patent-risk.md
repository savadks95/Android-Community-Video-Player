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
- **Attribution.** smbj, sshj, commons-net, BouncyCastle (see [[dependencies]]) are
  permissive but require their licence notices to be shown. The app has **no
  open-source-licences screen** [verified: no match in `app/src/main`]. Small
  compliance gap, not a blocker.
- The repo itself has no top-level `LICENSE` file.

## Other future risks (not patents)

- **Telegram API terms** — the `api_id` ships inside a public app (XOR-masked into
  BuildConfig, see [[fdroid-readiness]] B3). Telegram can **revoke the api_id**, which
  stops the app working. Most likely *operational* break. The sponsored-message
  requirement — the main ToS trap — is implemented (`ui/SponsoredAds.kt`).
- **Trademark** — keep clear of Telegram naming/branding; the current disclaimer and
  lack of Telegram branding cover this.
- **Piracy misuse** — a general player can be misused; a store-listing / reputation
  risk, not a patent liability.

## Checklist

- [x] FFmpeg built from source, LGPL enforced, AAC removed (`native/ffmpeg/build.sh`, 2026-11-28).
- [ ] Add an open-source-licences screen (or bundle the notices).
- [ ] Decide on the Dolby/DTS/TrueHD decoders before any monetization or large-scale
      release (MediaCodec-first fallback is the cheapest de-risk).
