#!/bin/bash
# Build a private ARM64 test library only. No device or system modifications.
set -euo pipefail
out=${1:?Provide a new output directory}
test ! -e "$out" || { echo "Use a fresh output path" >&2; exit 1; }
ndk=${ANDROID_NDK_HOME:-$HOME/Library/Android/sdk/ndk/30.0.14904198}
host=${NDK_HOST_TAG:-darwin-x86_64}
tool="$ndk/toolchains/llvm/prebuilt/$host"
site="$tool/sysroot/usr/include/c++/v1/__config_site"
src="$(dirname "$0")/dms_unavailable.cpp"
mkdir -p "$out"
# The AOSP platform C++ ABI uses __1. Match the lab client headers.
sed 's/define _LIBCPP_ABI_NAMESPACE __ndk1/define _LIBCPP_ABI_NAMESPACE __1/' "$site" > "$out/__config_site"
grep -q 'define _LIBCPP_ABI_NAMESPACE __1$' "$out/__config_site"
for mode in quiet trace; do
    mkdir "$out/$mode"
    flags=()
    if [ "$mode" = trace ]; then flags=(-DDMS_LAB_TRACE); fi
    so="$out/$mode/libdmshal.so"
    "$tool/bin/aarch64-linux-android35-clang++" -std=c++17 -O2 -Wall -Werror \
        -fPIC -shared -nostdlib++ -fvisibility=hidden -fno-exceptions -fno-rtti \
        -include "$out/__config_site" ${flags[@]+"${flags[@]}"} \
        -Wl,-z,defs,-z,relro,-z,now,-z,noexecstack,-soname,libdmshal.so "$src" -o "$so"
    test "$("$tool/bin/llvm-nm" -D --defined-only -j "$so")" = _ZN5dolby6DmsHal6createEv
    "$tool/bin/llvm-readelf" -d "$so" | grep -E 'NEEDED|SONAME'
    shasum -a 256 "$so"
done
