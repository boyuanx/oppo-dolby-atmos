#!/system/bin/sh
cd "${0%/*}" || exit 1
MOD=$PWD
. "$MOD/common.sh"
. "$MOD/refresh.sh"
activate
