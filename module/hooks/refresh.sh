# shellcheck shell=ksh
# One bounded pass. Callers supply MOD and source common.sh before this file.
snapshot() {
    [ "$(getprop sys.boot_completed)" = 1 ] &&
    [ "$(getprop init.svc.media.swcodec)" = running ] &&
    [ "$(getprop init.svc.media)" = running ] &&
    [ ! -e "$MOD/disable" ] && [ ! -e "$MOD/remove" ] && [ ! -e "$MOD/update" ] &&
    compatible && metadata "$VIEW" &&
    [ "$(tree "$VIEW")" = fa2180b7ea194e1b757bbd137b988c438e307d79e263e2877a35b672ceb00bfd ] &&
    [ "$(digest "$MOD/probe.jar")" = '@PROBE@' ] || return 1
    codec=$(getprop init.svc_debug_pid.media.swcodec)
    media=$(getprop init.svc_debug_pid.media)
    [ -n "$media" ] && [ -n "$codec" ] && [ "$codec" = "$(/system/bin/pidof media.swcodec)" ] || return 1
    exe=$(digest "/proc/$codec/exe") || return 1
    [ "$exe" = "$STOCK" ] || [ "$exe" = "$TRIAL" ]
}
discovery() {
    result=$(CLASSPATH="$MOD/probe.jar" /system/bin/timeout 12 /system/bin/app_process /system/bin Probe) || return 1
    echo "$result" | grep -Fxq 'audio/mp4a-latm decoder=c2.android.aac.decoder' || return 1
    joc=$(echo "$result" | grep '^audio/eac3-joc decoder=') || return 1
    case "$joc" in
        'audio/eac3-joc decoder=c2.dolby.eac3.decoder.eac3-joc') [ "$exe" = "$TRIAL" ] && ready=yes || return 1 ;;
        'audio/eac3-joc decoder=null') ready=no ;;
        *) return 1 ;;
    esac
}
idle_summary() {
    awk '
        /^- (Output|Input) thread / { history=1 }
        /^Output thread / {
            if (outputs && summaries != 1) unsafe=1
            history=0; outputs++; summaries=0
        }
        /^(Input|Record|Mmap|MMAP) thread / { unsafe=1 }
        !history && /^[[:space:]]*[0-9]+[[:space:]]+Tracks/ {
            if (!outputs) unsafe=1
            summaries++
            if ($0 !~ /^ +0 Tracks *$/ && $0 !~ /^ +[0-9]+ Tracks of which 0 are active *$/) unsafe=1
        }
        END { exit (unsafe || !outputs || summaries != 1) }
    '
}
idle() {
    audio=$(/system/bin/timeout 6 /system/bin/dumpsys media.audio_flinger) || return 1
    echo "$audio" | idle_summary
}
restart_media() {
    /system/bin/setprop ctl.restart "$1"
}
activate() (
    # The kernel drops this lock when the pass ends for any reason.
    # Android mksh closes the saved descriptor across exec, so pass it as stdin.
    exec 9>>"$MOD/.activation-lock" || exit 1
    flock -n 0 <&9 || { echo activation-in-progress; exit 1; }
    # Version 1.1 used a directory that an interrupted pass left behind.
    rmdir "$MOD/.refresh-lock" 2>/dev/null
    # Studio may restart audio services during the same boot, so allow eight
    # short waits there. Action reports a busy phone at once.
    waits=0
    if [ "${1:-}" = boot ]; then waits=8; fi
    snapshot || { status check-failed; exit 1; }
    discovery || { status probe-failed; exit 1; }
    for target in media.swcodec media; do
        if [ "$ready" = yes ]; then status ready; exit 0; fi
        if [ "$target" = media.swcodec ] && [ "$exe" = "$TRIAL" ]; then continue; fi
        previous="$codec $media $exe"
        old_codec=$codec
        old_media=$media
        # Repeat the snapshot after a wait so it always precedes the restart.
        while :; do
            snapshot && [ "$previous" = "$codec $media $exe" ] || { status changed; exit 1; }
            if idle; then break; fi
            [ "$waits" -gt 0 ] || { status busy; exit 1; }
            waits=$((waits - 1))
            sleep 5
        done
        restart_media "$target" || { status restart-failed; exit 1; }
        sleep 4
        snapshot && [ "$exe" = "$TRIAL" ] || { status service-failed; exit 1; }
        case "$target" in
            media.swcodec) [ "$old_codec" != "$codec" ] || { status codec-unchanged; exit 1; } ;;
            media) [ "$old_media" != "$media" ] || { status media-unchanged; exit 1; } ;;
        esac
        discovery || { status probe-failed; exit 1; }
    done
    if [ "$ready" = yes ]; then status ready; else status unavailable; exit 1; fi
)
