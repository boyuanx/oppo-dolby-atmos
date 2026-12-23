#!/bin/bash
# Generate private headers from frozen Android 17 API snapshots.
set -euo pipefail
eq=${1:?Absolute effect build directory}
common=${2:?Absolute common cross lab}
sdk=${ANDROID_HOME:-$HOME/Library/Android/sdk}
aosp=$(cd "$(dirname "$0")/.." && pwd)/aosp.py
mkdir -p "$eq"
cd "$eq"
generate() {
    local dir=$1 version=$2 project=$3 path=$4
    if [ ! -f "$dir.tar.gz" ]; then
        curl -fsSL --retry 2 --max-time 60 "https://android.googlesource.com/platform/$project/+archive/$tag/$path.tar.gz" -o "$dir.tar.gz.part"
        mv "$dir.tar.gz.part" "$dir.tar.gz"
    fi
    mkdir -p "$dir"
    # Checks every file against the committed hashes, cached archives included.
    python3 -B "$aosp" extract "$tag/$project/$path" "$dir.tar.gz" "$dir"
    sources=()
    while IFS= read -r file; do sources+=("$file"); done < <(find "$dir" -name '*.aidl' | sort)
    "$sdk/build-tools/36.0.0/aidl" --lang=ndk --structured --stability=vintf --min_sdk_version=35 \
        --version="$version" --hash="$(tail -1 "$dir/.hash")" \
        -I"$common/api/platform" -I"$common/api/common" -I"$common/api/common.fmq" \
        -Iandroid.media.audio.common.types -Iandroid.hardware.audio.common -Iandroid.media.audio.eraser.types -Ieffect \
        -hinclude -ogen "${sources[@]}"
}
tag=android-17.0.0_r1
media=media/aidl_api
audio=audio/aidl/aidl_api
mkdir -p include gen
generate android.media.audio.common.types 4 system/hardware/interfaces "$media/android.media.audio.common.types/4"
generate android.hardware.audio.common 4 hardware/interfaces "$audio/android.hardware.audio.common/4"
generate android.media.audio.eraser.types 1 system/hardware/interfaces "$media/android.media.audio.eraser.types/1"
generate effect 3 hardware/interfaces "$audio/android.hardware.audio.effect/3"
