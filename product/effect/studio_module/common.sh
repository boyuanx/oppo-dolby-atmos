# Use Android's tools even inside the KernelSU installer shell.
compatible() {
    [ "$(/system/bin/getprop ro.build.fingerprint)" = 'OPPO/CPH2841/OP627CL1:17/CP2A.260605.016/B.R4T2.3ef3072-18259f0-1826745:user/release-keys' ] &&
    [ "$(/system/bin/getprop ro.build.display.id)" = 'CPH2841_17.0.1.200(EX01)' ] &&
    [ "$(/system/bin/getenforce)" = Enforcing ]
}
payload() {
    lib=$MOD/libatmoseqlab.so
    [ -f "$lib" ] && [ ! -L "$lib" ] || return 1
    hash=$(/system/bin/sha256sum "$lib") || return 1
    [ "${hash%% *}" = 471f624f8d7206bedd96b415c730d24736a98498bbe2b18112a429a92d7d227a ] || return 1
    [ ! -d "$MOD/spatial" ] || (
        cd "$MOD/spatial" || exit 1
        manifest=$(/system/bin/sha256sum SHA256SUMS) || exit 1
        [ "${manifest%% *}" = cfc59907fa8a7f0e239784acc59de17f9cc11785cb14ff74054896ca61a190d5 ] &&
        /system/bin/sha256sum -c SHA256SUMS >/dev/null
    )
}
status() {
    printf '%s\n' "$1" > "$MOD/status.tmp" && mv -f "$MOD/status.tmp" "$MOD/status" || return 1
    echo "$1"
}
trial() {
    /system/bin/sh "$MOD/trial.sh" module-activate
}
activate() (
    umask 077
    # Keep the lock until the status write. The descriptor survives in this shell.
    exec 9>>"$MOD/.activation-lock" || exit 1
    flock -n 0 <&9 || { echo activation-in-progress; exit 1; }
    if [ -e "$MOD/disable" ] || [ -e "$MOD/remove" ] || [ -e "$MOD/update" ]; then
        status inactive
        exit 1
    fi
    compatible && payload || { status check-failed; exit 1; }
    if [ -d "$MOD/spatial" ]; then
        . "$MOD/route.sh" || exit 1
        activate_route "$1"
        exit $?
    fi
    if result=$(trial 2>&1); then
        case "$result" in
            already-active) status already-active ;;
            *running) status ready ;;
            *) status check-failed; exit 1 ;;
        esac
        exit $?
    fi
    printf '%s\n' "$result"
    case "$result" in
        *rollback-failed*) status reboot-required ;;
        *audio-busy*) status audio-busy ;;
        *module-gate-closed*) status inactive ;;
        *stock-restored*) status stock-restored ;;
        *) status check-failed ;;
    esac
    exit 1
)
