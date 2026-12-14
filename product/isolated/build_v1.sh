#!/bin/bash
set -euo pipefail
cd "$(dirname "$0")/.."
lab=${1:?Goldfish lab}
common=${2:?base V1 cross lab}
stage=${3:?OS3 stage}
snapshot=${4:?Oppo snapshot}
donor=${5:?OS3 vendor root}
bin=${ANDROID_NDK_HOME:-$HOME/Library/Android/sdk/ndk/30.0.14904198}/toolchains/llvm/prebuilt/darwin-x86_64/bin
v="$lab/v/lib64"
private="$lab/v1/libs"
mkdir -p "$private"
test "$(tail -1 "$common/api/media.c2/.hash")" = d4c3897135ef9475dee2021ac39a41ae79c7690e
grep -q 'define _LIBCPP_ABI_NAMESPACE __1$' "$common/include/__config_site"
case "${6:-}" in
    "") define=-DATMOS_GOLDFISH_V1; output=launcher ;;
    --default9) define=-DATMOS_GOLDFISH_DEFAULT9; output=launcher9 ;;
    *) exit 64 ;;
esac
libs=()
for name in libcodec2_aidl android.hardware.media.c2-V1-ndk libcodec2 libcodec2_vndk libcodec2_hidl_plugin libcodec2_hal_common; do
    cp "$snapshot/vendor/lib64/$name.so" "$private/"
    libs+=("$private/$name.so")
done
cp "$donor/lib64/libion.so" "$private/"
(cd "$private" && shasum -a256 -c -) < isolated/v1.sha256
"$bin/aarch64-linux-android36-clang++" -std=c++20 -O2 -Wall -Werror -fno-rtti -fno-exceptions -nostdlib++ \
    -ffile-prefix-map="$common/include"=aosp -isystem "$common/include" -include "$common/include/__config_site" \
    -D__ANDROID_VENDOR__ "$define" -fPIE -pie -Wl,-z,relro,-z,now,-z,noexecstack,-z,max-page-size=16384 \
    -Wl,-rpath,/vendor/lib64/atmos -Wl,--no-as-needed aidl_service.cpp "${libs[@]}" "$private/libion.so" \
    "$stage/proprietary/lib64/libcodec2_store_dolby.so" "$v/libavservices_minijail.so" \
    "$v/libc++.so" "$lab/libbinder_ndk.so" -o "$lab/v1/$output"
