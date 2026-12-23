#!/system/bin/sh
export PATH=/system/bin
cd "${0%/*}" || exit 1
MOD=$PWD
. "$MOD/common.sh"
# An update can replace this directory while the monitor runs. The working
# directory still refers to the original, so leave the new files alone.
finish() {
    [ . -ef "$MOD" ] || { echo module-replaced; exit 1; }
    touch "$MOD/spatial.failed"
    status "$1"
}
# Descriptor zero is an inherited, locked file description.
flock -n 0 || exit 1
if /system/bin/sh "$MOD/spatial.sh" module-verify; then
    rm -f "$MOD/spatial.failed" || exit 1
    status spatial-active || exit 1
    if /system/bin/sh "$MOD/spatial.sh" module-guard; then
        finish spatial-inactive
        exit 0
    fi
fi
finish check-recovery
exit 1
