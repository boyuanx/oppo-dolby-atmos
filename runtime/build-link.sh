#!/bin/bash
set -eu
cd "$(dirname "$0")"
lab=${1:?Absolute lab directory after runtime/build.sh}
bin="$ANDROID_NDK_HOME/toolchains/llvm/prebuilt/darwin-x86_64/bin"
"$bin/aarch64-linux-android35-clang++" -std=c++17 -fno-exceptions -nostdlib++ \
    -isystem "$lab/include" -include "$lab/include/__config_site" store_link.cpp \
    "$lab/libc++.so" "$lab/libcodec2_vndk.so" "$lab/libcodec2.so" \
    "$lab/os3/libcodec2_store_dolby.so" -o "$lab/store_link"
