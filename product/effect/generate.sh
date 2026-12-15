#!/bin/bash
# Generate private headers from frozen Android 17 API snapshots.
set -euo pipefail
eq=${1:?Absolute effect build directory}
common=${2:?Absolute common cross lab}
sdk=${ANDROID_HOME:-$HOME/Library/Android/sdk}
mkdir -p "$eq"
cd "$eq"
generate() {
    local dir=$1 version=$2 endpoint=$3
    if [ ! -f "$dir.tar.gz" ]; then
        curl -fsSL --retry 2 --max-time 60 "https://android.googlesource.com/platform/$endpoint.tar.gz" -o "$dir.tar.gz.part"
        mv "$dir.tar.gz.part" "$dir.tar.gz"
    fi
    mkdir -p "$dir"
    tar -xzf "$dir.tar.gz" -C "$dir"
    "$sdk/build-tools/36.0.0/aidl" --lang=ndk --structured --stability=vintf --min_sdk_version=35 \
        --version="$version" --hash="$(tail -1 "$dir/.hash")" \
        -I"$common/api/platform" -I"$common/api/common" -I"$common/api/common.fmq" \
        -Iandroid.media.audio.common.types -Iandroid.hardware.audio.common -Iandroid.media.audio.eraser.types -Ieffect \
        -hinclude -ogen $(find "$dir" -name '*.aidl' | sort)
}
media=system/hardware/interfaces/+archive/android-17.0.0_r1/media/aidl_api
audio=hardware/interfaces/+archive/android-17.0.0_r1/audio/aidl/aidl_api
mkdir -p include gen
generate android.media.audio.common.types 4 "$media/android.media.audio.common.types/4"
generate android.hardware.audio.common 4 "$audio/android.hardware.audio.common/4"
generate android.media.audio.eraser.types 1 "$media/android.media.audio.eraser.types/1"
generate effect 3 "$audio/android.hardware.audio.effect/3"
