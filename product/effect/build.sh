#!/bin/bash
set -euo pipefail
cd "$(dirname "$0")"
eq=${1:?Private AIDL effect build directory}
common=${2:?Common cross lab}
sys=${3:?Directory containing platform stub libraries}
target=${4:-offline}
ndk=${ANDROID_NDK_HOME:-$HOME/Library/Android/sdk/ndk/30.0.14904198}
bin="$ndk/toolchains/llvm/prebuilt/${NDK_HOST_TAG:-darwin-x86_64}/bin"
args=(-std=c++20 -Wall -Werror -O2 -fno-rtti -fno-exceptions -nostdlib++
      -isystem "$eq/include" -isystem "$common/include" -include "$common/include/__config_site"
      -Wl,-z,defs,-z,relro,-z,now,-z,noexecstack,-z,max-page-size=16384)
libs=("$eq/phone/android.hardware.audio.effect-V3-ndk.so" "$sys/libc++.so" "$sys/libbinder_ndk.so" -ldl -llog)
case "$target" in
    offline) args+=(-DATMOS_OFFLINE_TEST) ;;
    vendor) ;;
    dedicated)
        "$bin/aarch64-linux-android36-clang++" "${args[@]}" -isystem "$eq/fmq" -shared -fPIC dedicated.cpp \
            -Wl,-soname,libatmoseqlab.so "${libs[@]}" "$eq/fmq"/lib{fmq,utils,cutils,base}.so -o "$eq/libatmoseqlab.so"
        exit ;;
    *) exit 2 ;;
esac
out="$eq/$target"
mkdir -p "$out"
"$bin/aarch64-linux-android36-clang++" "${args[@]}" -shared -fPIC mixer.cpp \
    -Wl,-soname,libatmoseqmixer.so "${libs[@]}" -o "$out/libatmoseqmixer.so"
for tool in check measure; do
    [[ -f "$tool.cpp" ]] || continue
    "$bin/aarch64-linux-android36-clang++" "${args[@]}" -fPIE -pie "$tool.cpp" \
        "${libs[@]}" -o "$out/$tool"
done
