#!/usr/bin/env bash
# Rebuilds app/src/main/jniLibs/{arm64-v8a,armeabi-v7a}/libdav1dJNI.so from source.
#
#   dav1d 1.5.5 (BSD-2-Clause) + Media3's AV1 JNI glue (decoder_av1: dav1d_jni.cc, cpu_info.*,
#   CMakeLists.txt, build_dav1d.sh; Apache-2.0) + google/cpu_features v0.9.0 (Apache-2.0).
#   Mirrors Media3's documented decoder_av1 build (libraries/decoder_av1/README.md): build_dav1d.sh
#   compiles static libdav1d.a per ABI (meson/ninja), then CMake links libdav1dJNI.so.
#
# Why pinned here: the shipped libdav1dJNI.so reports dav1d 1.5.5 and clang 19.0.1 (= NDK r28c).
# The JNI glue is unreleased (not in Media3 1.11.1), so it is pinned to an androidx/media commit.
#
# Usage (Linux or macOS; needs curl, git, cmake>=3.21, meson>=0.49, ninja and an Android NDK.
# NDK r28c recommended — it matches the shipped clang 19.0.1 and 16 KB-aligns by default; r27+
# also works, the max-page-size flag below forces 16 KB alignment regardless):
#   native/dav1d/build.sh <ndk-dir> [work-dir, default ~/dav1d-build]
# Writes the stripped .so files straight into app/src/main/jniLibs/.
set -euo pipefail

NDK=${1:?usage: build.sh <ndk-dir> [work-dir]}
WORK=${2:-$HOME/dav1d-build}
REPO=$(cd "$(dirname "$0")/../.." && pwd)
API=26 # = minSdk in app/build.gradle.kts

# Media3 decoder_av1 JNI glue — pinned to a commit (unreleased; package androidx.media3.decoder.av1).
MEDIA3_COMMIT=73b2872f0374df7eea48ff6d015577f44a79d34a
DAV1D_COMMIT=0218c8dd014e7aafe0e96c62a8fcb32eb67b5ac7       # tag 1.5.5
CPU_FEATURES_COMMIT=ba4bffa86cbb5456bdb34426ad22b9551278e2c0 # tag v0.9.0
DAV1D_VERSION=1.5.5
# tails: sha256 pinned on first download over HTTPS from a fixed commit, not GPG-verified.
declare -A SHA=(
  [dav1d_jni.cc]=0d50e0f1eafbf93f0d8f61eeda55a4e9b0efa9292817e294940e13accd1a9156
  [cpu_info.cc]=41db66995f123ef9ef1ea72236dfd01f97d74d5f5016952d4dff7f3f77e51771
  [cpu_info.h]=bdb430e980c9bf54f6fac50beedd0d60dc072143a079681e7ebe59c482b89b9d
  [CMakeLists.txt]=e0b5ecb6c12367b7545287a119f19c79110d0a8ec312dd4012205e6c1d438238
  [build_dav1d.sh]=5b3b4cfbd0e03e5e2c87f68f7f7e7be3c6fa43b7a3711b8d86622b2284a22cd4
)

case "$(uname -s)" in
  Linux)  HOST=linux-x86_64 ;;
  Darwin) HOST=darwin-x86_64 ;;
  *) echo "unsupported host: $(uname -s)" >&2; exit 1 ;;
esac
TC=$NDK/toolchains/llvm/prebuilt/$HOST/bin
[ -d "$TC" ] || { echo "No NDK toolchain at $TC" >&2; exit 1; }
for t in meson ninja cmake git curl; do command -v "$t" >/dev/null || { echo "$t is required" >&2; exit 1; }; done

# decoder_av1's build_dav1d.sh expects its sources under <module>/src/main/jni.
AV1_MODULE=$WORK/decoder_av1/src/main
JNI=$AV1_MODULE/jni
mkdir -p "$JNI"

fetch() { # url dest sha256
  [ -f "$2" ] || curl -fsSL -o "$2" "$1"
  echo "$3  $2" | sha256sum -c --quiet -
}
M3="https://raw.githubusercontent.com/androidx/media/$MEDIA3_COMMIT/libraries/decoder_av1/src/main/jni"
for f in dav1d_jni.cc cpu_info.cc cpu_info.h CMakeLists.txt build_dav1d.sh; do
  fetch "$M3/$f" "$JNI/$f" "${SHA[$f]}"
done
chmod +x "$JNI/build_dav1d.sh"

# tails: build_dav1d.sh builds all four ABIs; drop x86/x86_64 (not shipped) so x86-only nasm
# isn't needed and the build is faster. Verified sha256 above, then this one edit.
sed -i.bak '/\["x86/d' "$JNI/build_dav1d.sh" && rm -f "$JNI/build_dav1d.sh.bak"

clone_pin() { # url dir commit  (full clone; the pinned tag commit is in the default-branch history)
  [ -d "$2/.git" ] || git clone "$1" "$2"
  git -C "$2" checkout --quiet "$3"
  [ "$(git -C "$2" rev-parse HEAD)" = "$3" ] || { echo "checkout != pin for $2" >&2; exit 1; }
}
clone_pin https://code.videolan.org/videolan/dav1d.git "$JNI/dav1d" "$DAV1D_COMMIT"
clone_pin https://github.com/google/cpu_features.git   "$JNI/cpu_features" "$CPU_FEATURES_COMMIT"

# Build static libdav1d.a per ABI (Media3's script, meson/ninja) → jni/nativelib/<abi>/libdav1d.a.
bash "$JNI/build_dav1d.sh" "$AV1_MODULE" "$NDK" "$HOST"

build_abi() { # abi
  local abi=$1
  cmake -S "$JNI" -B "$WORK/out/$abi" \
    -DCMAKE_TOOLCHAIN_FILE="$NDK/build/cmake/android.toolchain.cmake" \
    -DANDROID_ABI="$abi" -DANDROID_PLATFORM="android-$API" -DCMAKE_BUILD_TYPE=Release \
    -DCMAKE_SHARED_LINKER_FLAGS="-Wl,-z,max-page-size=16384"
  cmake --build "$WORK/out/$abi" -j"$(nproc)"

  local so=$WORK/out/$abi/libdav1dJNI.so
  [ -f "$so" ] || { echo "libdav1dJNI.so not built ($abi)" >&2; exit 1; }
  grep -aq "$DAV1D_VERSION" "$so" || { echo "$abi: .so is not dav1d $DAV1D_VERSION" >&2; exit 1; }
  # Play requires 16 KB page alignment for 64-bit native code.
  if [ "$abi" = arm64-v8a ]; then
    "$TC/llvm-readelf" -lW "$so" | awk '$1=="LOAD" && $NF!="0x4000"{bad=1} END{exit bad}' \
      || { echo "arm64 .so is not 16 KB aligned" >&2; exit 1; }
  fi
  "$TC/llvm-strip" --strip-unneeded -o "$REPO/app/src/main/jniLibs/$abi/libdav1dJNI.so" "$so"
  echo "OK $abi: libdav1dJNI.so (dav1d $DAV1D_VERSION)"
}
rm -rf "$WORK/out"
build_abi armeabi-v7a
build_abi arm64-v8a

echo
echo "Done. Verify nothing regressed:  ./gradlew :app:assembleDebug test"
