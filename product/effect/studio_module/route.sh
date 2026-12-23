# shellcheck shell=ksh
# Optional local kit. Run only after common.sh verified the device and payload.
spatial() { /system/bin/sh "$MOD/spatial.sh" "$1"; }
stale_overlay() {
    # A mounted overlay from other module files. Never replace it unasked.
    status stale-overlay
    echo "Pause audio, run 'sh $MOD/spatial.sh rollback' as root, then use Action again."
}
activate_route() {
    [ "$(getprop sys.boot_completed)" = 1 ] || { status too-early; return 1; }
    # The monitor owns this lock through its final status write. Never
    # reactivate underneath a monitor that is still retiring an older trial.
    exec 8>>"$MOD/.monitor-lock" || return 1
    if ! flock -n 0 <&8; then
        case "$(spatial module-verify)" in
            verified) echo spatial-active; return 0 ;;
            stale-overlay) stale_overlay; return 1 ;;
        esac
        echo recovery-in-progress
        return 1
    fi
    case "$(spatial module-verify)" in
        verified) ;;
        stale-overlay) stale_overlay; return 1 ;;
        *) activate_spatial "$1" || return 1 ;;
    esac
    # Android mksh keeps saved redirections open in a background subshell.
    # Start a fresh shell with the monitor lock as stdin and no caller pipes.
    status spatial-starting || return 1
    # KernelSU runs Action in BusyBox ash, which would pass descriptor 9 on and
    # hold the activation lock for as long as the monitor lives.
    /system/bin/sh "$MOD/monitor.sh" <&8 >"$MOD/monitor.log" 2>&1 8>&- 9>&- &
    for _ in 1 2 3 4 5; do
        sleep 1
        if [ "$(cat "$MOD/status")" = spatial-active ]; then echo spatial-active; return 0; fi
    done
    echo monitor-unconfirmed
    return 1
}
activate_spatial() {
    # A replaced module directory has a new lock file, so an older monitor can
    # still run. Older versions write their final status and latch by path.
    if pgrep -f "$MOD/monitor.sh" >/dev/null; then echo recovery-in-progress; return 1; fi
    if result=$(trial 2>&1); then
        printf '%s\n' "$result"
    else
        printf '%s\n' "$result"
        trial_failed "$result" studio-unavailable
        return 1
    fi
    latched=no
    if [ -e "$MOD/spatial.failed" ]; then latched=yes; fi
    if [ "$latched" = yes ] && [ "$1" = boot ]; then
        status studio-only-retry-required
        return 1
    fi
    # A failed or interrupted attempt must never repeat at the next boot.
    touch "$MOD/spatial.failed" || return 1
    if result=$(spatial module-activate 2>&1); then return 0; fi
    printf '%s\n' "$result"
    case "$result" in
        *rollback-failed*) status reboot-required; return 1 ;;
        *refused-before-mount*)
            # Nothing was mounted, so the next boot may try again. An earlier
            # failure stays latched.
            if [ "$latched" = no ]; then rm -f "$MOD/spatial.failed"; fi ;;
    esac
    status studio-only-retry-required
    return 1
}
