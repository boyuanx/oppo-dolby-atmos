#!/bin/bash
# Offline acceptance for a clean test AVD. Never select the first connected device.
set -euo pipefail
lab=${1:?absolute lab path}
out=${2:?new results directory}
owner=${3:?default9 or vendor0_software}
case "$owner" in default9|vendor0_software) ;; *) exit 64;; esac
device() { adb -s emulator-5584 "$@"; }
test "$(device shell getprop ro.boot.qemu.avd_name)" = AtmosIntegration
test -z "$(device shell ip route show default)"
test "$(device shell getenforce)" = Enforcing
mkdir "$out"
unzip -p "$lab/AtmosPublicProbe.apk" assets/aac.mp4 >"$out/control.mp4"
ffmpeg -v error -nostdin -i "$out/control.mp4" -map 0:a -c copy -f adts "$out/control.aac"
head -c 256000 "$lab/joc.ec3" >"$out/short.ec3"
test "$(shasum -a 256 "$lab/4-short.pcm" | cut -d' ' -f1)" = f21ea12631252735125d207010e796d2fd1e5d5e9d3d6619c2b94506b2f11b0c
device push "$lab/client" "$lab/4-short.pcm" "$out/control.aac" "$out/short.ec3" /data/local/tmp/
device shell "cd /data/local/tmp || exit 1; timeout 25 ./client control.aac short.ec3 $owner 4-short.pcm; echo status=\$?" | tee "$out/remote.log"
device install --no-incremental -r "$lab/AtmosPublicProbe.apk"
device shell am start -W -S -n local.audio.atmosprobe/.Probe
pid=$(device shell pidof local.audio.atmosprobe)
for i in {1..40}; do
    device logcat --pid="$pid" -d -v raw -s AtmosPublicProbe:I '*:S' | sed -n '/^{/p' >"$out/public.jsonl"
    if grep -q '"event":"completed"' "$out/public.jsonl"; then break; fi
    sleep 1
done
python3 "$(dirname "$0")/accept.py" "$out" "$owner"
