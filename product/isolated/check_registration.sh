#!/bin/bash
# Run on the disposable registration AVDs only. Supply a fresh directory for logs.
set -euo pipefail
mode=${1:?experiment}
lab=${2:?lab root}
out=${3:?output}
service_name=atmos-goldfish
case "$mode" in
  canoe) port=5608; service_name=vendor-dolby-media-c2-hal ;;
  delayed) port=5600 ;;
  init-only) port=5602 ;;
  manifest-only) port=5604 ;;
  demand) port=5606 ;;
  *) exit 64 ;;
esac
device() { adb -s "emulator-$port" "$@"; }
test "$(device shell getprop ro.boot.qemu.avd_name)" = "AtmosReg${mode//-/}"
image="$lab/reg9/$mode/custom"
digest=$(sed -n 's/^param: "androidboot.vbmeta.digest=\(.*\)"/\1/p' "$image/VerifiedBootParams.textproto")
test "${#digest}" = 64
test "$(device shell getprop ro.boot.vbmeta.digest)" = "$digest"
test "$(device shell getenforce)" = Enforcing
mkdir "$out"
device shell 'svc wifi disable; svc data disable'
device shell 'getprop ro.boot.qemu.avd_name; getprop ro.boot.vbmeta.digest; getenforce; getprop sys.boot_completed; getprop init.svc.'"$service_name"'; service check android.hardware.media.c2.IComponentStore/default9' | tee "$out/device.log"
device push "$lab/reg9/probes/stores" "$lab/reg9/probes/probe.jar" /data/local/tmp/
device shell 'cd /data/local/tmp && chmod 500 stores && chmod 400 probe.jar && timeout 10 ./stores' | tee "$out/stores.log"
device shell 'cd /data/local/tmp && CLASSPATH=$PWD/probe.jar timeout 20 app_process /system/bin Probe; echo status=$?' | tee "$out/codecs.log"
grep -qx 'store default 1 1' "$out/stores.log"
case "$mode" in
  manifest-only)
    grep -qx 'store default9 1 0' "$out/stores.log"
    # A timeout is evidence of a stalled query, never a successful codec result.
    if grep -qx 'status=124' "$out/codecs.log"; then exit 124; fi ;;
  init-only) grep -qx 'store default9 0 0' "$out/stores.log" ;;
  *) grep -qx 'store default9 1 1' "$out/stores.log" ;;
esac
grep -qx 'status=0' "$out/codecs.log"
grep -q '^audio/mp4a-latm decoder=c2\.' "$out/codecs.log"
