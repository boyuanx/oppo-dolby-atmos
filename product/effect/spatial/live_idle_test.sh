#!/bin/bash
# Synthetic dumps only. No device or audio service required.
set -eu
cd "$(dirname "$0")"
calls='  mCallState=0'
audio='- Actual mode = MODE_NORMAL
- STREAM_MUSIC:
   streamVolume:0
   Current: 2 (speaker): 0, 80 (bt_a2dp): 50
   Devices: speaker(2)'
flinger='Output thread 0x1
   0 Tracks
- Output thread 0x2
   1 Tracks of which 1 are active'
timeout() {
    case "$3" in
        telephony.registry) echo "$calls" ;;
        audio) echo "$audio" ;;
        media.audio_flinger) echo "$flinger" ;;
        *) return 1 ;;
    esac
}
reject() {
    if ( . ./live_idle.sh ); then echo "Unexpected pass: $1" >&2; exit 1; fi
}
( . ./live_idle.sh )
( calls=''; reject missing )
( calls="$calls"$'\n  mCallState=2'; reject call )
( audio="${audio/MODE_NORMAL/MODE_IN_COMMUNICATION}"; reject communication )
( audio="$audio"$'\nAudioPlaybackConfiguration piid:4 state:started'; reject playback )
( audio="${audio/speaker(2)/bt_a2dp(80)}"; reject bluetooth )
( audio="${audio/streamVolume:0/streamVolume:1}"; reject unmuted )
( audio="${audio/(speaker): 0/(speaker): 25}"; reject speaker )
( audio="$audio"$'\n   Devices: speaker(2)'; reject duplicate )
( flinger=''; reject unknown )
( flinger="$flinger"$'\nRecord thread 0x3'; reject recording )
( flinger="${flinger/0 Tracks/1 Tracks of which 1 are active}"; reject active )
( flinger=$'Output thread 1\n  0 Tracks\n  0 Tracks\nOutput thread 2'; reject missing_summary )
echo 'Live preflight tests passed'
