#!/bin/bash
set -euo pipefail
cd "$(dirname "$0")/.."
lab=${1:?private lab containing v and v2}
common=${2:?base cross lab}
stage=${3:?pinned OS3 stage}
bin=${ANDROID_NDK_HOME:-$HOME/Library/Android/sdk/ndk/30.0.14904198}/toolchains/llvm/prebuilt/darwin-x86_64/bin
v="$lab/v/lib64"
test "$(tail -1 "$lab/v2/api/media.c2/.hash")" = 2f7448ba8211c5cd1de7bd6c17fe7c5fd034ebbe
grep -q 'define _LIBCPP_ABI_NAMESPACE __1$' "$common/include/__config_site"
"$bin/aarch64-linux-android36-clang++" -std=c++20 -O2 -Wall -Werror -fno-rtti -fno-exceptions -nostdlib++ \
    -ffile-prefix-map="$lab/v2/include"=aosp17 -ffile-prefix-map="$common/include"=aosp \
    -isystem "$lab/v2/include" -isystem "$common/include" -include "$common/include/__config_site" \
    -D__ANDROID_VENDOR__ -DATMOS_GOLDFISH_V2 -fPIE -pie -Wl,-z,relro,-z,now,-z,noexecstack,-z,max-page-size=16384 \
    aidl_service.cpp "$stage/proprietary/lib64/libcodec2_store_dolby.so" "$v/libcodec2_aidl_V2.so" \
    "$v/android.hardware.media.c2-V2-ndk.so" "$v/libavservices_minijail.so" \
    "$v/libcodec2.so" "$v/libc++.so" "$lab/libbinder_ndk.so" -o "$lab/aidl_goldfish"
