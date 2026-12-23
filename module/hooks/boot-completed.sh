#!/system/bin/sh
cd "${0%/*}" || exit 1
: > skip_mount || exit 1
# Always finish the mount cycle, even when a concurrent Action owns activation.
start=$(cat cycle 2>/dev/null)
rm -f cycle || exit 1
exec /system/bin/sh "$PWD/action.sh" boot "$start"
