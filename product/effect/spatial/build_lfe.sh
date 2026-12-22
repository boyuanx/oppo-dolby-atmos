#!/bin/bash
set -euo pipefail
eq=${1:?Effect build directory}
common=${2:?Cross lab directory}
out=${3:?Output library}
renderer=${4:?Pinned libswspatializeraidl.so}
[[ $(shasum -a 256 "$renderer" | cut -d" " -f1) == 84b1cbab68b222e19daa632d855fffc544eb03f13bb9463088f0488e6e1ed6d8 ]] || {
    echo "Unexpected spatializer renderer" >&2
    exit 1
}
ndk=${ANDROID_NDK_HOME:-$HOME/Library/Android/sdk/ndk/30.0.14904198}
bin="$ndk/toolchains/llvm/prebuilt/${NDK_HOST_TAG:-darwin-x86_64}/bin"
[[ -f "$eq/libtdas.a" ]] || { echo "Build the tx target first for the Mobile processor" >&2; exit 1; }
"$bin/aarch64-linux-android36-clang++" -std=c++20 -O2 -Wall -Werror -fno-rtti -fno-exceptions -nostdlib++ \
    "-ffile-prefix-map=$eq=build/lfe-lab/eq" "-ffile-prefix-map=$common=build/lfe-lab/common" \
    -isystem "$eq/fmq" -isystem "$eq/include" -isystem "$common/include" -include "$common/include/__config_site" \
    -fPIC -shared -Wl,-rpath,'$ORIGIN' -Wl,-soname,libstudiolfe.so,--allow-shlib-undefined,-z,defs,-z,relro,-z,now,-z,noexecstack,-z,max-page-size=16384 \
    "$(dirname "$0")/speaker_lfe.cpp" "$eq/phone/android.hardware.audio.effect-V3-ndk.so" \
    "$eq/sys/libc++.so" "$eq/sys/libbinder_ndk.so" "$eq/fmq"/lib{fmq,utils,cutils,base}.so -ldl -llog \
    -Wl,--exclude-libs,libtdas.a "$eq/libtdas.a" -Wl,--no-as-needed "$renderer" -o "$out"
