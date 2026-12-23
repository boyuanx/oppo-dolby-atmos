#!/bin/bash
set -euo pipefail
umask 077
eq=${1:?Private effect build directory}
common=${2:?Common cross lab}
vendor=${3:?Extracted HyperOS 3 vendor or --reference}
out=${4:?New private staging directory}
ndk=${ANDROID_NDK_HOME:-$HOME/Library/Android/sdk/ndk/30.0.14904198}
export PATH="$ndk/toolchains/llvm/prebuilt/${NDK_HOST_TAG:-darwin-x86_64}/bin:$PATH"
src=$(dirname "$0")
if [[ "$vendor" == --reference ]]; then
    mkdir "$out"
    cp "$eq"/phone/{android.hardware.audio.effect-V3,android.hardware.audio.common-V4,android.media.audio.eraser.types-V1}-ndk.so "$out/"
else
    python3 "$src/../dap/stage.py" "$vendor" "$out"
fi
sdk=${ANDROID_HOME:-$HOME/Library/Android/sdk}
gen=$(mktemp -d)
trap 'rm -rf "$gen"' EXIT
"$sdk/build-tools/36.0.0/aidl" --lang=ndk --min_sdk_version=35 \
    -I"$common/api/platform" -I"$common/api/common" -I"$common/api/common.fmq" \
    -I"$eq/android.media.audio.common.types" -I"$eq/android.hardware.audio.common" \
    -I"$eq/android.media.audio.eraser.types" -I"$eq/effect" -I"$src" \
    -h"$gen" -o"$gen" "$src/local/audio/ISpatializer.aidl"
args=(-I"$gen" "$gen/local/audio/ISpatializer.cpp" -std=c++20 -O2 -Wall -Werror -fno-rtti -fno-exceptions -nostdlib++ -fPIE -pie
      "-ffile-prefix-map=$eq=effect" "-ffile-prefix-map=$common=lab"
      -isystem "$eq/include" -isystem "$common/include" -include "$common/include/__config_site"
      "-Wl,--allow-shlib-undefined,-z,defs,-z,relro,-z,now,-z,noexecstack,-z,max-page-size=16384")
libs=("$out/android.hardware.audio.effect-V3-ndk.so" "$eq/sys/libc++.so"
      "$eq/sys/libbinder_ndk.so" "$common/libbinder_rpc_17.so" -ldl -llog)
service_objects=()
if [[ "$vendor" != --reference ]]; then
    aarch64-linux-android36-clang -c -fPIC -O2 "$src/../dap/identity.c" -o "$gen/identity.o"
    service_objects+=("$gen/identity.o")
fi
aarch64-linux-android36-clang++ "${args[@]}" -Wl,--export-dynamic -isystem "$eq/fmq" \
    "$src/service.cpp" "$src/reference.cpp" ${service_objects[@]+"${service_objects[@]}"} \
    "${libs[@]}" "$eq/fmq"/lib{fmq,utils,cutils,base}.so -o "$out/spatial-service"
aarch64-linux-android36-clang++ "${args[@]}" "$src/client.cpp" "${libs[@]}" -o "$out/spatial-client"
aarch64-linux-android36-clang++ "${args[@]}" "$src/live.cpp" "${libs[@]}" -laaudio -o "$out/spatial-live"
aarch64-linux-android36-clang++ "${args[@]}" "$src/stock.cpp" "${libs[@]}" -o "$out/spatial-stock"
aarch64-linux-android36-clang++ "${args[@]}" -isystem "$eq/fmq" \
    "$src/endpoint_test.cpp" "$src/endpoint_effect.cpp" "${libs[@]}" \
    "$eq/fmq"/lib{fmq,utils,cutils,base}.so -o "$out/spatial-endpoint"
