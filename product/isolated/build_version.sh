#!/bin/bash
set -euo pipefail
cd "$(dirname "$0")"
lab=${1:?Goldfish lab}
common=${2:?base cross lab}
bin=${ANDROID_NDK_HOME:-$HOME/Library/Android/sdk/ndk/30.0.14904198}/toolchains/llvm/prebuilt/darwin-x86_64/bin
"$bin/aarch64-linux-android36-clang++" -std=c++20 -O2 -Wall -Werror -fno-rtti -fno-exceptions -nostdlib++ \
    -isystem "$lab/v2/include" -isystem "$common/include" -include "$common/include/__config_site" \
    version.cpp "$lab/v/lib64/android.hardware.media.c2-V2-ndk.so" "$lab/native/libc++.so" \
    "$lab/libbinder_ndk.so" -o "$lab/native/version"
