#!/bin/bash
set -euo pipefail
cd "$(dirname "$0")"
eq=${1:?Private AIDL effect build directory}
common=${2:?Common cross lab}
sys=${3:?Directory containing platform stub libraries}
target=${4:-offline}
ndk=${ANDROID_NDK_HOME:-$HOME/Library/Android/sdk/ndk/30.0.14904198}
bin="$ndk/toolchains/llvm/prebuilt/${NDK_HOST_TAG:-darwin-x86_64}/bin"
args=(-std=c++20 -Wall -Werror -O2 -fno-rtti -fno-exceptions -nostdlib++
      -isystem "$eq/include" -isystem "$common/include" -include "$common/include/__config_site"
      "-Wl,-z,defs,-z,relro,-z,now,-z,noexecstack,-z,max-page-size=16384")
libs=("$eq/phone/android.hardware.audio.effect-V3-ndk.so" "$sys/libc++.so" "$sys/libbinder_ndk.so" -ldl -llog)
case "$target" in
    offline) args+=(-DATMOS_OFFLINE_TEST) ;;
    vendor) ;;
    dedicated|tx)
        if [[ "$target" = tx ]]; then
            # The optional processor is supplied locally, never fetched or bundled with source.
            tx=${TXDOLBY_ROOT:?Set TXDOLBY_ROOT to the absolute TxDolby checkout path}/clone/tdas
            (cd "$tx" && shasum -a 256 -c - <<'SUMS'
0c6cc3cb6292cc3c1a440b9e92c258dc56fa0ceeaba138f6c4d767b75c448677  src/tdas_export_skeleton.c
0eb4f87c012e139999e2396e681f5d56b09680e462fb589cdcd9ed9adafc54d2  generated/tdas_active_state_seeds.h
SUMS
            )
            # Move the clone's trailing control state beyond the 48 kHz delay ring.
            # Keep the external checkout unchanged.
            sed 's/TDAS_PRIMARY_BYTES = 38784,/TDAS_PRIMARY_BYTES = 40960,/' \
                "$tx/src/tdas_export_skeleton.c" > "$eq/tdas_stereo.c"
            cat tx_bass.inc >> "$eq/tdas_stereo.c"
            "$bin/aarch64-linux-android36-clang" -std=c11 -O2 -fwrapv -fno-strict-aliasing -fPIC \
                -I"$tx/src" -c "$eq/tdas_stereo.c" -o "$eq/tdas.o"
            "$bin/llvm-ar" rcs "$eq/libtdas.a" "$eq/tdas.o"
            # Stable diagnostic paths retain the tested library layout without local build paths.
            args+=(-DATMOS_TX "-Wl,--exclude-libs,libtdas.a"
                  "-ffile-prefix-map=$eq=studio-0.21/android-17/arm64-v8a/audio/aidl/generated/headers/ndk"
                  "-ffile-prefix-map=$common=/studio-0.21/android-17/arm64-v8a/platform")
            libs+=("$eq/libtdas.a")
        fi
        "$bin/aarch64-linux-android36-clang++" "${args[@]}" -isystem "$eq/fmq" -shared -fPIC dedicated.cpp \
            -Wl,-soname,libatmoseqlab.so "${libs[@]}" "$eq/fmq"/lib{fmq,utils,cutils,base}.so -o "$eq/libatmoseqlab.so"
        exit ;;
    *) exit 2 ;;
esac
out="$eq/$target"
mkdir -p "$out"
"$bin/aarch64-linux-android36-clang++" "${args[@]}" -shared -fPIC mixer.cpp \
    -Wl,-soname,libatmoseqmixer.so "${libs[@]}" -o "$out/libatmoseqmixer.so"
for tool in check measure; do
    [[ -f "$tool.cpp" ]] || continue
    "$bin/aarch64-linux-android36-clang++" "${args[@]}" -fPIE -pie "$tool.cpp" \
        "${libs[@]}" -o "$out/$tool"
done
