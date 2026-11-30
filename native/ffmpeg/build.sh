#!/usr/bin/env bash
# Rebuilds app/src/main/jniLibs/{arm64-v8a,armeabi-v7a}/libffmpegJNI.so from source.
#
#   FFmpeg 6.0.1, LGPL-2.1+ (no --enable-gpl / --enable-nonfree), audio decoders only,
#   + Media3's JNI glue (ffmpeg_jni.cc, CMakeLists.txt; Apache-2.0), unmodified.
#   Configure flags mirror Media3's libraries/decoder_ffmpeg/src/main/jni/build_ffmpeg.sh.
#
# Usage (Linux or WSL; needs curl, make, cmake and an Android NDK, built with r27c):
#   native/ffmpeg/build.sh <ndk-dir> [work-dir, default ~/ffmpeg-build]
# Writes the stripped .so files straight into app/src/main/jniLibs/.
set -euo pipefail

NDK=${1:?usage: build.sh <ndk-dir> [work-dir]}
WORK=${2:-$HOME/ffmpeg-build}
REPO=$(cd "$(dirname "$0")/../.." && pwd)
API=26 # = minSdk in app/build.gradle.kts

FFMPEG_VER=6.0.1 # Media3 recommends the release/6.0 branch
FFMPEG_SHA256=9b16b8731d78e596b4be0d720428ca42df642bb2d78342881ff7f5bc29fc9623
MEDIA3_VER=1.11.1 # = media3 in gradle/libs.versions.toml
JNI_SHA256=68e6919f91cf810a86ee44ca8d045e60df2e45b31a75ed2985b8100043e4ad4b
CMAKE_SHA256=363f07a167eb4af6ccb08a28105a9cc2a50e71da7f11865234e8bf09ad371b30
# tails: sha256 pinned on first download over HTTPS, not checked against FFmpeg's GPG signature.
# Upgrade path: verify ffmpeg-$FFMPEG_VER.tar.xz.asc against FFmpeg's release key.

# Decoders we ship. Left out on purpose because they are patent-encumbered with no clean
# patent-free boundary: AAC / AAC-LATM (patent-pool, and every certified Android device decodes
# AAC itself via MediaCodec); the dca decoder (its one code path also handles a still-patented
# lossless extension, so there is no core-only build); truehd + mlp (newer, still patented).
# Kept: ac3 and eac3 (AC-3 / Enhanced AC-3) — their decoding patents have expired (AC-3 Mar 2017;
# E-AC-3's last around Jan 2026). On a device with no native decoder a dropped format simply
# won't play. Read wiki/licensing-patent-risk.md before adding one.
DECODERS=(ac3 eac3 mp3 vorbis opus flac alac pcm_mulaw pcm_alaw)
OMIT=(aac aac_latm dca truehd mlp)

TC=$NDK/toolchains/llvm/prebuilt/linux-x86_64/bin
[ -d "$TC" ] || { echo "No NDK toolchain at $TC" >&2; exit 1; }

fetch() { # url dest sha256
  [ -f "$2" ] || curl -fsSL -o "$2" "$1"
  echo "$3  $2" | sha256sum -c --quiet -
}
mkdir -p "$WORK/dl" "$WORK/media3"
fetch "https://ffmpeg.org/releases/ffmpeg-$FFMPEG_VER.tar.xz" "$WORK/dl/ffmpeg-$FFMPEG_VER.tar.xz" "$FFMPEG_SHA256"
M3="https://raw.githubusercontent.com/androidx/media/$MEDIA3_VER/libraries/decoder_ffmpeg/src/main/jni"
fetch "$M3/ffmpeg_jni.cc" "$WORK/media3/ffmpeg_jni.cc" "$JNI_SHA256"
fetch "$M3/CMakeLists.txt" "$WORK/media3/CMakeLists.txt" "$CMAKE_SHA256"

# Media3's CMakeLists.txt expects the FFmpeg tree (and its android-libs/) at ./ffmpeg.
SRC=$WORK/media3/ffmpeg
rm -rf "$SRC" "$WORK/out" && mkdir -p "$SRC"
tar -xf "$WORK/dl/ffmpeg-$FFMPEG_VER.tar.xz" -C "$SRC" --strip-components=1

COMMON=(--target-os=android --enable-static --disable-shared --disable-doc --disable-programs
  --disable-everything --disable-avdevice --disable-avformat --disable-swscale --disable-postproc
  --disable-avfilter --disable-symver --enable-swresample --extra-ldexeflags=-pie
  --disable-v4l2-m2m --disable-vulkan
  --nm="$TC/llvm-nm" --ar="$TC/llvm-ar" --ranlib="$TC/llvm-ranlib" --strip="$TC/llvm-strip")
for d in "${DECODERS[@]}"; do COMMON+=(--enable-decoder="$d"); done

build_abi() { # abi, then per-arch configure args
  local abi=$1; shift
  (
    cd "$SRC"
    ./configure --libdir="android-libs/$abi" "${COMMON[@]}" "$@"
    # The licence must stay LGPL: a GPL/nonfree build can't ship in a closed-source app.
    grep -q "^#define CONFIG_GPL 0" config.h && grep -q "^#define CONFIG_NONFREE 0" config.h \
      || { echo "FFmpeg configured as GPL/nonfree ($abi)" >&2; exit 1; }
    make -j"$(nproc)" && make install-libs && make clean
  )
  cmake -S "$WORK/media3" -B "$WORK/out/$abi" \
    -DCMAKE_TOOLCHAIN_FILE="$NDK/build/cmake/android.toolchain.cmake" \
    -DANDROID_ABI="$abi" -DANDROID_PLATFORM="android-$API" -DCMAKE_BUILD_TYPE=Release \
    -DCMAKE_SHARED_LINKER_FLAGS="-Wl,-z,max-page-size=16384"
  cmake --build "$WORK/out/$abi" -j"$(nproc)"

  local so=$WORK/out/$abi/libffmpegJNI.so syms
  syms=$("$TC/llvm-nm" "$so")
  for d in "${DECODERS[@]}"; do
    grep -q " ff_${d}_decoder$" <<<"$syms" || { echo "Decoder $d missing ($abi)" >&2; exit 1; }
  done
  for d in "${OMIT[@]}"; do
    if grep -q " ff_${d}_decoder$" <<<"$syms"; then echo "Decoder $d must not ship ($abi)" >&2; exit 1; fi
  done
  # Play requires 16 KB page alignment for 64-bit native code.
  if [ "$abi" = arm64-v8a ]; then
    "$TC/llvm-readelf" -lW "$so" | awk '$1=="LOAD" && $NF!="0x4000"{bad=1} END{exit bad}' \
      || { echo "arm64 .so is not 16 KB aligned" >&2; exit 1; }
  fi
  "$TC/llvm-strip" --strip-unneeded -o "$REPO/app/src/main/jniLibs/$abi/libffmpegJNI.so" "$so"
  echo "OK $abi: ${DECODERS[*]}"
}

build_abi armeabi-v7a --arch=arm --cpu=armv7-a --cross-prefix="$TC/armv7a-linux-androideabi$API-" \
  --extra-cflags="-march=armv7-a -mfloat-abi=softfp" --extra-ldflags="-Wl,--fix-cortex-a8"
build_abi arm64-v8a --arch=aarch64 --cpu=armv8-a --cross-prefix="$TC/aarch64-linux-android$API-"
