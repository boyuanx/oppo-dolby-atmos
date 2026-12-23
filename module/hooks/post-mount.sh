#!/system/bin/sh
# Close the staging window for the next boot. Existing mounts stay in place.
cd "${0%/*}" || exit 1
# Only a boot that mounted the decoder can leave it half started.
if [ -e skip_mount ]; then rm -f window cycle; else mv -f window cycle 2>/dev/null || rm -f cycle; fi
: > skip_mount
