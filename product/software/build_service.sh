#!/bin/bash
# Compile the SDK 16571990 experiment or the Find X9 Ultra ColorOS 17 target. Does not deploy.
set -euo pipefail
cd "$(dirname "$0")"
lab=${1:?Android 17 emulator lab}
common=${2:?base cross lab}
inputs=${3:?private AOSP factory and SDK APEX inputs}
out=${4:?output service path}
case "${5:-sdk}" in
    sdk) target=-UATMOS_FIND_X9_ULTRA_17 ;;
    FIND_X9_ULTRA_17|CPH2841_17) target=-DATMOS_FIND_X9_ULTRA_17 ;;
    *) echo "Unknown software codec target" >&2; exit 2 ;;
esac
ndk=${ANDROID_NDK_HOME:-$HOME/Library/Android/sdk/ndk/30.0.14904198}
bin="$ndk/toolchains/llvm/prebuilt/${NDK_HOST_TAG:-darwin-x86_64}/bin"
python3 -B factory_list.py "$inputs"
# Binder assertion messages include header filenames. Keep them independent of the lab paths.
"$bin/aarch64-linux-android36-clang++" "$target" -std=c++20 -O2 -Wall -Werror -fno-rtti \
    -fPIE -pie -Wl,-z,relro,-z,now,-z,noexecstack,-z,max-page-size=16384 \
    -fno-exceptions -nostdlib++ -isystem "$lab/v2/include" -isystem "$common/include" \
    -ffile-prefix-map="$lab/v2/include"=android17/include \
    -ffile-prefix-map="$common/include"=android16/include \
    -include "$common/include/__config_site" -I"$inputs" emulator_service.cpp \
    "$inputs/sdk/"{libcodec2_aidl_V2,android.hardware.media.c2-V2-ndk,libavservices_minijail,libcodec2,libcodec2_vndk,libc++}.so \
    "$inputs/dms/quiet/libcodec2_store_dolby.so" "$lab/libbinder_ndk.so" -ldl -llog -o "$out"
