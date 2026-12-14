#!/bin/bash
# Fresh private AVD only. Run with networking off after the first boot completes.
set -euo pipefail
lab=${1:?private Goldfish lab}
common=${2:?private cross lab}
out=${3:?new output directory}
avd=AtmosGoldfish
serial=emulator-5592
image="$lab/custom"
version=2
owner=default1
service_name=atmos-goldfish
if [ -n "${LIFECYCLE_AVD:-}" ]; then
    test -z "${CANOE_IMAGE:-}${V1_IMAGE:-}${DEFAULT9_IMAGE:-}${DELAYED_IMAGE:-}${DEMAND_IMAGE:-}" || exit 64
    case "$LIFECYCLE_AVD" in
        aligned) serial=emulator-5626 ;;
        confirm) serial=emulator-5628 ;;
        *) exit 64 ;;
    esac
    avd=AtmosReg$LIFECYCLE_AVD
    owner=default9
    image="$lab/reg9/lifecycle/custom"
    version=1
    service_name=vendor-dolby-media-c2-hal
elif [ -n "${CANOE_IMAGE:-}" ]; then
    test -z "${V1_IMAGE:-}${DEFAULT9_IMAGE:-}${DELAYED_IMAGE:-}${DEMAND_IMAGE:-}" || exit 64
    avd=AtmosRegcanoe
    serial=emulator-5608
    owner=default9
    image=$CANOE_IMAGE
    version=1
    service_name=vendor-dolby-media-c2-hal
elif [ -n "${DEMAND_IMAGE:-}" ]; then
    test -z "${V1_IMAGE:-}${DEFAULT9_IMAGE:-}${DELAYED_IMAGE:-}" || exit 64
    avd=AtmosRegdemand
    serial=emulator-5606
    owner=default9
    image=$DEMAND_IMAGE
    version=1
elif [ -n "${DELAYED_IMAGE:-}" ]; then
    test -z "${V1_IMAGE:-}${DEFAULT9_IMAGE:-}" || exit 64
    avd=AtmosRegdelayed
    serial=emulator-5600
    owner=default9
    image=$DELAYED_IMAGE
    version=1
elif [ -n "${DEFAULT9_IMAGE:-}" ]; then
    test -z "${V1_IMAGE:-}" || exit 64
    avd=AtmosNine
    serial=emulator-5596
    owner=default9
    image=$DEFAULT9_IMAGE
    version=1
elif [ -n "${V1_IMAGE:-}" ]; then
    avd=AtmosV1
    serial=emulator-5594
    image=$V1_IMAGE
    version=1
fi
device() { adb -s "$serial" "$@"; }
test "$(device shell getprop ro.boot.qemu.avd_name)" = "$avd"
test "$(device shell getprop ro.build.fingerprint)" = 'Android/sdk_phone64_arm64/emu64a:17/CE2A.260420.051.A3/16571990:userdebug/test-keys'
digest=$(sed -n 's/^param: "androidboot.vbmeta.digest=\(.*\)"/\1/p' "$image/VerifiedBootParams.textproto")
test "${#digest}" = 64
test "$(device shell getprop ro.boot.vbmeta.digest)" = "$digest"
test "$(device shell getenforce)" = Enforcing
test "$(device shell getprop sys.boot_completed)" = 1
test "$(device shell getprop "init.svc.$service_name")" = running
routes=$(device shell ip route show table all)
if grep '^default' <<< "$routes" | grep -v '^default dev dummy0 ' ; then exit 1; fi
test "$(shasum -a256 "$lab/native/4-short.pcm" | cut -d' ' -f1)" = f21ea12631252735125d207010e796d2fd1e5d5e9d3d6619c2b94506b2f11b0c
mkdir "$out"
device push "$lab/native/version" /data/local/tmp/
query="timeout 10 /data/local/tmp/version $version"
if [ "$owner" = default9 ]; then query="$query default9"; fi
device shell "$query" | tee "$out/version.log"
shift 3
clearkey=false
full=false
for flag in "$@"; do
    case "$flag" in
        --full) full=true ;;
        --clearkey) clearkey=true ;;
        *) exit 64 ;;
    esac
done
probe=probe2
if $full; then probe=full; fi
if $clearkey; then
    probe=ck
    if $full; then probe=ck-full; fi
fi
device install --no-incremental "$lab/$probe/AtmosPublicProbe.apk"
for mode in name mime; do
    mkdir "$out/$mode"
    bytype=false
    if [ "$mode" = mime ]; then bytype=true; fi
    device shell am start -W -S -n local.audio.atmosprobe/.Probe --ez by_type "$bytype" --ez clearkey "$clearkey" >/dev/null
    pid=$(device shell pidof local.audio.atmosprobe)
    for attempt in {1..180}; do
        device logcat --pid="$pid" -d -v raw -s AtmosPublicProbe:I '*:S' | sed -n '/^{/p' > "$out/$mode/public.jsonl"
        if grep -q '"event":"completed"' "$out/$mode/public.jsonl"; then break; fi
        sleep 1
    done
    device logcat --pid="$pid" -d -v brief |grep -E 'CCodec +\(.*(Created component .*dolby|audio/eac3-joc)|Codec2Client.*Available Codec2 services.*'"$owner" > "$out/$mode/codec.log"
done
device push "$lab/native/client" "$lab/native/4-short.pcm" "$lab/native/control.aac" "$common/short.ec3" /data/local/tmp/
device shell "cd /data/local/tmp || exit 1; timeout 25 ./client control.aac short.ec3 $owner 4-short.pcm; echo status=\$?"  > "$out/remote.log"
device shell 'getprop ro.build.fingerprint; getprop ro.boot.vbmeta.digest; getenforce; getprop media.c2.hal.selection; getprop init.svc.'"$service_name"'; service list | grep media.c2; ps -AZ | grep "media.c2-"; sha256sum /vendor/etc/seccomp_policy/android.hardware.media.c2-default-seccomp_policy' > "$out/device.log"
for mode in name mime; do
    cp "$out/remote.log" "$out/$mode/remote.log"
    python3 -B "$(dirname "$0")/../../public_probe/accept.py" "$out/$mode" "$owner" --goldfish "$@" > "$out/$mode/check.json"
    cat "$out/$mode/check.json"
done
