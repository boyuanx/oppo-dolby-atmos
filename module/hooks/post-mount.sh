#!/system/bin/sh
# Close the staging window for the next boot. Existing mounts stay in place.
cd "${0%/*}" || exit 1
mv -f window cycle 2>/dev/null || rm -f cycle
: > skip_mount
