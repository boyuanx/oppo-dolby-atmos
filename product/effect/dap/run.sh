#!/bin/bash
# Offline shell-only comparison. No effect registration, system mounts or playback.
# Set DAP_IDENTITY_SHIM=1 to run the unmodified probe on a non-Xiaomi device.
set -euo pipefail
vendor=${1:?Path to extracted vendor directory}
eq=${2:?Effect build directory with include, phone and sys}
common=${3:?Common cross lab}
serial=${4:?Emulator serial, --xiaomi or --oppo}
capture=${5:-}
identity=${DAP_IDENTITY_SHIM:-0}
[[ "$identity" == 0 || "$identity" == 1 ]] || exit 2
if [[ -n "$capture" ]]; then
    [[ -f "$capture/stereo.in" && -f "$capture/multichannel.in" ]] || exit 2
    umask 077
fi
sdk=37
if [[ "$serial" == --oppo || "$serial" == --xiaomi ]]; then
    target=OP627CL1
    if [[ "$serial" == --xiaomi ]]; then
        target=nezha
        sdk=36
    fi
    transport=$(adb devices -l | awk -v tag="device:$target" '$2 == "device" {
        for (i=3; i<=NF; i++) if ($i == tag) print $1
    }')
    [[ -n "$transport" && "$transport" != *$'\n'* ]] || exit 2
    device=(adb -s "$transport")
    [[ "$("${device[@]}" shell getprop ro.product.device)" == "$target" ]] || exit 2
    if [[ "$serial" == --oppo ]]; then
        [[ "$("${device[@]}" shell getprop ro.product.model)" == CPH2841 ]] || exit 2
    fi
else
    [[ "$serial" =~ ^emulator-[0-9]+$ ]] || exit 2
    device=(adb -s "$serial")
    [[ "$("${device[@]}" shell getprop ro.kernel.qemu)" == 1 ]] || exit 2
fi
[[ "$("${device[@]}" shell getprop ro.build.version.sdk)" == "$sdk" ]] || exit 2
ndk=${ANDROID_NDK_HOME:-$HOME/Library/Android/sdk/ndk/30.0.14904198}
export PATH="$ndk/toolchains/llvm/prebuilt/${NDK_HOST_TAG:-darwin-x86_64}/bin:$PATH"
src=$(dirname "$0")
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
python3 "$src/stage.py" "$vendor" "$tmp/stage"
if [[ "$identity" == 1 ]]; then
    aarch64-linux-android36-clang -shared -fPIC -O2 "$src/identity.c" -ldl \
        -o "$tmp/stage/libidentity.so"
fi
aarch64-linux-android36-clang++ -std=c++20 -O2 -fno-rtti -fno-exceptions -nostdlib++ \
    -isystem "$eq/include" -isystem "$common/include" -include "$common/include/__config_site" \
    -Wl,-z,defs,-z,relro,-z,now,-z,noexecstack,-z,max-page-size=16384 -fPIE -pie "$src/probe.cpp" \
    "$eq/phone/android.hardware.audio.effect-V3-ndk.so" "$eq"/sys/lib{c++,binder_ndk}.so \
    -ldl -llog -o "$tmp/stage/probe"
if [[ "$serial" == --* ]]; then
    audio=$("${device[@]}" shell dumpsys audio)
    if [[ "$audio" != *"Actual mode = MODE_NORMAL"* || "$audio" == *"state:started"* ]]; then
        echo 'Phone audio is busy or unknown' >&2
        exit 3
    fi
fi
remote=$("${device[@]}" shell mktemp -d /data/local/tmp/dap.XXXXXX)
[[ "$remote" =~ ^/data/local/tmp/dap\.[a-zA-Z0-9]+$ ]] || exit 2
cleanup() {
    "${device[@]}" shell "rm -rf '$remote'"
    rm -rf "$tmp"
}
trap cleanup EXIT
cat > "$tmp/stage/catalog.xml" <<XML
<catalog xmlns="urn:oasis:names:tc:entity:xmlns:xml:catalog">
<system systemId="/vendor/etc/dolby/dax-default-spatializer.xml" uri="file://$remote/dax-default-spatializer.xml"/>
</catalog>
XML
"${device[@]}" push "$tmp"/stage/* "$remote/" >/dev/null
preload=""
if [[ "$identity" == 1 ]]; then
    preload="LD_PRELOAD=$remote/libidentity.so"
fi
if [[ -n "$capture" ]]; then
    if [[ "$serial" == --xiaomi ]]; then
        [[ $("${device[@]}" shell getprop ro.product.model) == 25128PNA1C ]] || exit 2
    elif [[ "$identity" != 1 ]]; then
        echo 'Set DAP_IDENTITY_SHIM=1 to reproduce captures on a non-Xiaomi device' >&2
        exit 2
    fi
    "${device[@]}" push "$capture/stereo.in" "$capture/multichannel.in" "$remote/" >/dev/null
    "${device[@]}" shell "cd $remote && chmod 755 probe"
    for layout in stereo multichannel; do
        for id in 0 1 2 3; do
            audio=$("${device[@]}" shell dumpsys audio)
            [[ "$audio" == *"Actual mode = MODE_NORMAL"* && "$audio" != *"state:started"* ]] || exit 3
            echo "$layout $id"
            "${device[@]}" shell "cd $remote && timeout 35 env LD_LIBRARY_PATH=$remote XML_CATALOG_FILES=$remote/catalog.xml $preload ./probe $id $layout calibrate > result.txt && grep -q '^complete' result.txt && grep 'Security Check is PASS' result.txt && ! grep -q 'Security Check is FAIL' result.txt"
            "${device[@]}" pull "$remote/mix.raw" "$capture/$layout-$id.raw" >/dev/null
        done
    done
    exit 0
fi
"${device[@]}" shell "cd $remote && sh -s" <<'ANDROID'
set -e
chmod 755 probe
if [ -f libidentity.so ]; then export LD_PRELOAD="$PWD/libidentity.so"; fi
for layout in multichannel stereo; do
    echo "$layout"
    for id in 0 1 2 3; do
        echo "profile=$id"
        timeout 15 env LD_LIBRARY_PATH="$PWD" XML_CATALOG_FILES="$PWD/catalog.xml" \
            ./probe "$id" "$layout" > result.txt || { cat result.txt; exit 1; }
        grep -F "energy=" result.txt
        grep -c '^Device identity comparison$' result.txt | sed 's/^/Identity comparisons: /'
        grep -c 'Error -22 .*parameter' result.txt | sed 's/^/Rejected parameters: /'
        grep -q 'spatializationLevel: MULTICHANNEL' result.txt
        grep -E 'Security Check|connectDolbyService|setProfile' result.txt || true
        if ! grep -F 'DlbSpatializerParamCache setProfile(profile=' result.txt | tail -1 | grep -Fq "profile=$id)"; then
            echo "Profile accepted, cache change unconfirmed"
        fi
        test "$(wc -c <mix.raw)" -eq 2304000
        sha256sum mix.raw
        if [ "$id" = 0 ]; then
            cp mix.raw reference.raw
        elif cmp -s reference.raw mix.raw; then
            echo "same as Dynamic"
        else
            echo "differs from Dynamic"
        fi
    done
done
ANDROID
