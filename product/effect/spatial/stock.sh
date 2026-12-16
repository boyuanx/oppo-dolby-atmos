#!/bin/bash
# Synthetic-only stock fixture. Use an isolated directory with the matching stock libraries.
set -euo pipefail
umask 077
stage=${1:?Private stock directory}
target=${2:?Emulator serial or --oppo}
if [[ "$target" == --oppo ]]; then
    serial=$(adb devices -l | awk '$2=="device" && /device:OP627CL1( |$)/ {print $1}')
    [[ -n "$serial" && "$serial" != *$'\n'* ]] || exit 2
    adb_cmd=(adb -s "$serial")
    [[ $("${adb_cmd[@]}" shell getprop ro.build.display.id) == 'CPH2841_17.0.1.200(EX01)' ]] || exit 2
    audio=$("${adb_cmd[@]}" shell dumpsys audio)
    [[ "$audio" == *"Actual mode = MODE_NORMAL"* && "$audio" != *"state:started"* ]] || exit 3
else
    [[ "$target" =~ ^emulator-[0-9]+$ ]] || exit 2
    adb_cmd=(adb -s "$target")
    [[ $("${adb_cmd[@]}" shell getprop ro.kernel.qemu) == 1 ]] || exit 2
fi
[[ $("${adb_cmd[@]}" shell id -u) == 2000 ]] || exit 2
[[ $("${adb_cmd[@]}" shell getenforce) == Enforcing ]] || exit 2
[[ $("${adb_cmd[@]}" shell getprop ro.build.version.sdk) == 37 ]] || exit 2
[[ ! -e "$stage/stock.f32" ]] || exit 2
remote=$("${adb_cmd[@]}" shell mktemp -d /data/local/tmp/stock.XXXXXX)
[[ "$remote" =~ ^/data/local/tmp/stock[.][a-zA-Z0-9]+$ ]] || exit 2
cleanup() {
    "${adb_cmd[@]}" shell "rm -rf '$remote' && test ! -e '$remote'"
}
trap cleanup EXIT
"${adb_cmd[@]}" push "$stage"/{spatial-stock,android.*-ndk.so,libOplusSpatializerAidl.so,liboplus_audiox.so,libMNN.so,libc++_shared.so} "$remote/" >/dev/null
"${adb_cmd[@]}" shell "cd $remote && chmod 755 spatial-stock && export LD_LIBRARY_PATH=. &&
    timeout 12 ./spatial-stock && timeout 12 ./spatial-stock --fixture &&
    test \$(stat -c %s stock.f32) = 1155840"
"${adb_cmd[@]}" pull "$remote/stock.f32" "$stage/stock.f32"
