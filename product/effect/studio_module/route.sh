# Optional local kit. Run only after common.sh verified the device and payload.
spatial() { /system/bin/sh "$MOD/spatial.sh" "$1"; }
activate_route() {
    [ "$(getprop sys.boot_completed)" = 1 ] || { status too-early; return 1; }
    # The monitor owns this lock through its final status write. Never
    # reactivate underneath a monitor that is still retiring an older trial.
    exec 8>>"$MOD/.monitor-lock" || return 1
    if ! flock -n 0 <&8; then
        if spatial verify >/dev/null; then echo spatial-active; return 0; fi
        echo recovery-in-progress
        return 1
    fi
    if ! spatial verify >/dev/null; then
        if ! trial; then status studio-unavailable; return 1; fi
        if [ -e "$MOD/spatial.failed" ] && [ "$1" = boot ]; then
            status studio-only-retry-required
            return 1
        fi
        # A failed or interrupted attempt must never repeat at the next boot.
        touch "$MOD/spatial.failed" || return 1
        if ! spatial module-activate; then status studio-only-retry-required; return 1; fi
    fi
    # Android mksh keeps saved redirections open in a background subshell.
    # Start a fresh shell with the monitor lock as stdin and no caller pipes.
    status spatial-starting || return 1
    /system/bin/sh "$MOD/monitor.sh" <&8 >"$MOD/monitor.log" 2>&1 &
    for i in 1 2 3 4 5; do
        sleep 1
        if [ "$(cat "$MOD/status")" = spatial-active ]; then echo spatial-active; return 0; fi
    done
    echo monitor-unconfirmed
    return 1
}
