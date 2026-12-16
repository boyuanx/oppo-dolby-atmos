#!/system/bin/sh
export PATH=/system/bin
cd "${0%/*}" || exit 1
MOD=$PWD
. "$MOD/common.sh"
activate "${1:-action}"
