#!/bin/bash
# RoomLab only. Use an existing DAP_FACTORY stage and frozen Android 17 APIs.
set -euo pipefail
core=${1:?Generated audio core headers}
eq=${2:?Effect build directory}
common=${3:?Cross lab directory}
factory=${4:?Private factory stage}
out=${5:?New private output directory}
src=$(dirname "$0")
ndk=${ANDROID_NDK_HOME:-$HOME/Library/Android/sdk/ndk/30.0.14904198}
bin="$ndk/toolchains/llvm/prebuilt/${NDK_HOST_TAG:-darwin-x86_64}/bin"
extra=()
if [[ ${ROOMLAB_PACED:-0} == 1 ]]; then
    extra=(-DROOMLAB_PACED "$src/framework/paced.cpp" "$out/stage/android.hardware.audio.effect-V3-ndk.so")
    if [[ ${ROOMLAB_PIPELINE:-0} == 1 ]]; then extra+=(-DROOMLAB_PIPELINE); fi
    if [[ ${ROOMLAB_LAYOUTS:-0} == 1 ]]; then extra+=(-DROOMLAB_LAYOUTS); fi
    if [[ ${ROOMLAB_SESSION:-0} == 1 ]]; then
        [[ ${ROOMLAB_PIPELINE:-0} == 1 ]] || exit 2
        extra+=(-DROOMLAB_SESSION)
        if [[ ${ROOMLAB_A2DP:-0} == 1 ]]; then extra+=(-DROOMLAB_A2DP); fi
        if [[ ${ROOMLAB_EXPECT_STOCK:-0} == 1 ]]; then
            [[ ${ROOMLAB_A2DP:-0} == 1 && ${ROOMLAB_LATE_REPLY:-0} != 1 ]] || exit 2
            extra+=(-DROOMLAB_EXPECT_STOCK)
            if [[ ${ROOMLAB_REJECT_DIRECT:-0} == 1 ]]; then extra+=(-DROOMLAB_REJECT_DIRECT); fi
        fi
        if [[ ${ROOMLAB_LATE_REPLY:-0} == 1 ]]; then extra+=(-DROOMLAB_LATE_REPLY); fi
    fi
fi
mkdir "$out"
ln -s "$(cd "$factory/stage" && pwd)" "$out/stage"
"$bin/aarch64-linux-android36-clang++" -std=c++20 -O2 -fno-exceptions -nostdlib++ \
    -Wl,--allow-shlib-undefined,-z,defs,-z,relro,-z,now,-z,noexecstack,-z,max-page-size=16384 \
    -fPIE -pie -DROOMLAB_HEADPHONES -isystem "$core/include" -isystem "$eq/include" \
    -isystem "$common/include" -include "$common/include/__config_site" \
    "$src/../dap/dms/factory.cpp" ${extra[@]+"${extra[@]}"} "$out/stage/android.hardware.audio.core-V3-ndk.so" \
    "$eq/sys/libbinder_ndk.so" "$eq/sys/libc++.so" -ldl -llog -o "$out/dapfactory"
