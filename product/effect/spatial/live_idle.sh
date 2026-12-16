#!/system/bin/sh
# Read-only preflight for each physical AAudio timing trial.
set -eu
calls=$(timeout 5 dumpsys telephony.registry) || exit 3
echo "$calls" | awk '
    /mCallState=/ { seen++; if ($1 != "mCallState=0") bad=1 }
    END { exit (!seen || bad) }' || exit 3
audio=$(timeout 6 dumpsys audio) || exit 3
echo "$audio" | awk '
    /Actual mode =/ { modes++; if ($NF != "MODE_NORMAL") bad=1 }
    /AudioPlaybackConfiguration piid:.*state:started/ { bad=1 }
    /^- STREAM_MUSIC:/ { music=1; streams++; next }
    /^- / { music=0 }
    music && $1 == "Devices:" { routes++; if (NF != 2 || $2 != "speaker(2)") bad=1 }
    music && $1 == "streamVolume:0" { zero++ }
    music && $1 == "Current:" && /(^|[ ,])2 [(]speaker[)]: 0(,|$)/ { speaker++ }
    END { exit (bad || modes != 1 || streams != 1 || routes != 1 || zero != 1 || speaker != 1) }' || exit 3
flinger=$(timeout 6 dumpsys media.audio_flinger) || exit 3
echo "$flinger" | awk '
    /^- (Output|Input) thread / { history=1 }
    /^Output thread / {
        if (outputs && summaries != 1) bad=1
        history=0; outputs++; summaries=0
    }
    /^(Input|Record|Mmap|MMAP) thread / { bad=1 }
    !history && /^ +[0-9]+ Tracks/ {
        summaries++
        if ($0 !~ /^ +0 Tracks *$/ && $0 !~ /^ +[0-9]+ Tracks of which 0 are active *$/) bad=1
    }
    END { exit (bad || !outputs || summaries != 1) }' || exit 3
