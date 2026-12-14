#!/bin/bash
# Build only. Inputs are local AOSP headers and the matching emulator libraries.
set -eu
cd "$(dirname "$0")"
: "${ANDROID_NDK_HOME:?Set ANDROID_NDK_HOME to NDK 30.0.14904198}"
lab=${1:?Pass the absolute path to the test input directory}
bin="$ANDROID_NDK_HOME/toolchains/llvm/prebuilt/darwin-x86_64/bin"
# This private Android platform interface passes C++ objects across DSO boundaries.
# Use the platform ABI namespace and link the test system's own libc++.
sed 's/define _LIBCPP_ABI_NAMESPACE __ndk1/define _LIBCPP_ABI_NAMESPACE __1/' \
    "$bin/../sysroot/usr/include/c++/v1/__config_site" > "$lab/include/__config_site"
grep -q 'define _LIBCPP_ABI_NAMESPACE __1$' "$lab/include/__config_site"
"$bin/aarch64-linux-android35-clang" -Wall -Werror factory.c -ldl -o "$lab/factory"
"$bin/aarch64-linux-android35-clang++" -std=c++17 -fno-exceptions -nostdlib++ \
    -isystem "$lab/include" -include "$lab/include/__config_site" interface.cpp \
    "$lab/libc++.so" "$lab/libcodec2_vndk.so" "$lab/libcodec2.so" -ldl -o "$lab/interface"
