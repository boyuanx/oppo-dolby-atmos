#!/bin/bash
set -euo pipefail
eq=${1:?Effect build directory}
common=${2:?Cross lab directory}
out=${3:?Private output directory}
if [[ ${ROOMLAB_STOCK_LEVEL:-0} == 1 && ( ( ${4:-stock} != native-dms && ${4:-stock} != native-verified && ${4:-stock} != native-compatible && ${4:-stock} != native-fallback && ${4:-stock} != worker ) || ${ROOMLAB_MEASURE:-0} != 1 ) ]]; then
    echo "Stock level requires a measured worker or DMS lab adapter" >&2
    exit 2
fi
if [[ ${ROOMLAB_PIPELINE:-0} == 1 && ${ROOMLAB_SMALL_BLOCKS:-0} == 1 ]]; then
    echo "Buffered trials require the negotiated frame count" >&2
    exit 2
fi
if [[ ${4:-stock} == stock && ( ${ROOMLAB_SMALL_BLOCKS:-0} == 1 || ${ROOMLAB_MEASURE:-0} == 1 ||
    ${ROOMLAB_PIPELINE:-0} == 1 || ${ROOMLAB_STOCK_STALL:-0} == 1 ) ]]; then
    echo "RoomLab timing probes require a model or worker build" >&2
    exit 2
fi
mkdir "$out"
ndk=${ANDROID_NDK_HOME:-$HOME/Library/Android/sdk/ndk/30.0.14904198}
bin="$ndk/toolchains/llvm/prebuilt/${NDK_HOST_TAG:-darwin-x86_64}/bin"
extra=()
case ${4:-stock} in
    stock) ;;
    model) extra=(-DROOMLAB_MODEL "$(dirname "$0")/../reference.cpp") ;;
    loss) extra=(-DROOMLAB_MODEL -DROOMLAB_LOSS "$(dirname "$0")/../reference.cpp") ;;
    worker|worker-loss|worker-stop-stall|native|native-open-stall|native-dms|native-verified|native-compatible|native-fallback)
        if [[ "$4" == native* ]]; then
            extra+=(-DROOMLAB_NATIVE)
            cp "${5:?Private ODM tuning XML}" "$out/dax-default-spatializer.xml"
        fi
        if [[ "$4" == native-dms || "$4" == native-verified || "$4" == native-compatible || "$4" == native-fallback ]]; then
            extra+=(-DROOMLAB_DMS)
            touch "$out/with-dms"
        fi
        if [[ "$4" == native-compatible ]]; then extra+=(-DROOMLAB_PATCH_CHECK); fi
        if [[ "$4" == native-fallback ]]; then
            # Deprecated: the compatibility-enabled native route is the active lab path.
            echo "warning: native-fallback is deprecated; use native-compatible" >&2
            extra+=(-DROOMLAB_FALLBACK)
        fi
        if [[ "$4" == worker-loss ]]; then extra+=(-DROOMLAB_LOSS); fi
        if [[ "$4" == worker-stop-stall ]]; then extra+=(-DROOMLAB_STOP_STALL); fi
        if [[ "$4" == native-open-stall ]]; then extra+=(-DROOMLAB_OPEN_STALL); fi
        if [[ ${ROOMLAB_RETIRE_TEST:-0} == 1 ]]; then
            [[ $4 == worker ]] || exit 2
            extra+=(-DROOMLAB_RETIRE_TEST)
        fi
        if [[ ${ROOMLAB_A2DP:-0} == 1 ]]; then
            [[ ( $4 == worker || $4 == native-verified || $4 == native-compatible || $4 == native-fallback ) && ${ROOMLAB_SESSION:-0} == 1 &&
                ${ROOMLAB_PIPELINE:-0} == 1 ]] || exit 2
            extra+=(-DROOMLAB_A2DP)
        fi
        source "$(dirname "$0")/build_worker.sh"
        extra+=("-Wl,-z,nodelete")
        ;;
    *) exit 2 ;;
esac
if [[ ${ROOMLAB_SMALL_BLOCKS:-0} == 1 ]]; then extra+=(-DROOMLAB_SMALL_BLOCKS); fi
if [[ ${ROOMLAB_MEASURE:-0} == 1 ]]; then extra+=(-DROOMLAB_MEASURE); fi
if [[ ${ROOMLAB_STOCK_LEVEL:-0} == 1 ]]; then extra+=(-DROOMLAB_STOCK_LEVEL); fi
if [[ ${ROOMLAB_ROUTE_GUARD:-0} == 1 ]]; then
    [[ ${ROOMLAB_STOCK_LEVEL:-0} == 1 ]] || exit 2
    extra+=(-DROOMLAB_ROUTE_GUARD)
fi
if [[ ${ROOMLAB_SESSION:-0} == 1 ]]; then
    [[ ${ROOMLAB_ROUTE_GUARD:-0} == 1 && ${ROOMLAB_SMALL_BLOCKS:-0} != 1 ]] || exit 2
    extra+=(-DROOMLAB_SESSION "$(dirname "$0")/../../dedicated.cpp")
    if [[ ${ROOMLAB_MISSING_LEVEL:-0} == 1 ]]; then
        [[ $4 == worker ]] || exit 2
        extra+=(-DROOMLAB_MISSING_LEVEL)
    fi
    if [[ ${ROOMLAB_LATE_REPLY:-0} == 1 ]]; then
        [[ $4 == worker && ${ROOMLAB_PIPELINE:-0} == 1 ]] || exit 2
        extra+=(-DROOMLAB_LATE_REPLY)
    fi
    touch "$out/with-session"
fi
if [[ ${ROOMLAB_PIPELINE:-0} == 1 ]]; then extra+=(-DROOMLAB_PIPELINE); fi
if [[ ${ROOMLAB_STOCK_ERROR:-0} == 1 ]]; then
    [[ ${ROOMLAB_PIPELINE:-0} == 1 ]] || exit 2
    extra+=(-DROOMLAB_STOCK_ERROR)
fi
if [[ ${ROOMLAB_STOCK_STALL:-0} == 1 ]]; then extra+=(-DROOMLAB_STOCK_STALL); fi
"$bin/aarch64-linux-android36-clang++" -std=c++20 -O2 -Wall -Werror -fno-rtti -fno-exceptions -nostdlib++ \
    -isystem "$eq/fmq" -isystem "$eq/include" -isystem "$common/include" -include "$common/include/__config_site" \
    -fPIC -shared -Wl,-soname,libroomlab.so,--allow-shlib-undefined,-z,defs,-z,relro,-z,now,-z,noexecstack,-z,max-page-size=16384 \
    "$(dirname "$0")/adapter.cpp" ${extra[@]+"${extra[@]}"} "$eq/phone/android.hardware.audio.effect-V3-ndk.so" \
    "$eq/sys/libc++.so" "$eq/sys/libbinder_ndk.so" "$eq/fmq"/lib{fmq,utils,cutils,base}.so -ldl -llog -o "$out/libroomlab.so"
