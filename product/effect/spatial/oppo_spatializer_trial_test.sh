#!/bin/bash
# Android's shell is mksh, so CI also runs this file with it.
# shellcheck disable=SC2154 # lib and stock come from the generated functions file
# Exercise the phone script's recovery logic with synthetic dumps and files.
set -eu
cd "$(dirname "$0")"
root=$(mktemp -d)
trap 'rm -rf "$root"' EXIT
sed '/^case "\${1:-check}"/,$d; /^export PATH=/d' oppo_spatializer_trial.sh > "$root/functions"
# shellcheck source=/dev/null
. "$root/functions"
mountinfo=$root/mountinfo
echo '1 2 3 / / rw' > "$mountinfo"
pro=$root/trial
fx=$root/fx
config=$root/config
dolby=$root/dolby
before=$root/before
mkdir "$pro" "$fx" "$dolby"
(
    flock() { [ "$*" = "-n 0" ] && echo locked >&0; }
    lock_trial
    [ "$(cat "$pro.lock")" = locked ]
)
( flock() { return 1; }; lock_trial ) >/dev/null && exit 1
lock_trial() { :; }
echo stock > "$fx/${stock##*/}"
echo xml > "$config"
if ! command -v sha256sum >/dev/null; then
    sha256sum() { shasum -a 256 "$@"; }
fi
snapshot > "$before"
if [ "$(uname)" = Darwin ]; then
    stat() { command stat -f %Lp "$3"; }
fi
cp "$before" "$pro/before"
mounted() { [ "$1" = "$pro" ] && [ "$active" = 1 ]; }
platform() { return 0; }
active=0
calls=mCallState=0
audio='mAudioModeOwner: AudioModeInfo[mMode=0, mPid=0, mUid=0]'
outputs=$'Output thread 1\n  0 Tracks'
uuid='- UUID: de4d6aaf-4e9d-473d-8168-4ce92d50a637'
timeout() {
    case "$3" in
        telephony.registry) echo "$calls"; return "${call_status:-0}" ;;
        audio) echo "$audio" ;;
        media.audio_flinger) echo "$outputs"; echo "$uuid"; return "${dump_status:-0}" ;;
        *) return 1 ;;
    esac
}
reject() {
    if "$@"; then echo "unexpected success: $*" >&2; exit 1; fi
}
stock_ready "$(cat "$before")"
reject stock_ready ''
reject stock_ready 'wrong hash'
for target in "$dolby" "$pro"; do
    echo "1 2 3 / $target rw" > "$mountinfo"
    reject stock_ready "$(cat "$before")"
done
echo '1 2 3 / / rw' > "$mountinfo"

( uuid="- TYPE: ${uuid#- UUID: }"; reject stock_ready "$(cat "$before")" )
( dump_status=1; reject stock_ready "$(cat "$before")" )
echo changed > "$fx/${stock##*/}"
reject stock_ready "$(cat "$before")"
echo stock > "$fx/${stock##*/}"
idle
( call_status=1; reject idle )
( calls=mCallState=1; reject idle )
( audio="$audio"$'\nAudioPlaybackConfiguration piid:1 state:started'; reject idle )
( outputs=$'Output thread 1\n  0 Tracks\n  0 Tracks\nOutput thread 2'; reject idle )
( outputs="$outputs"$'\nRecord thread 1'; reject idle )
( outputs=$'Output thread 1\n  1 Tracks of which 1 are active'; reject idle )
( dump_status=1; reject idle )

(
    mkdir "$pro/fx" "$pro/dolby"
    touch "$pro/fx/$lib" "$pro/config.xml" "$pro/dolby/dax-default-spatializer.xml"
    fx=$pro/fx
    dolby=$pro/dolby
    config=$pro/config.xml
    snapshot > "$pro/after"
    reject trial_ready
    uuid='- UUID: ccd4cf09-a79d-46c2-9aae-06a1698d6c8f'
    mkdir "$dolby/display"
    touch "$dolby/display/stock.xml"
    chmod 600 "$dolby/display/stock.xml"
    chmod 644 "$dolby/display" "$dolby"
    reject trial_ready
    tuning_permissions
    [ "$(stat -c %a "$dolby/display")" = 755 ]
    [ "$(stat -c %a "$dolby/display/stock.xml")" = 644 ]
    chmod 600 "$dolby/dax-default-spatializer.xml"
    reject trial_ready
    tuning_permissions
    snapshot > "$pro/after"
    trial_ready
    ( fx=$root/fx; reject trial_ready )
    ( config=$root/config; reject trial_ready )
    ( dolby=$root/dolby; reject trial_ready )
    ( dump_status=1; reject trial_ready )
)

active=1
ticks=0
trial_ready() { [ "$ticks" = "${healthy:-99}" ]; }
sleep() {
    ticks=$((ticks + 1))
    echo "$1" >> "$root/sleeps"
    [ "$ticks" -lt "${limit:-10}" ] || exit 1
    if [ "$ticks" = "${stop:-99}" ]; then active=0; fi
    if [ "$ticks" = "${free:-99}" ]; then calls=mCallState=0; fi
}
(
    restart() { [ "$1" = /odm/lib64/soundfx/libOplusSpatializerAidl.so ]; }
    umount() { [ "$2" = "$pro" ] || exit 1; active=0; }
    changed=1
    pro_rollback
    [ "$active" = 0 ]
)
pro_rollback() { [ "$changed" = 1 ] || exit 1; echo "restore $ticks"; }
[ "$(guard)" = 'restore 2' ]
[ "$(healthy=1 guard)" = 'restore 4' ]
[ "$(calls=mCallState=1 free=3 guard)" = $'recovery-deferred-audio-busy-or-unknown\nrestore 3' ]
[ "$(calls=mCallState=1 stop=3 guard)" = $'recovery-deferred-audio-busy-or-unknown\ntrial-ended' ]
[ "$(dump_status=1 stop=3 guard)" = $'recovery-deferred-audio-busy-or-unknown\ntrial-ended' ]
[ "$(stop=2 guard)" = 'trial-ended' ]

# A failed route waits longer between retries while audio stays busy.
: > "$root/sleeps"
( calls=mCallState=1 stop=9 guard ) >/dev/null
[ "$(tr '\n' ' ' < "$root/sleeps")" = '5 5 5 10 20 40 60 60 60 ' ]

# Unchanged services need the full check on every tenth pass only.
(
    services() { echo "$pids"; }
    trial_ready() { echo full >> "$root/checks"; }
    bindings_ready() { echo quick >> "$root/checks"; [ "$bound" = yes ]; }
    count() { grep -c "$1" "$root/checks" || true; }
    # shellcheck disable=SC2034 # healthy reads and updates these
    pids='10 11' bound=yes checked='' skipped=0
    for _ in 1 2 3 4 5 6 7 8 9 10; do healthy; done
    [ "$(count full) $(count quick)" = '1 9' ]
    healthy
    [ "$(count full) $(count quick)" = '2 9' ]
    pids='12 11'
    healthy
    [ "$(count full) $(count quick)" = '3 9' ]
    bound=no
    reject healthy
    # Unknown process IDs always need the full check.
    pids=
    healthy
    healthy
    [ "$(count full) $(count quick)" = '5 10' ]
)
echo 'Spatializer recovery tests passed'
