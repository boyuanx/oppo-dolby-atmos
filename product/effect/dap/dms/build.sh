#!/bin/bash
set -euo pipefail
avbtool=${1:?Path to pinned avbtool.py}
sdk=${2:?API 37 arm64 image directory}
vendor=${3:?Extracted vendor directory}
eq=${4:?Effect build directory}
common=${5:?Common cross lab}
out=${6:?New private output directory}
mkdir "$out"
ndk=${ANDROID_NDK_HOME:-$HOME/Library/Android/sdk/ndk/30.0.14904198}
export PATH="$ndk/toolchains/llvm/prebuilt/${NDK_HOST_TAG:-darwin-x86_64}/bin:$PATH"
src=$(dirname "$0")
python3 "$src/../stage.py" "$vendor" "$out/stage" --service
aarch64-linux-android36-clang++ -std=c++20 -O2 -fno-rtti -fno-exceptions -nostdlib++ \
    -isystem "$eq/include" -isystem "$common/include" -include "$common/include/__config_site" \
    -Wl,-z,defs,-z,relro,-z,now,-z,noexecstack,-z,max-page-size=16384 -fPIE -pie -DDAP_SERVICE_LAB "$src/../probe.cpp" \
    "$eq/phone/android.hardware.audio.effect-V3-ndk.so" "$eq"/sys/lib{c++,binder_ndk}.so \
    -ldl -llog -o "$out/daptest"
if [[ ${DAP_FACTORY:-0} == 1 ]]; then
    aarch64-linux-android36-clang++ -std=c++20 -O2 -fno-exceptions -nostdlib++ \
        -Wl,-z,defs,-z,relro,-z,now,-z,noexecstack,-z,max-page-size=16384 -fPIE -pie \
        -isystem "$eq/include" -isystem "$common/include" -include "$common/include/__config_site" "$src/factory.cpp" "$eq/sys/libbinder_ndk.so" -ldl -llog -o "$out/dapfactory"
fi
python3 -B "$src/image.py" "$avbtool" "$sdk" "$vendor" "$out"
