#!/system/bin/sh
MOD=${0%/*}
cd "$MOD" || exit 1
: > skip_mount || exit 1
MOD=$PWD
. "$MOD/common.sh"
# post-mount.sh leaves this marker and boot-completed.sh removes it. Finding it
# here means the previous boot stopped in between. Stay unmounted until Action.
if [ -e cycle ]; then mv -f cycle boot.failed || exit 1; fi
if [ -e boot.failed ]; then
    status previous-boot-incomplete
    exit 1
fi
started=$(uptime_seconds) || exit 1
echo "$started" > "$MOD/window" || exit 1
status checking
compatible || { status incompatible; exit 1; }
for entry in /data/adb/modules/*/system/apex; do
    [ ! -e "$entry" ] || [ "$entry" = "$MOD/system/apex" ] || { status conflict; exit 1; }
done
[ ! -e disable ] && [ ! -e remove ] && [ ! -e update ] && [ ! -e "/data/adb/modules_update/${MOD##*/}" ] &&
    [ "$(tree "$VIEW")" = 6ff2c7ae69c227a6b225ce43ddb5f9955cb9338495dfce3ac3e1a47cada1a1d1 ] &&
    payload "$MOD/system$APEX" || { status unexpected-files; exit 1; }
now=$(uptime_seconds) || exit 1
[ "$((now-started))" -lt 4 ] && [ -f "$MOD/window" ] || { status late; exit 1; }
status approved
rm -f "$MOD/skip_mount"
[ -f "$MOD/window" ] || : > "$MOD/skip_mount"
