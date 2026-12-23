#!/system/bin/sh
cd "${0%/*}" || exit 1
MOD=$PWD
. "$MOD/common.sh"
. "$MOD/refresh.sh"
if [ -e boot.failed ]; then
    # The files were never mounted this boot, so a retry needs another one.
    rm -f boot.failed || exit 1
    status retry-next-boot
    exit 0
fi
activate
