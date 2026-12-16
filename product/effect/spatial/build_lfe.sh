#!/bin/bash
set -euo pipefail
eq=${1:?Effect build directory}
common=${2:?Cross lab directory}
out=${3:?Output library}
ndk=${ANDROID_NDK_HOME:-$HOME/Library/Android/sdk/ndk/30.0.14904198}
bin="$ndk/toolchains/llvm/prebuilt/${NDK_HOST_TAG:-darwin-x86_64}/bin"
"$bin/aarch64-linux-android36-clang++" -std=c++20 -O2 -Wall -Werror -fno-rtti -fno-exceptions -nostdlib++ \
    -isystem "$eq/fmq" -isystem "$eq/include" -isystem "$common/include" -include "$common/include/__config_site" \
    -fPIC -shared -Wl,-rpath,'$ORIGIN' -Wl,-soname,libstudiolfe.so,--allow-shlib-undefined,-z,defs,-z,relro,-z,now,-z,noexecstack,-z,max-page-size=16384 \
    "$(dirname "$0")/speaker_lfe.cpp" "$eq/phone/android.hardware.audio.effect-V3-ndk.so" \
    "$eq/sys/libc++.so" "$eq/sys/libbinder_ndk.so" "$eq/fmq"/lib{fmq,utils,cutils,base}.so -ldl -llog -o "$out"
