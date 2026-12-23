#!/bin/bash
# Input is a local checkout of hardware/interfaces at android-17.0.0_r1.
set -euo pipefail
api=$(cd "${1:?hardware/interfaces checkout}/audio/aidl/aidl_api" && pwd)
eq=$(cd "${2:?Effect build directory}" && pwd)
common=$(cd "${3:?Cross lab directory}" && pwd)
core=${4:?New private directory}
sdk=${ANDROID_HOME:-$HOME/Library/Android/sdk}
mkdir "$core"
cd "$core"
for dir in android.hardware.audio.core.sounddose android.hardware.audio.core; do
    cp -R "$api/$dir/3" "$dir"
done
mkdir -p include gen
for dir in android.hardware.audio.core.sounddose android.hardware.audio.core; do
sources=()
while IFS= read -r file; do sources+=("$file"); done < <(find "$dir" -name '*.aidl' | sort)
"$sdk/build-tools/36.0.0/aidl" --lang=ndk --structured --stability=vintf --min_sdk_version=35 --version=3 --hash="$(tail -1 "$dir/.hash")" \
 -I"$common/api/platform" -I"$common/api/common" -I"$common/api/common.fmq" -I"$eq/android.media.audio.common.types" -I"$eq/android.hardware.audio.common" -I"$eq/android.media.audio.eraser.types" -I"$eq/effect" -Iandroid.hardware.audio.core -Iandroid.hardware.audio.core.sounddose \
 -hinclude -ogen "${sources[@]}"
done
