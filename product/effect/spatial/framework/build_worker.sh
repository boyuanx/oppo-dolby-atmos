#!/bin/bash
# Sourced by build_adapter.sh. The verified variant uses the platform
# identity unchanged and requires an affirmative compatibility result.
# The caller sets these paths.
: "${common:?}" "${eq:?}" "${bin:?}" "${out:?}"
sdk=${ANDROID_HOME:-$HOME/Library/Android/sdk}
src="$(dirname "$0")/.."
gen=$(mktemp -d)
trap 'rm -rf "$gen"' EXIT
"$sdk/build-tools/36.0.0/aidl" --lang=ndk --min_sdk_version=35 \
    -I"$common/api/platform" -I"$common/api/common" -I"$common/api/common.fmq" \
    -I"$eq/android.media.audio.common.types" -I"$eq/android.hardware.audio.common" \
    -I"$eq/android.media.audio.eraser.types" -I"$eq/effect" -I"$src" \
    -h"$gen" -o"$gen" "$src/local/audio/ISpatializer.aidl"
extra+=(-DROOMLAB_MODEL -DROOMLAB_WORKER -I"$gen" "$gen/local/audio/ISpatializer.cpp")
# native-fallback is deprecated; it remains for historical lab builds.
if [[ "$4" == native-verified || "$4" == native-compatible || "$4" == native-fallback ]]; then
    extra+=(-DROOMLAB_VERIFIED)
elif [[ " ${extra[*]} " == *" -DROOMLAB_NATIVE "* ]]; then
    "$bin/aarch64-linux-android36-clang" -c -fPIC -O2 "$src/../dap/identity.c" -o "$gen/identity.o"
    extra+=("$gen/identity.o" "-Wl,--export-dynamic")
fi
"$bin/aarch64-linux-android36-clang++" -std=c++20 -O2 -Wall -Werror -fno-rtti -fno-exceptions -nostdlib++ \
    -isystem "$eq/fmq" -isystem "$eq/include" -isystem "$common/include" -include "$common/include/__config_site" \
    -fPIE -pie -Wl,--allow-shlib-undefined,-z,defs,-z,relro,-z,now,-z,noexecstack,-z,max-page-size=16384 \
    "${extra[@]}" "$src/service.cpp" "$src/reference.cpp" "$eq/phone/android.hardware.audio.effect-V3-ndk.so" \
    "$eq/sys/libc++.so" "$eq/sys/libbinder_ndk.so" "$eq/fmq"/lib{fmq,utils,cutils,base}.so -ldl -llog -o "$out/roomworker"
