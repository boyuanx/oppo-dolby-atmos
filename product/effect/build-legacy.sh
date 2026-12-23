#!/bin/bash
# Android 17 emulator only. Build against the legacy effect HAL, not AIDL.
set -euo pipefail
cd "$(dirname "$0")"
src=$PWD
aosp=$src/../aosp.py
out=${1:?Absolute private build directory}
[[ "$out" = /* ]]
mkdir -p "$out"/{hardware,cutils}
cd "$out"
version=android-17.0.0_r1
base=https://android.googlesource.com/platform
if [[ ! -f audio.tar.gz ]]; then
    curl -fsSL --retry 2 "$base/system/media/+archive/$version/audio/include.tar.gz" -o audio.tar.gz.part
    mv audio.tar.gz.part audio.tar.gz
fi
# Checks every file against the committed hashes, cached downloads included.
python3 -B "$aosp" extract "$version/system/media/audio/include" audio.tar.gz .
header() {
    if [[ ! -f "$3" ]]; then
        curl -fsSL --retry 2 "$base/$1/+/$version/$2/$3?format=TEXT" | openssl base64 -d -A > "$3.part"
        mv "$3.part" "$3"
    fi
    python3 -B "$aosp" check "$version/$1/$2/$3" "$3"
}
header hardware/libhardware include_all hardware/audio_effect.h
header system/core libcutils/include cutils/bitops.h
ndk=${ANDROID_NDK_HOME:-$HOME/Library/Android/sdk/ndk/30.0.14904198}
bin="$ndk/toolchains/llvm/prebuilt/${NDK_HOST_TAG:-darwin-x86_64}/bin"
"$bin/aarch64-linux-android36-clang++" -std=c++17 -Wall -Werror -O2 -fno-rtti \
    -fno-exceptions -fvisibility=hidden -isystem "$out" -fPIC -shared -static-libstdc++ \
    "$src/legacy.cpp" -Wl,-soname,libatmoseqlab.so,-z,defs,-z,relro,-z,now,-z,noexecstack,-z,max-page-size=16384 \
    -o libatmoseqlab.so
for test in legacy_test parametric_test; do
    "$bin/aarch64-linux-android36-clang++" -std=c++17 -Wall -Werror -O2 -isystem "$out" \
        -static-libstdc++ "$src/$test.cpp" -o "$test"
done
