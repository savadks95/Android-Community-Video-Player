#!/usr/bin/env bash
# Rebuilds app/src/main/jniLibs/{arm64-v8a,armeabi-v7a}/libtdjni.so and the matching
# org/drinkless/tdlib/{TdApi,Client}.java from TDLib source, reproducibly, in Docker.
#
#   TDLib 1.8.70 (commit 65497f3), Boost licence. OpenSSL 3.5.9 (Apache-2.0), linked static.
#   Built through TDLib's own example/android Dockerfile — no local NDK / gperf / php / perl
#   needed, only Docker. The container builds OpenSSL + TDLib and generates the Java bindings.
#   NDK r28c: there, 16 KB page alignment is the default (r27 and older would need extra
#   linker flags that TDLib's build-tdlib.sh does not pass). See wiki/licensing-patent-risk.md.
#
# Why pinned here: the shipped libtdjni.so reports TDLib 1.8.70 + OpenSSL 3.5.9 (llvm strings),
# and the repo's Client.java is byte-identical to TDLib's stock at 65497f3 — so this one commit
# is what the current blob and bindings came from. The .so and the generated TdApi.java/Client.java
# MUST come from the same commit or the app won't link against them.
#
# Usage (any OS with Docker + git; heavy build, tens of minutes, builds OpenSSL+TDLib):
#   native/tdlib/build.sh [work-dir, default ~/tdlib-build]
# Writes libtdjni.so into app/src/main/jniLibs/ and regenerates the two Java bindings in place.
set -euo pipefail

WORK=${1:-$HOME/tdlib-build}
REPO=$(cd "$(dirname "$0")/../.." && pwd)

TD_COMMIT=65497f383db83e9ef9ab70df2527f12c54918e2e # last commit on the 1.8.70 line
TD_VERSION=1.8.70
OPENSSL_VERSION=openssl-3.5.9
NDK_VERSION=28.2.13676358 # r28c: 16 KB-aligned output by default (our devices require it)
ABIS=(arm64-v8a armeabi-v7a) # the repo ships only these; Docker builds all four, we copy two

command -v docker >/dev/null || { echo "docker is required" >&2; exit 1; }
command -v git    >/dev/null || { echo "git is required" >&2; exit 1; }
command -v unzip  >/dev/null || { echo "unzip is required" >&2; exit 1; }

# Clone the pin: its example/android is the Docker build context (check-environment.sh,
# fetch-sdk.sh, build-openssl.sh, build-tdlib.sh, Dockerfile, AddIntDef.php, CMakeLists.txt).
mkdir -p "$WORK"
SRC=$WORK/td
[ -d "$SRC/.git" ] || git clone https://github.com/tdlib/td.git "$SRC"
git -C "$SRC" checkout --quiet "$TD_COMMIT"
[ "$(git -C "$SRC" rev-parse HEAD)" = "$TD_COMMIT" ] || { echo "checkout != pin" >&2; exit 1; }

# Build in TDLib's hermetic container; --output drops tdlib.zip + tdlib-debug.zip into $WORK/out.
rm -rf "$WORK/out" && mkdir -p "$WORK/out"
docker build --platform linux/amd64 \
  --build-arg COMMIT_HASH="$TD_COMMIT" \
  --build-arg OPENSSL_VERSION="$OPENSSL_VERSION" \
  --build-arg ANDROID_NDK_VERSION="$NDK_VERSION" \
  --build-arg ANDROID_STL=c++_static \
  --build-arg TDLIB_INTERFACE=Java \
  --output "$WORK/out" \
  "$SRC/example/android"

# tdlib.zip is a jar of tdlib/{libs/<abi>/libtdjni.so, java/org/drinkless/tdlib/*.java, javadoc}.
rm -rf "$WORK/tdlib" && mkdir -p "$WORK/tdlib"
unzip -q "$WORK/out/tdlib.zip" -d "$WORK/tdlib"
T=$WORK/tdlib/tdlib

# The native lib must report the pinned TDLib version, or the regenerated bindings won't match it.
for abi in "${ABIS[@]}"; do
  so=$T/libs/$abi/libtdjni.so
  [ -f "$so" ] || { echo "missing $so" >&2; exit 1; }
  grep -aq "$TD_VERSION" "$so" || { echo "$abi: libtdjni.so is not $TD_VERSION" >&2; exit 1; }
  install -m644 "$so" "$REPO/app/src/main/jniLibs/$abi/libtdjni.so"
  echo "OK $abi: libtdjni.so ($TD_VERSION)"
done

# Regenerate the Java bindings from the SAME commit (the generated class set must match the .so).
dst=$REPO/app/src/main/java/org/drinkless/tdlib
for f in TdApi.java Client.java; do
  src=$T/java/org/drinkless/tdlib/$f
  [ -f "$src" ] || { echo "missing $src" >&2; exit 1; }
  install -m644 "$src" "$dst/$f"
done
echo "OK bindings: TdApi.java, Client.java"

# tails: ships TDLib's unstripped Java .so (~20 MB/ABI), same as the previous blob.
# Upgrade path (smaller APK): strip with the NDK's llvm-strip --strip-unneeded, or add a
# strip stage to the Docker build. Left out to keep the output reproducible from source as-is.
echo
echo "Done. Verify the regenerated bindings still compile and nothing regressed:"
echo "  ./gradlew :app:assembleDebug test"
echo "Then review:  git diff --stat app/src/main/java/org/drinkless/tdlib app/src/main/jniLibs"
