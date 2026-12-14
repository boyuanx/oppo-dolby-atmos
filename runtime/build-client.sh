#!/bin/bash
set -eu
cd "$(dirname "$0")"
lab=${1:?Pass the absolute path to the Android 17 client inputs}
bin="${ANDROID_NDK_HOME:?Set ANDROID_NDK_HOME}/toolchains/llvm/prebuilt/darwin-x86_64/bin"
sed 's/define _LIBCPP_ABI_NAMESPACE __ndk1/define _LIBCPP_ABI_NAMESPACE __1/' \
    "$bin/../sysroot/usr/include/c++/v1/__config_site" > "$lab/include/__config_site"
grep -q 'define _LIBCPP_ABI_NAMESPACE __1$' "$lab/include/__config_site"
"$bin/aarch64-linux-android35-clang++" -std=c++17 -fno-exceptions -nostdlib++ \
    -isystem "$lab/include" -include "$lab/include/__config_site" client.cpp \
    "$lab/libc++.so" "$lab/libcodec2_client.so" "$lab/libcodec2_vndk.so" "$lab/libcodec2.so" "$lab/libbinder_ndk.so" -o "$lab/client"
