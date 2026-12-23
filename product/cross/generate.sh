#!/bin/bash
set -euo pipefail
cd "${1:?Private work directory}"
aidl="${ANDROID_HOME:-$HOME/Library/Android/sdk}/build-tools/36.0.0/aidl"
mkdir -p gen include
for package in common common.fmq media.bufferpool2 media.c2; do
    version=1
    case "$package" in common|media.bufferpool2) version=2;; esac
    if [ "$package" = media.c2 ] && [ "${2:-}" = --goldfish-v2 ]; then version=2; fi
    sources=()
    while IFS= read -r file; do sources+=("$file"); done < <(find "api/$package" -name '*.aidl' | sort)
    "$aidl" --lang=ndk --structured --stability=vintf --min_sdk_version=35 \
        --version="$version" --hash="$(tail -1 "api/$package/.hash")" \
        -Iapi/platform -Iapi/common -Iapi/common.fmq -Iapi/media.bufferpool2 -Iapi/media.c2 \
        -hinclude -ogen "${sources[@]}"
done
