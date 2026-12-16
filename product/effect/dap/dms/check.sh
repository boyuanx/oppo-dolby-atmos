#!/bin/bash
# Read only the synthetic test results on a freshly booted lab AVD with adb root.
set -euo pipefail
[[ ${1:-} =~ ^emulator-[0-9]+$ ]] || exit 2
device=(adb -s "$1")
[[ $("${device[@]}" shell getprop ro.kernel.qemu) == 1 ]] || exit 2
"${device[@]}" shell sh -s <<'ANDROID'
set -eu
test "$(getenforce)" = Enforcing
service check vendor.dolby.dms.IDms/default | grep ': found$'
test -s /data/vendor/dolby/dax_sqlite3.db
cd /data/vendor/daptest
factory=$(pidof dapfactory || true)
if test -n "$factory"; then
    service check android.hardware.audio.effect.IFactory/default | grep ': found$'
    service check android.hardware.audio.core.IModule/default | grep ': found$'
fi
for layout in stereo multichannel; do
    for id in 0 1 2 3; do
        result=result-$id-$layout.txt
        mix=mix-$id-$layout.raw
        grep -qx 'declared=1 ping=0' "$result"
        grep -q 'back from updateEffectParams' "$result"
        grep -F 'setProfile(profile=' "$result" | tail -n 1 | grep -qF "setProfile(profile=$id)"
        grep -q 'spatializationLevel: MULTICHANNEL' "$result"
        grep -qx complete "$result"
        test "$(stat -c %s "$mix")" = 2304000
        sha256sum "$mix"
        if test -n "$factory"; then
            remote=result-$id-factory-$layout.txt
            grep -qx 'factory queried Spatializer' "$remote"
            grep -qx "profile=$id pid=[0-9]*" "$remote"
            grep -q 'spatializationLevel: MULTICHANNEL' "$remote"
            grep -qx complete "$remote"
            cmp "$mix" "mix-$id-factory-$layout.raw"
            echo 'Factory and direct output match'
        fi
        if sed -n '/^opening$/,/^open$/p' "$result" | grep 'Security Check'; then
            echo 'Reported during IEffect.open'
        else
            grep 'Security Check' "$result" || echo 'No security result logged'
        fi
        sed -n 's/^DlbDapEndpointParamCache .*Error -22 .*parameter /Rejected parameter /p' "$result" | sort -u
    done
done
if test -n "$factory"; then
    # Android may have evicted older records. Report only observed events.
    logcat -d --pid="$factory" -s DlbGenClass2:V | awk '
        /propIsMatched/ { comparisons++ }
        /Security Check is FAIL/ { failures++ }
        END { print "Retained factory comparisons:", comparisons+0, "failures:", failures+0 }'
    exit 0
fi
controller=result-0-hardware.txt
for marker in 'declared=1 ping=0' 'GEF loaded' 'queried DAP_offload' 'open' \
              'setting speaker' 'controller started' 'controller closed'; do
    grep -Fx "$marker" "$controller"
done
grep -q 'back from updateEffectParams' "$controller"
echo 'Hardware controller lifecycle complete. No DSP output measured.'
ANDROID
