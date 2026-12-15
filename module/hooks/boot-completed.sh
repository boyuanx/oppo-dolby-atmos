#!/system/bin/sh
cd "${0%/*}" || exit 1
MOD=$PWD
: > skip_mount || exit 1
. "$MOD/common.sh"
. "$MOD/refresh.sh"
[ "$(cat "$MOD/status")" = approved ] || exit 0
start=$(cat cycle) || exit 1
rm -f cycle
case "$start" in ""|*[!0-9]*) exit 1;; esac
elapsed=$(( $(uptime_seconds) - start ))
[ "$elapsed" -ge 0 ] && [ "$elapsed" -lt 180 ] || { status stale; exit 1; }
activate
