#!/system/bin/sh
cd "${0%/*}" || exit 1
MOD=$PWD
. "$MOD/common.sh"
. "$MOD/refresh.sh"
if [ "${1:-}" = boot ]; then
    [ "$(cat "$DECODER_STATUS")" = approved ] || exit 0
    start=${2:-}
    case "$start" in ""|*[!0-9]*) exit 1;; esac
    elapsed=$(( $(uptime_seconds) - start ))
    [ "$elapsed" -ge 0 ] && [ "$elapsed" -lt 180 ] || { status stale; exit 1; }
    activate boot
    exit $?
fi
if [ -e boot.failed ]; then
    # The files were never mounted this boot, so a retry needs another one.
    rm -f boot.failed || exit 1
    status retry-next-boot
    exit 0
fi
activate
