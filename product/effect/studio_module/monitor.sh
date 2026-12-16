#!/system/bin/sh
export PATH=/system/bin
cd "${0%/*}" || exit 1
MOD=$PWD
. "$MOD/common.sh"
# Descriptor zero is an inherited, locked file description.
flock -n 0 || exit 1
if /system/bin/sh "$MOD/spatial.sh" verify; then
    rm -f "$MOD/spatial.failed" || exit 1
    status spatial-active || exit 1
    if /system/bin/sh "$MOD/spatial.sh" module-guard; then
        touch "$MOD/spatial.failed"
        status spatial-inactive
        exit 0
    fi
fi
touch "$MOD/spatial.failed"
status check-recovery
exit 1
